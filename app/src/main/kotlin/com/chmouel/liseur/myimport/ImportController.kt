package com.chmouel.liseur.myimport

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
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
    private var recleanJob: Job? = null

    private enum class LastAction { PREVIEW, IMPORT }

    private data class PreviewRequest(val uri: Uri, val charset: String?, val pattern: String?)
    private data class ImportRequest(val title: String, val author: String, val language: String)

    @Volatile
    private var lastPreviewRequest: PreviewRequest? = null
    @Volatile
    private var lastImportRequest: ImportRequest? = null
    @Volatile
    private var lastPreviewState: ImportState.Preview? = null
    @Volatile
    private var rawPreview: ImportState.Preview? = null
    @Volatile
    private var reparseFallback: ImportState.Preview? = null
    @Volatile
    private var importFallback: ImportState.Preview? = null
    @Volatile
    private var lastAction: LastAction? = null

    /** Reads [uri], splits it into chapters and shows a preview; [pattern] overrides chapter detection. */
    fun preview(uri: Uri, charset: String? = null, pattern: String? = null) {
        val current = _state.value
        if (current is ImportState.Importing) return
        lastPreviewRequest = PreviewRequest(uri, charset, pattern)
        lastImportRequest = null
        lastAction = LastAction.PREVIEW
        reparseFallback = (current as? ImportState.Preview)?.takeIf { it.uri == uri }
        val previous = job
        job = scope.launch {
            previous?.cancelAndJoin()
            // The chapter pattern runs on RE2J (linear time); reject what it cannot compile
            // before reading the whole file, so the preview keeps showing the pattern error.
            val custom = pattern?.takeIf { it.isNotBlank() }
            val patternError = custom?.let(ImportChapterSplitter::chapterPatternError)
            if (patternError != null) {
                ensureActive()
                val stateNow = _state.value
                reparseFallback = null
                _state.value = if (stateNow is ImportState.Preview) {
                    stateNow.copy(chapterPattern = pattern.orEmpty(), patternError = patternError)
                } else {
                    ImportState.Failed(ImportError.BAD_PATTERN, patternError)
                }
                return@launch
            }
            _state.value = ImportState.Working(ImportStep.READING)
            try {
                // Cancellation reaches the CPU-bound splitter and cleaner through this flag:
                // they run on the same IO thread and a new command joins (cancelAndJoin) the
                // old job, so an uninterruptible step would wedge every later import.
                val self = currentCoroutineContext()[Job]
                val cancelled = { self?.isActive == false }
                val bytes = readAll(uri)
                ensureActive()
                _state.value = ImportState.Working(ImportStep.PARSING)
                val document = ImportDocumentParser.parse(bytes, displayName(uri), mimeOf(uri), charset)
                ensureActive()
                val metadata = ImportChapterSplitter.detectMetadata(document.text)
                val lines = ImportChapterSplitter.stripMetadataLines(document.text, cancelled)
                ensureActive()
                val chapters = ImportChapterSplitter.splitLines(
                    lines = lines,
                    custom = custom,
                    markdown = document.format != ImportFormat.TXT,
                    preambleLabel = appContext.getString(R.string.myimport_preamble),
                    partLabel = { appContext.getString(R.string.myimport_part, it + 1) },
                    cancelled = cancelled,
                )
                ensureActive()
                val languageSample = buildString {
                    for (line in lines) {
                        if (length >= LANGUAGE_SAMPLE_CHARS) break
                        append(line).append('\n')
                    }
                }
                val parsed = ImportState.Preview(
                    uri = uri,
                    fileName = displayName(uri),
                    charset = document.charsetName,
                    detectedTitle = metadata.title
                        ?: document.titleFromContent
                        ?: document.titleFromFile,
                    detectedAuthor = metadata.author,
                    detectedLanguage = ImportDocumentParser.detectLanguage(languageSample),
                    chapters = chapters,
                    chapterPattern = pattern.orEmpty(),
                    requestedCharset = charset,
                )
                rawPreview = parsed
                reparseFallback = null
                val ready = applyClean(parsed, prefs.cleanOptions.value, cancelled)
                ensureActive()
                lastPreviewState = ready
                _state.value = ready
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportException) {
                currentCoroutineContext().ensureActive()
                _state.value = ImportState.Failed(e.error, e.detail)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _state.value = ImportState.Failed(ImportError.FAILED, e.message)
            }
        }
    }

    /** Re-runs cleaning over the already parsed preview when a cleanup option changes. */
    fun reclean() {
        val base = rawPreview ?: return
        if (_state.value !is ImportState.Preview) return
        val options = prefs.cleanOptions.value
        val previous = job
        val launched = scope.launch {
            previous?.cancelAndJoin()
            if (_state.value !is ImportState.Preview) return@launch
            val self = currentCoroutineContext()[Job]
            val ready = applyClean(base, options) { self?.isActive == false }
            ensureActive()
            if (_state.value is ImportState.Preview) {
                lastPreviewState = ready
                _state.value = ready
            }
        }
        recleanJob = launched
        job = launched
    }

    private fun applyClean(
        preview: ImportState.Preview,
        options: ImportCleanOptions,
        cancelled: () -> Boolean = { false },
    ): ImportState.Preview {
        val result = ImportCleaner.clean(preview.chapters, options, cancelled)
        return preview.copy(chapters = result.chapters, cleanStats = result.stats)
    }

    /** Builds the EPUB for the previewed chapters and files it on the shelf. */
    fun importNow(title: String, author: String, language: String) {
        val current = _state.value
        if (current is ImportState.Importing) return
        val preview = (current as? ImportState.Preview) ?: lastPreviewState ?: return
        lastImportRequest = ImportRequest(title, author, language)
        lastAction = LastAction.IMPORT
        importFallback = preview
        val previous = job
        val pendingReclean = recleanJob
        job = scope.launch {
            // Wait for an active reclean to finish so the imported book matches the checkboxes;
            // cancel-and-join any other job (including a cancelled build still cleaning up its temp file).
            if (previous != null && previous === pendingReclean && previous.isActive) {
                previous.join()
            } else {
                previous?.cancelAndJoin()
            }
            // A reclean may have replaced the preview while we waited for the old job.
            val latest = (_state.value as? ImportState.Preview) ?: lastPreviewState ?: preview
            _state.value = ImportState.Importing(ImportStep.BUILDING)
            val self = currentCoroutineContext()[Job]
            val cancelled = { self?.isActive == false }
            val cleanTitle = title.trim().ifEmpty { latest.detectedTitle }
            val directory = java.io.File(appContext.filesDir, "myimport").apply { mkdirs() }
            var epub: java.io.File? = null
            var existedBefore = false
            var shelving = false
            try {
                val digest = digestOf(cleanTitle, author.trim(), language.trim(), latest.chapters, cancelled)
                ensureActive()
                val output = java.io.File(directory, "$digest.epub")
                existedBefore = output.isFile
                epub = output
                ImportEpubBuilder.build(
                    outputFile = output,
                    identifier = "urn:myimport:$digest",
                    title = cleanTitle,
                    author = author.trim(),
                    language = language.trim(),
                    chapters = latest.chapters,
                    cancelled = cancelled,
                )
                ensureActive()
                shelving = true
                _state.value = ImportState.Importing(ImportStep.SHELVING)
                val book = appContext.container.libraryRepository.importExternalBook(Uri.fromFile(output))
                ensureActive()
                _state.value = if (book != null) ImportState.Done(cleanTitle) else ImportState.Failed(ImportError.FAILED)
            } catch (e: CancellationException) {
                discardUnfinishedEpub(epub, existedBefore, shelving)
                throw e
            } catch (e: ImportException) {
                discardUnfinishedEpub(epub, existedBefore, shelving)
                currentCoroutineContext().ensureActive()
                _state.value = ImportState.Failed(e.error, e.detail)
            } catch (e: Exception) {
                discardUnfinishedEpub(epub, existedBefore, shelving)
                currentCoroutineContext().ensureActive()
                _state.value = ImportState.Failed(ImportError.FAILED, e.message)
            }
        }
    }

    /** Drops an EPUB this run created when it is cancelled or fails before the library took it. */
    private fun discardUnfinishedEpub(epub: java.io.File?, existedBefore: Boolean, shelving: Boolean) {
        if (!shelving && !existedBefore) epub?.delete()
    }

    /** Retries whichever operation (preview or import) ended in [ImportState.Failed]. */
    fun retry() {
        if (_state.value !is ImportState.Failed) return
        when (lastAction) {
            LastAction.IMPORT -> lastImportRequest?.let { importNow(it.title, it.author, it.language) }
            LastAction.PREVIEW, null -> lastPreviewRequest?.let { preview(it.uri, it.charset, it.pattern) }
        }
    }

    /** Cancels a running parse or import and returns to the previous screen state. */
    fun cancel() {
        when (val current = _state.value) {
            is ImportState.Working -> {
                // Keep the job reference so the next action cancelAndJoin()s it before touching the same file.
                job?.cancel()
                _state.value = reparseFallback ?: ImportState.Idle
                reparseFallback = null
            }
            is ImportState.Importing -> {
                // Once the archive is already being handed to the library, let that short
                // step finish instead of reporting a cancel while the book still appears.
                if (current.step == ImportStep.SHELVING) return
                job?.cancel()
                _state.value = importFallback ?: lastPreviewState ?: ImportState.Idle
                importFallback = null
            }
            else -> Unit
        }
    }

    fun reset() {
        job?.cancel()
        recleanJob = null
        lastPreviewRequest = null
        lastImportRequest = null
        lastPreviewState = null
        rawPreview = null
        reparseFallback = null
        importFallback = null
        lastAction = null
        _state.value = ImportState.Idle
    }

    /**
     * Frees a finished preview (and the raw chapters kept for recleaning) once the
     * import screen is really left, so the singleton does not hold a whole book in
     * memory until the next import. A running parse or import is left alone.
     */
    fun releasePreview() {
        when (_state.value) {
            is ImportState.Preview, is ImportState.Failed, is ImportState.Done -> reset()
            else -> Unit
        }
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
        cancelled: () -> Boolean = { false },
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
            if (cancelled()) throw CancellationException()
            feed(chapter.title)
            feed(chapter.text)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private companion object {
        val SEPARATOR = byteArrayOf(0)
        // ImportDocumentParser.detectLanguage only reads this many characters.
        const val LANGUAGE_SAMPLE_CHARS = 200_000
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
    private val cleanState = sharedCleanOptions(prefs)

    val enabled: StateFlow<Boolean> = enabledState.asStateFlow()
    val cleanOptions: StateFlow<ImportCleanOptions> = cleanState.asStateFlow()

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        enabledState.value = value
    }

    fun setCleanEnabled(value: Boolean) = updateClean { it.copy(enabled = value) }

    fun setCleanDuplicates(value: Boolean) = updateClean { it.copy(duplicates = value) }

    fun setCleanTitleEcho(value: Boolean) = updateClean { it.copy(titleEcho = value) }

    fun setCleanAdsByPattern(value: Boolean) = updateClean { it.copy(adsByPattern = value) }

    fun setCleanAdsRepeated(value: Boolean) = updateClean { it.copy(adsRepeated = value) }

    private fun updateClean(transform: (ImportCleanOptions) -> ImportCleanOptions) {
        val next = transform(cleanState.value)
        prefs.edit()
            .putBoolean(KEY_CLEAN_ENABLED, next.enabled)
            .putBoolean(KEY_CLEAN_DUPLICATES, next.duplicates)
            .putBoolean(KEY_CLEAN_TITLE_ECHO, next.titleEcho)
            .putBoolean(KEY_CLEAN_ADS_PATTERN, next.adsByPattern)
            .putBoolean(KEY_CLEAN_ADS_REPEATED, next.adsRepeated)
            .apply()
        cleanState.value = next
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_CLEAN_ENABLED = "clean_enabled"
        const val KEY_CLEAN_DUPLICATES = "clean_duplicates"
        const val KEY_CLEAN_TITLE_ECHO = "clean_title_echo"
        const val KEY_CLEAN_ADS_PATTERN = "clean_ads_pattern"
        const val KEY_CLEAN_ADS_REPEATED = "clean_ads_repeated"

        @Volatile
        private var sharedEnabledState: MutableStateFlow<Boolean>? = null

        @Synchronized
        private fun sharedEnabled(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedEnabledState ?: MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
                .also { sharedEnabledState = it }

        @Volatile
        private var sharedCleanState: MutableStateFlow<ImportCleanOptions>? = null

        @Synchronized
        private fun sharedCleanOptions(prefs: SharedPreferences): MutableStateFlow<ImportCleanOptions> =
            sharedCleanState ?: MutableStateFlow(
                ImportCleanOptions(
                    enabled = prefs.getBoolean(KEY_CLEAN_ENABLED, true),
                    duplicates = prefs.getBoolean(KEY_CLEAN_DUPLICATES, true),
                    titleEcho = prefs.getBoolean(KEY_CLEAN_TITLE_ECHO, true),
                    adsByPattern = prefs.getBoolean(KEY_CLEAN_ADS_PATTERN, true),
                    adsRepeated = prefs.getBoolean(KEY_CLEAN_ADS_REPEATED, true),
                ),
            ).also { sharedCleanState = it }
    }
}
