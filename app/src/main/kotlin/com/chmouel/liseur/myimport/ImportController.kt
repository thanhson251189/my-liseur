package com.chmouel.liseur.myimport

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.regex.PatternSyntaxException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Runs one text import at a time off the UI thread, keeping its state in a
 * process-wide singleton so rotating the screen neither loses the parsed
 * preview nor stops the import.
 */
internal class ImportController(private val appContext: Context) {
    val prefs = ImportPreferences(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state.asStateFlow()
    private var job: Job? = null

    /** Reads [uri], splits it into chapters and shows a preview; [pattern] overrides chapter detection. */
    fun preview(uri: Uri, charset: String? = null, pattern: String? = null) {
        if (_state.value is ImportState.Importing) return
        val previous = job
        job = scope.launch {
            previous?.cancelAndJoin()
            val custom = try {
                pattern?.takeIf { it.isNotBlank() }?.let { Regex(it) }
            } catch (e: PatternSyntaxException) {
                ensureActive()
                val detail = e.description ?: e.message
                val current = _state.value
                _state.value = if (current is ImportState.Preview) {
                    current.copy(chapterPattern = pattern.orEmpty(), patternError = detail)
                } else {
                    ImportState.Failed(ImportError.BAD_PATTERN, detail)
                }
                return@launch
            }
            _state.value = ImportState.Working(ImportStep.READING)
            try {
                val bytes = readAll(uri)
                ensureActive()
                _state.value = ImportState.Working(ImportStep.PARSING)
                val document = ImportDocumentParser.parse(bytes, displayName(uri), mimeOf(uri), charset)
                val metadata = ImportChapterSplitter.detectMetadata(document.text)
                val body = ImportChapterSplitter.stripMetadata(document.text)
                val chapters = ImportChapterSplitter.split(
                    text = body,
                    custom = custom,
                    markdown = document.format != ImportFormat.TXT,
                    preambleLabel = appContext.getString(R.string.myimport_preamble),
                    partLabel = { appContext.getString(R.string.myimport_part, it + 1) },
                )
                ensureActive()
                _state.value = ImportState.Preview(
                    uri = uri,
                    fileName = displayName(uri),
                    charset = document.charsetName,
                    detectedTitle = metadata.title
                        ?: document.titleFromContent
                        ?: document.titleFromFile,
                    detectedAuthor = metadata.author,
                    detectedLanguage = ImportDocumentParser.detectLanguage(body),
                    chapters = chapters,
                    chapterPattern = pattern.orEmpty(),
                    requestedCharset = charset,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportException) {
                _state.value = ImportState.Failed(e.error, e.detail)
            } catch (e: Exception) {
                _state.value = ImportState.Failed(ImportError.FAILED, e.message)
            }
        }
    }

    /** Builds the EPUB for the previewed chapters and files it on the shelf. */
    fun importNow(title: String, author: String, language: String) {
        val preview = _state.value as? ImportState.Preview ?: return
        val previous = job
        job = scope.launch {
            previous?.cancelAndJoin()
            _state.value = ImportState.Importing(ImportStep.BUILDING)
            try {
                val cleanTitle = title.trim().ifEmpty { preview.detectedTitle }
                val digest = digestOf(cleanTitle, author.trim(), language.trim(), preview.chapters)
                val directory = java.io.File(appContext.filesDir, "myimport").apply { mkdirs() }
                val epub = java.io.File(directory, "$digest.epub")
                ImportEpubBuilder.build(
                    outputFile = epub,
                    identifier = "urn:myimport:$digest",
                    title = cleanTitle,
                    author = author.trim(),
                    language = language.trim(),
                    chapters = preview.chapters,
                )
                ensureActive()
                _state.value = ImportState.Importing(ImportStep.SHELVING)
                val book = appContext.container.libraryRepository.importExternalBook(Uri.fromFile(epub))
                ensureActive()
                _state.value = if (book != null) ImportState.Done(cleanTitle) else ImportState.Failed(ImportError.FAILED)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportException) {
                _state.value = ImportState.Failed(e.error, e.detail)
            } catch (e: Exception) {
                _state.value = ImportState.Failed(ImportError.FAILED, e.message)
            }
        }
    }

    fun reset() {
        job?.cancel()
        _state.value = ImportState.Idle
    }

    private fun readAll(uri: Uri): ByteArray {
        try {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > ImportTextDecoder.MAX_BYTES) {
                        throw ImportException(ImportError.TOO_LARGE)
                    }
                    out.write(buffer, 0, read)
                }
                return out.toByteArray()
            }
        } catch (e: ImportException) {
            throw e
        } catch (e: Exception) {
            throw ImportException(ImportError.UNREADABLE, e.message, e)
        }
        throw ImportException(ImportError.UNREADABLE)
    }

    private fun displayName(uri: Uri): String {
        runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0 && cursor.moveToFirst()) {
                        cursor.getString(column)?.takeIf { it.isNotBlank() }?.let { return it }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "book.txt"
    }

    private fun mimeOf(uri: Uri): String? = runCatching { appContext.contentResolver.getType(uri) }.getOrNull()

    private fun digestOf(
        title: String,
        author: String,
        language: String,
        chapters: List<SplitChapter>,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun feed(value: String) {
            digest.update(value.toByteArray(Charsets.UTF_8))
            digest.update(SEPARATOR)
        }
        feed(title)
        feed(author)
        feed(language)
        for (chapter in chapters) {
            feed(chapter.title)
            feed(chapter.text)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private companion object {
        val SEPARATOR = byteArrayOf(0)
    }
}

/** The process-wide controller, so a rotation keeps the running import. */
internal object MyImport {
    @Volatile
    private var controller: ImportController? = null

    fun get(context: Context): ImportController {
        controller?.let { return it }
        synchronized(this) {
            controller?.let { return it }
            return ImportController(context.applicationContext).also { controller = it }
        }
    }
}

/**
 * The fork's own switch for the text import, kept out of the upstream
 * settings store. Every instance shares one flow per switch, like
 * [com.chmouel.liseur.mytextfix.TextFixPreferences].
 */
internal class ImportPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("myimport", Context.MODE_PRIVATE)
    private val enabledState = sharedEnabled(prefs)

    val enabled: StateFlow<Boolean> = enabledState.asStateFlow()

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        enabledState.value = value
    }

    private companion object {
        const val KEY_ENABLED = "enabled"

        @Volatile
        private var sharedEnabledState: MutableStateFlow<Boolean>? = null

        @Synchronized
        private fun sharedEnabled(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedEnabledState ?: MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
                .also { sharedEnabledState = it }
    }
}
