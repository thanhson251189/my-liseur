package com.chmouel.liseur.mywebnovel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.room.Room
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.mymoxhimt.MoxhiPreferences
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val epubLocks = ConcurrentHashMap<String, Mutex>()

    private fun epubLock(bookKey: String): Mutex =
        epubLocks.computeIfAbsent(bookKey) { Mutex() }

    private val db: WebNovelDatabase by lazy {
        Room.databaseBuilder(appContext, WebNovelDatabase::class.java, WebNovelDatabase.NAME)
            .addMigrations(WebNovelDatabase.MIGRATION_1_2, WebNovelDatabase.MIGRATION_2_3)
            .build()
    }

    val dao: WebNovelDao get() = db.dao()

    val downloader: WebNovelDownloader by lazy { WebNovelDownloader(scope, this) }
    val displayTranslator: WebNovelDisplayTranslator by lazy { WebNovelDisplayTranslator(this) }

    private val _txtExports = MutableStateFlow<Map<String, TxtExportState>>(emptyMap())
    val txtExports: StateFlow<Map<String, TxtExportState>> = _txtExports.asStateFlow()
    private val txtExportJobs = ConcurrentHashMap<String, Job>()
    private val txtExportLock = Any()

    /** Downloads the source's TXT edition, saves it in Downloads and shelves it as an EPUB. */
    fun startTxtExport(bookKey: String) {
        synchronized(txtExportLock) {
            if (txtExportJobs[bookKey]?.isActive == true) return
            updateTxtExport(bookKey, TxtExportState(status = TxtExportStatus.RUNNING))
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val self = currentCoroutineContext()[Job]
                fun publish(state: TxtExportState) {
                    synchronized(txtExportLock) {
                        if (txtExportJobs[bookKey] === self) updateTxtExport(bookKey, state)
                    }
                }
                try {
                    val done = WebNovelTxtExporter.export(appContext, this@WebNovel, bookKey) { done, total ->
                        publish(
                            TxtExportState(
                                status = TxtExportStatus.RUNNING,
                                partsDone = done,
                                partsTotal = total,
                            ),
                        )
                    }
                    publish(done)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: TxtExportException) {
                    Log.w(TAG, "TXT export failed for $bookKey", e)
                    publish(TxtExportState(status = TxtExportStatus.FAILED, errorRes = e.errorRes))
                } catch (e: Exception) {
                    Log.w(TAG, "TXT export failed for $bookKey", e)
                    publish(
                        TxtExportState(status = TxtExportStatus.FAILED, errorRes = R.string.webnovel_txt_download_failed),
                    )
                }
            }
            txtExportJobs[bookKey] = job
            job.invokeOnCompletion {
                synchronized(txtExportLock) { txtExportJobs.remove(bookKey, job) }
            }
            job.start()
        }
    }

    fun cancelTxtExport(bookKey: String) {
        synchronized(txtExportLock) {
            txtExportJobs.remove(bookKey)?.cancel()
            _txtExports.update { it - bookKey }
        }
    }

    fun clearTxtExport(bookKey: String) {
        synchronized(txtExportLock) {
            if (txtExportJobs[bookKey]?.isActive == true) return
            _txtExports.update { it - bookKey }
        }
    }

    private fun updateTxtExport(bookKey: String, state: TxtExportState) {
        _txtExports.update { it + (bookKey to state) }
    }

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
            prefs.migrateOutdatedCustomUrls(WebNovelSourceRegistry.sources)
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

    /** Every book opened or downloaded, shown in the History (Nhật ký) tab. */
    fun observeHistoryBooks(): Flow<List<WebBookEntity>> = dao.observeBooks()

    /** Only books the user explicitly bookmarked, shown in the Saved (Đã lưu) tab. */
    fun observeFavoriteBooks(): Flow<List<WebBookEntity>> = dao.observeFavoriteBooks()

    /**
     * Saves a lightweight book row as soon as the detail screen opens so the
     * bookmark can be toggled before the table of contents finishes loading.
     */
    suspend fun ensureBookSaved(
        sourceId: String,
        bookPath: String,
        summary: WebNovelSummary?,
    ): WebBookEntity = withContext(Dispatchers.IO) {
        val key = bookKeyOf(sourceId, bookPath)
        val existing = dao.getBook(key)
        if (existing != null) return@withContext existing
        val now = System.currentTimeMillis()
        val book = WebBookEntity(
            bookKey = key,
            sourceId = sourceId,
            bookPath = bookPath,
            fileSlug = fileSlugOf(key),
            title = summary?.title?.trim()?.takeIf { it.isNotEmpty() }
                ?: appContext.getString(R.string.webnovel_untitled_book),
            author = summary?.author.orEmpty(),
            coverPath = summary?.coverPath,
            status = summary?.status,
            description = summary?.description.orEmpty(),
            updatedAt = now,
        )
        dao.upsertBook(book)
        book
    }

    suspend fun setBookFavorite(bookKey: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        dao.setFavorite(bookKey, favorite, System.currentTimeMillis())
    }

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
        val (_, needsRebuild) = dao.saveBookAndMergeChapters(
            bookKey = key,
            sourceId = source.id,
            bookPath = bookPath,
            detail = detail,
            now = System.currentTimeMillis(),
            fallbackTitle = appContext.getString(R.string.webnovel_untitled_book),
        )
        if (needsRebuild) {
            val latestBook = dao.getBook(key)
            rebuildEpubAndMaybeShelve(key, addToShelf = latestBook?.shelved ?: false)
        }
        return detail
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
        val epubFile = epubLock(bookKey).withLock {
            val book = dao.getBook(bookKey) ?: return@withContext null
            val target = File(epubDir, "${book.fileSlug}.epub")
            if (!target.isFile || book.epubPath != target.absolutePath) {
                rebuildEpubLocked(bookKey, addToShelf = book.shelved).first
            } else {
                target
            }
        }
        dao.markOpened(bookKey, System.currentTimeMillis())
        epubFile?.takeIf { it.isFile }
    }

    suspend fun rebuildEpubAndMaybeShelve(bookKey: String, addToShelf: Boolean): File? = withContext(Dispatchers.IO) {
        epubLock(bookKey).withLock {
            rebuildEpubLocked(bookKey, addToShelf).first
        }
    }

    suspend fun shelveBook(bookKey: String): Boolean = withContext(Dispatchers.IO) {
        epubLock(bookKey).withLock {
            // No table of contents yet (detail still loading): a shelf copy would be an empty
            // draft, so refuse instead of importing placeholder metadata.
            if (dao.getChapters(bookKey).isEmpty()) return@withLock false
            rebuildEpubLocked(bookKey, addToShelf = true).second
        }
    }

    private suspend fun rebuildEpubLocked(bookKey: String, addToShelf: Boolean): Pair<File?, Boolean> {
        val book = dao.getBook(bookKey) ?: return null to false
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
        var shelved = book.shelved
        if (addToShelf) {
            try {
                val imported = appContext.container.libraryRepository.importExternalBook(Uri.fromFile(epubFile))
                if (imported != null) {
                    dao.setShelved(bookKey, true, now)
                    shelved = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keep the built EPUB even if library indexing fails.
                Log.w(TAG, "Adding the web novel to the library failed", e)
            }
        }
        return epubFile to shelved
    }

    private suspend fun loadOrFetchCover(book: WebBookEntity): ByteArray? {
        book.localCoverPath?.let { path ->
            val file = File(path)
            if (file.isFile) {
                val cached = runCatching { file.readBytes() }.getOrNull()
                if (WebNovelEpubBuilder.detectCoverImage(cached) != null) return cached
            }
        }
        val coverUrl = resolveCoverUrl(book.sourceId, book.coverPath) ?: return null
        val bytes = http.getBytes(coverUrl) ?: return null
        if (WebNovelEpubBuilder.detectCoverImage(bytes) == null) return null
        val target = File(coverDir, "${book.fileSlug}.img")
        runCatching { target.writeBytes(bytes) }
        if (target.isFile) dao.setLocalCoverPath(book.bookKey, target.absolutePath)
        return bytes
    }

    suspend fun clearBookCache(bookKey: String) = withContext(Dispatchers.IO) {
        downloader.pauseAndWait(bookKey)
        epubLock(bookKey).withLock {
            dao.clearBookCache(bookKey, System.currentTimeMillis())
            val book = dao.getBook(bookKey)
            if (book?.epubPath != null && File(book.epubPath).isFile) {
                rebuildEpubLocked(bookKey, addToShelf = book.shelved)
            }
        }
    }

    suspend fun clearAllCaches() = withContext(Dispatchers.IO) {
        downloader.pauseAllAndWait()
        val books = dao.getAllBooks()
        val now = System.currentTimeMillis()
        dao.clearAllCaches(now)
        dao.clearTranslations()
        displayTranslator.clearMemoryCache()
        for (book in books) {
            epubLock(book.bookKey).withLock {
                if (book.shelved && book.epubPath != null) {
                    rebuildEpubLocked(book.bookKey, addToShelf = true)
                } else {
                    book.epubPath?.let { runCatching { File(it).delete() } }
                    dao.setEpubPath(book.bookKey, null, now)
                }
            }
        }
    }

    suspend fun deleteSavedBook(bookKey: String) = withContext(Dispatchers.IO) {
        cancelTxtExport(bookKey)
        downloader.clearStatusAndWait(bookKey)
        epubLock(bookKey).withLock {
            val book = dao.getBook(bookKey)
            if (book != null) {
                book.localCoverPath?.let { runCatching { File(it).delete() } }
                if (!book.shelved) {
                    book.epubPath?.let { runCatching { File(it).delete() } }
                }
            }
            dao.deleteBookAndChapters(bookKey)
        }
    }

    companion object {
        private const val TAG = "WebNovel"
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
