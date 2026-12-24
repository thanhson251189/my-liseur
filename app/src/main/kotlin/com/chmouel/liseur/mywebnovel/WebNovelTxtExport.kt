package com.chmouel.liseur.mywebnovel

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.myimport.ImportChapterSplitter
import com.chmouel.liseur.myimport.ImportCleaner
import com.chmouel.liseur.myimport.ImportEpubBuilder
import com.chmouel.liseur.myimport.ImportException
import com.chmouel.liseur.myimport.ImportTextDecoder
import com.chmouel.liseur.myimport.MyImport
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class TxtExportStatus { RUNNING, DONE, FAILED }

data class TxtExportState(
    val status: TxtExportStatus,
    val partsDone: Int = 0,
    val partsTotal: Int = 0,
    val savedFileName: String? = null,
    val savedLocation: String? = null,
    val bookUrl: String? = null,
    val bookId: String? = null,
    val errorRes: Int? = null,
)

internal class TxtExportException(val errorRes: Int, cause: Throwable? = null) : Exception(cause)

private data class TxtBookRef(val fileUrl: String, val bookId: String)

/**
 * Downloads a source's TXT edition, keeps a readable UTF-8 `.txt` copy in
 * Downloads, and files the same text as an EPUB on the shelf so it opens in
 * the reader like any other book.
 */
internal object WebNovelTxtExporter {
    internal const val SUDUGU_CHAPTER_PATTERN =
        """^(\d{1,5}[.、．]\s*\S.{0,60}|(序章|楔子|引子|尾声|尾聲|终章|終章|番外).{0,40}|第[0-9０-９零〇一二三四五六七八九十百千万两]+[章节節回卷集部篇幕].{0,40})$"""

    private val SITE_HEADER_LINE = Regex("""^(《.*》|作者[:：].*|来源[:：].*|來源[:：].*|网址[:：].*|網址[:：].*)$""")

    suspend fun export(
        context: Context,
        webNovel: WebNovel,
        bookKey: String,
        onProgress: (done: Int, total: Int) -> Unit,
    ): TxtExportState = withContext(Dispatchers.IO) {
        val book = webNovel.dao.getBook(bookKey)
            ?: throw TxtExportException(R.string.webnovel_txt_download_failed)
        val source = WebNovelSourceRegistry.findById(book.sourceId)
            ?: throw TxtExportException(R.string.webnovel_txt_download_failed)
        val baseUrl = webNovel.effectiveBaseUrl(source)
        val download = source.txtDownload(webNovel.http, baseUrl, book.bookPath)
            ?.takeIf { it.parts.isNotEmpty() }
            ?: throw TxtExportException(R.string.webnovel_txt_download_failed)

        val total = download.parts.size
        onProgress(0, total)
        val decodedParts = ArrayList<String>(total)
        var totalBytes = 0L
        for ((index, part) in download.parts.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (index > 0) {
                val delaySeconds = webNovel.prefs.offlineDelaySeconds.value
                if (delaySeconds > 0) delay(delaySeconds * 1000L)
            }
            val referer = part.referer?.takeIf { it.isNotBlank() }?.let { resolveUrl(baseUrl, it) }
            val bytes = webNovel.http.getFileBytes(
                url = resolveUrl(baseUrl, part.url),
                maxBytes = WebNovelHttp.MAX_DOWNLOAD_BYTES,
                referer = referer,
            )
            currentCoroutineContext().ensureActive()
            totalBytes += bytes.size
            if (totalBytes > ImportTextDecoder.MAX_BYTES || !isTxtPayload(bytes)) {
                throw TxtExportException(R.string.webnovel_txt_download_failed)
            }
            decodedParts += ImportTextDecoder.decode(bytes).text
            onProgress(index + 1, total)
        }

        currentCoroutineContext().ensureActive()
        val merged = mergeTxtParts(source.id, decodedParts)
        if (merged.isBlank()) throw TxtExportException(R.string.webnovel_txt_download_failed)
        val title = book.title.trim().ifBlank { context.getString(R.string.webnovel_untitled_book) }
        val fileName = txtFileName(title)
        currentCoroutineContext().ensureActive()
        val savedLocation = writeTxtToDownloads(context, fileName, merged)
        currentCoroutineContext().ensureActive()
        val imported = importTxtAsEpub(context, book, source, title, merged)
        TxtExportState(
            status = TxtExportStatus.DONE,
            partsDone = total,
            partsTotal = total,
            savedFileName = fileName,
            savedLocation = savedLocation,
            bookUrl = imported.fileUrl,
            bookId = imported.bookId,
        )
    }

    private val ARCHIVE_MAGICS = listOf(
        byteArrayOf(0x50, 0x4B, 0x03, 0x04),
        byteArrayOf(0x52, 0x61, 0x72, 0x21),
        byteArrayOf(0x1F, 0x8B.toByte()),
        byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C),
    )

    /** Whether [bytes] look like a plain-text file rather than an HTML error page or a compressed archive. */
    internal fun isTxtPayload(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        if (ARCHIVE_MAGICS.any { magic ->
                bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] }
            }
        ) {
            return false
        }
        var start = 0
        when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte() -> start = 3
            bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
                (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())) -> start = 2
        }
        val probe = bytes.copyOfRange(start, minOf(bytes.size, start + 512))
            .toString(Charsets.ISO_8859_1)
            .trimStart()
            .lowercase()
        return !(probe.startsWith("<!doctype html") || probe.startsWith("<html") ||
            probe.startsWith("<?xml") || probe.startsWith("<script"))
    }

    internal fun mergeTxtParts(sourceId: String, parts: List<String>): String =
        parts.map { raw ->
            val text = if (sourceId == Sudugu520Source.id) stripSiteHeader(raw) else raw.trim()
            text.takeIf { it.isNotBlank() } ?: ""
        }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")

    /** Removes the repeated title/author/source header the sudugu520 TXT parts carry. */
    internal fun stripSiteHeader(text: String): String {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var start = 0
        var matched = false
        while (start < lines.size) {
            val trimmed = lines[start].trim()
            if (trimmed.isEmpty()) {
                start++
                continue
            }
            if (SITE_HEADER_LINE.matches(trimmed)) {
                matched = true
                start++
                continue
            }
            break
        }
        if (!matched) return text.trim()
        return lines.subList(start, lines.size).joinToString("\n").trim()
    }

    internal fun txtFileName(title: String): String {
        val cleaned = title.map { ch ->
            when {
                ch.code < 32 -> ' '
                ch in "\\/:*?\"<>|" -> ' '
                else -> ch
            }
        }.joinToString("")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
            .ifBlank { "book" }
            .take(80)
            .trim()
        return "$cleaned.txt"
    }

    private suspend fun writeTxtToDownloads(context: Context, fileName: String, text: String): String =
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            val bytes = text.toByteArray(Charsets.UTF_8)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val name = uniqueDownloadName(context, fileName)
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw TxtExportException(R.string.webnovel_txt_download_failed)
                try {
                    val stream = resolver.openOutputStream(uri)
                        ?: throw TxtExportException(R.string.webnovel_txt_download_failed)
                    stream.use { it.write(bytes) }
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                "${Environment.DIRECTORY_DOWNLOADS}/$name"
            } else {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    ?: File(context.filesDir, "downloads")
                if (!dir.exists()) dir.mkdirs()
                val base = fileName.removeSuffix(".txt")
                var file = File(dir, fileName)
                var n = 2
                while (file.exists()) {
                    file = File(dir, "$base ($n).txt")
                    n++
                }
                file.writeBytes(bytes)
                file.absolutePath
            }
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun uniqueDownloadName(context: Context, fileName: String): String {
        val base = fileName.removeSuffix(".txt")
        var candidate = fileName
        var n = 2
        while (downloadNameExists(context, candidate) && n < 100) {
            candidate = "$base ($n).txt"
            n++
        }
        return candidate
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun downloadNameExists(context: Context, name: String): Boolean = runCatching {
        val projection = arrayOf(MediaStore.Downloads._ID)
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND " +
            "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(name, "${Environment.DIRECTORY_DOWNLOADS}%")
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            args,
            null,
        )?.use { it.moveToFirst() } ?: false
    }.getOrDefault(false)

    private suspend fun importTxtAsEpub(
        context: Context,
        book: WebBookEntity,
        source: WebNovelSource,
        title: String,
        text: String,
    ): TxtBookRef = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val self = currentCoroutineContext()[Job]
        val cancelled = { self?.isActive == false }
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val customPattern = if (source.id == Sudugu520Source.id) SUDUGU_CHAPTER_PATTERN else null
        val rawChapters = try {
            ImportChapterSplitter.splitLines(
                lines = lines,
                custom = customPattern,
                preambleLabel = context.getString(R.string.myimport_preamble),
                partLabel = { context.getString(R.string.myimport_part, it + 1) },
                cancelled = cancelled,
            )
        } catch (e: ImportException) {
            throw TxtExportException(R.string.webnovel_txt_download_failed, e)
        }
        val cleanOptions = runCatching { MyImport.get(context).prefs.cleanOptions.value }.getOrNull()
        val cleaned = cleanOptions?.let { ImportCleaner.clean(rawChapters, it, cancelled).chapters }.orEmpty()
        val chapters = cleaned.ifEmpty { rawChapters }
        if (chapters.isEmpty()) throw TxtExportException(R.string.webnovel_txt_download_failed)

        val author = book.author.trim()
        val language = source.language.bcp47
        val digest = digestOf(title, author, language, chapters, cancelled)
        currentCoroutineContext().ensureActive()
        val directory = File(context.filesDir, "myimport").apply { mkdirs() }
        val output = File(directory, "$digest.epub")
        ImportEpubBuilder.build(
            outputFile = output,
            identifier = "urn:myimport:$digest",
            title = title,
            author = author,
            language = language,
            chapters = chapters,
        )
        currentCoroutineContext().ensureActive()
        val imported = context.container.libraryRepository.importExternalBook(Uri.fromFile(output))
            ?: throw TxtExportException(R.string.webnovel_txt_download_failed)
        TxtBookRef(
            fileUrl = imported.openableUri() ?: Uri.fromFile(output).toString(),
            bookId = imported.url,
        )
    }

    private fun digestOf(
        title: String,
        author: String,
        language: String,
        chapters: List<com.chmouel.liseur.myimport.SplitChapter>,
        cancelled: () -> Boolean,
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

    private val SEPARATOR = byteArrayOf(0)
}
