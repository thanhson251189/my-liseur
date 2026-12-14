package com.chmouel.liseur.mywebnovel

import android.content.Context
import android.net.Uri
import androidx.room.Room
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.mymoxhimt.MoxhiPreferences
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-wide singleton for the `mywebnovel` module.
 * Owns its own Room database (`mywebnovel.db`), preferences, HTTP client,
 * EPUB directory (`files/mywebnovel/`), and background downloader.
 */
class WebNovel private constructor(context: Context) {
    internal val appContext: Context = context.applicationContext
    val prefs: WebNovelPreferences = WebNovelPreferences(appContext)
    internal val http: WebNovelHttp = WebNovelHttp()
    internal val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val db: WebNovelDatabase by lazy {
        Room.databaseBuilder(appContext, WebNovelDatabase::class.java, WebNovelDatabase.NAME)
            .addMigrations(WebNovelDatabase.MIGRATION_1_2)
            .build()
    }

    val dao: WebNovelDao get() = db.dao()

    val downloader: WebNovelDownloader by lazy { WebNovelDownloader(scope, this) }
    val displayTranslator: WebNovelDisplayTranslator by lazy { WebNovelDisplayTranslator(this) }

    init {
        val moxhiPrefs = MoxhiPreferences(appContext)
        val currentModel = moxhiPrefs.modelChoice.value.name
        val previousModel = prefs.lastMoxhiModel()
        if (previousModel != null && previousModel != currentModel) {
            scope.launch {
                dao.clearTranslations()
                displayTranslator.clearMemoryCache()
            }
        }
        if (previousModel != currentModel) {
            prefs.setLastMoxhiModel(currentModel)
        }
        scope.launch {
            moxhiPrefs.modelChoice.drop(1).collect { next ->
                dao.clearTranslations()
                displayTranslator.clearMemoryCache()
                prefs.setLastMoxhiModel(next.name)
            }
        }
    }

    internal val epubDir: File
        get() = File(appContext.filesDir, EPUB_DIR).apply { if (!exists()) mkdirs() }

    internal val coverDir: File
        get() = File(appContext.filesDir, COVER_DIR).apply { if (!exists()) mkdirs() }

    internal val placeholderChapterText: String
        get() = appContext.getString(R.string.webnovel_chapter_placeholder)

    internal val chapterLoadErrorHeading: String
        get() = appContext.getString(R.string.webnovel_chapter_error_heading)

    internal val chapterLoadErrorHint: String
        get() = appContext.getString(R.string.webnovel_chapter_error_hint)

    fun observeSavedBooks(): Flow<List<WebBookEntity>> = dao.observeBooks()

    fun effectiveBaseUrl(source: WebNovelSource): String = prefs.effectiveBaseUrl(source)

    fun resolveCoverUrl(sourceId: String, coverPath: String?): String? {
        val clean = coverPath?.takeIf { it.isNotBlank() } ?: return null
        val source = WebNovelSourceRegistry.findById(sourceId) ?: return clean
        return resolveUrl(effectiveBaseUrl(source), clean)
    }

    fun languageTagForBook(bookKey: String): String {
        val sourceId = bookKey.substringBefore('|')
        return WebNovelSourceRegistry.findById(sourceId)?.language?.bcp47 ?: "zh-Hans"
    }

    suspend fun loadDetailAndSave(source: WebNovelSource, bookPath: String): WebNovelDetail {
        val baseUrl = effectiveBaseUrl(source)
        val detail = source.detail(http, baseUrl, bookPath)
        val key = bookKeyOf(source.id, bookPath)
        val now = System.currentTimeMillis()
        val existing = dao.getBook(key)
        val slug = existing?.fileSlug ?: fileSlugOf(key)

        val mergedChapters = mergeChapters(key, existingChapters = dao.getChapters(key), detail.chapters)
        val downloadedCount = mergedChapters.count { it.contentText != null }

        val book = WebBookEntity(
            bookKey = key,
            sourceId = source.id,
            bookPath = bookPath,
            fileSlug = slug,
            title = detail.title.ifBlank { existing?.title ?: bookPath },
            author = detail.author.ifBlank { existing?.author.orEmpty() },
            coverPath = detail.coverPath ?: existing?.coverPath,
            localCoverPath = existing?.localCoverPath,
            status = detail.status ?: existing?.status,
            description = detail.description.ifBlank { existing?.description.orEmpty() },
            totalChapters = mergedChapters.size,
            downloadedChapters = downloadedCount,
            epubPath = existing?.epubPath,
            shelved = existing?.shelved ?: false,
            lastOpenedAt = existing?.lastOpenedAt ?: 0L,
            updatedAt = now,
        )
        dao.upsertBook(book)
        if (mergedChapters.isNotEmpty()) {
            dao.upsertChapters(mergedChapters)
        }
        if (existing?.epubPath != null && mergedChapters.size > (existing.totalChapters)) {
            rebuildEpubAndMaybeShelve(key, addToShelf = existing.shelved)
        }
        return detail
    }

    /**
     * Preserves all existing chapter content and indices when refreshing the table of contents;
     * new chapters are appended cleanly so existing `href`s never shift.
     */
    private fun mergeChapters(
        bookKey: String,
        existingChapters: List<WebChapterEntity>,
        remoteChapters: List<WebNovelChapterRef>,
    ): List<WebChapterEntity> {
        if (existingChapters.isEmpty()) {
            return remoteChapters.mapIndexed { idx, ref ->
                WebChapterEntity(
                    bookKey = bookKey,
                    chapterIndex = idx,
                    chapterPath = ref.chapterPath,
                    title = ref.title,
                )
            }
        }
        val byPath = existingChapters.associateBy { it.chapterPath }
        val result = ArrayList<WebChapterEntity>(maxOf(existingChapters.size, remoteChapters.size))
        val usedPaths = HashSet<String>(existingChapters.size)
        for (old in existingChapters.sortedBy { it.chapterIndex }) {
            result += old
            usedPaths += old.chapterPath
        }
        for (ref in remoteChapters) {
            if (ref.chapterPath !in usedPaths) {
                val nextIndex = result.size
                result += WebChapterEntity(
                    bookKey = bookKey,
                    chapterIndex = nextIndex,
                    chapterPath = ref.chapterPath,
                    title = ref.title,
                )
                usedPaths += ref.chapterPath
            } else {
                val idx = result.indexOfFirst { it.chapterPath == ref.chapterPath }
                if (idx >= 0 && result[idx].title != ref.title && ref.title.isNotBlank()) {
                    result[idx] = result[idx].copy(title = ref.title)
                }
            }
        }
        return result
    }

    suspend fun fetchAndCacheChapter(bookKey: String, chapterIndex: Int): String? {
        val existing = dao.getChapter(bookKey, chapterIndex) ?: return null
        if (existing.contentText != null) return existing.contentText
        val book = dao.getBook(bookKey) ?: return null
        val source = WebNovelSourceRegistry.findById(book.sourceId) ?: return null
        val baseUrl = effectiveBaseUrl(source)
        val content = source.chapterContent(http, baseUrl, existing.chapterPath).trim()
        if (content.isEmpty()) return null
        dao.saveChapterAndUpdateCount(bookKey, chapterIndex, content, System.currentTimeMillis())
        return content
    }

    /** Ensures the skeleton (or full) EPUB exists on disk and marks the book as opened. */
    suspend fun prepareBookForReading(bookKey: String): File? = withContext(Dispatchers.IO) {
        val book = dao.getBook(bookKey) ?: return@withContext null
        val epubFile = File(epubDir, "${book.fileSlug}.epub")
        if (!epubFile.isFile || book.epubPath != epubFile.absolutePath) {
            rebuildEpubAndMaybeShelve(bookKey, addToShelf = book.shelved)
        }
        dao.markOpened(bookKey, System.currentTimeMillis())
        epubFile.takeIf { it.isFile }
    }

    suspend fun rebuildEpubAndMaybeShelve(bookKey: String, addToShelf: Boolean): File? = withContext(Dispatchers.IO) {
        val book = dao.getBook(bookKey) ?: return@withContext null
        val chapters = dao.getChapters(bookKey)
        val epubFile = File(epubDir, "${book.fileSlug}.epub")
        val coverBytes = loadOrFetchCover(book)
        val language = languageTagForBook(bookKey)
        WebNovelEpubBuilder.buildEpub(
            outputFile = epubFile,
            book = book,
            chapters = chapters,
            language = language,
            placeholderText = placeholderChapterText,
            coverBytes = coverBytes,
        )
        val now = System.currentTimeMillis()
        dao.setEpubPath(bookKey, epubFile.absolutePath, now)
        if (addToShelf) {
            try {
                appContext.container.libraryRepository.importExternalBook(Uri.fromFile(epubFile))
                dao.setShelved(bookKey, true, now)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the built EPUB even if library indexing fails.
            }
        }
        epubFile
    }

    private suspend fun loadOrFetchCover(book: WebBookEntity): ByteArray? {
        book.localCoverPath?.let { path ->
            val file = File(path)
            if (file.isFile) return runCatching { file.readBytes() }.getOrNull()
        }
        val coverUrl = resolveCoverUrl(book.sourceId, book.coverPath) ?: return null
        val bytes = http.getBytes(coverUrl) ?: return null
        val target = File(coverDir, "${book.fileSlug}.jpg")
        runCatching { target.writeBytes(bytes) }
        if (target.isFile) dao.setLocalCoverPath(book.bookKey, target.absolutePath)
        return bytes
    }

    suspend fun clearBookCache(bookKey: String) = withContext(Dispatchers.IO) {
        downloader.pause(bookKey)
        dao.clearBookCache(bookKey, System.currentTimeMillis())
        val book = dao.getBook(bookKey)
        if (book?.epubPath != null && File(book.epubPath).isFile) {
            rebuildEpubAndMaybeShelve(bookKey, addToShelf = book.shelved)
        }
    }

    suspend fun clearAllCaches() = withContext(Dispatchers.IO) {
        dao.clearAllCaches(System.currentTimeMillis())
        dao.clearTranslations()
        displayTranslator.clearMemoryCache()
    }

    suspend fun deleteSavedBook(bookKey: String) = withContext(Dispatchers.IO) {
        downloader.clearStatus(bookKey)
        val book = dao.getBook(bookKey)
        if (book != null && !book.shelved) {
            book.epubPath?.let { File(it).delete() }
            book.localCoverPath?.let { File(it).delete() }
        }
        dao.deleteBookAndChapters(bookKey)
    }

    companion object {
        internal const val EPUB_DIR = "mywebnovel"
        private const val COVER_DIR = "mywebnovel_covers"

        @Volatile
        private var instance: WebNovel? = null

        fun get(context: Context): WebNovel =
            instance ?: synchronized(this) {
                instance ?: WebNovel(context).also { instance = it }
            }
    }
}
