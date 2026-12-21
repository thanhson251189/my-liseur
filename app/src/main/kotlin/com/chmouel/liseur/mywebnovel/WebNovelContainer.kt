package com.chmouel.liseur.mywebnovel

import com.chmouel.liseur.R
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.resource.Resource

/**
 * Readium publication container overlay for web novels.
 *
 * - Before [enableNetwork] is called (during `publicationOpener.open`, `TextFixFeature`
 *   sampling, and initial TOC checks), zero network calls are allowed.
 * - `length()` never blocks on network: uncached chapters report an estimate.
 * - Once [enableNetwork] is called, reading an uncached chapter fetches it on-demand
 *   and caches clean text into `mywebnovel.db`, while a sliding-window coroutine
 *   prefetches the next `N` chapters spaced by `M` seconds.
 */
class WebNovelContainer internal constructor(
    private val delegate: Container<Resource>,
    private val bookKey: String,
    private val webNovel: WebNovel,
) : Container<Resource> {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<Int, Deferred<String?>>()
    private val renderCacheLock = Any()
    private val renderedCache = object : LinkedHashMap<Int, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>?): Boolean =
            size > MAX_RENDERED_CACHE
    }

    @Volatile
    private var networkAllowed = false

    @Volatile
    private var prefetchJob: Job? = null

    @Volatile
    private var lastPrefetchIndex = -1

    private fun getCachedBytes(chapterIndex: Int): ByteArray? =
        synchronized(renderCacheLock) { renderedCache[chapterIndex] }

    private fun putCachedBytes(chapterIndex: Int, bytes: ByteArray) {
        synchronized(renderCacheLock) { renderedCache[chapterIndex] = bytes }
    }

    fun enableNetwork() {
        networkAllowed = true
    }

    override val entries: Set<Url>
        get() = delegate.entries

    override fun get(url: Url): Resource? {
        val base = delegate[url] ?: return null
        val chapterIndex = WebNovelEpubBuilder.parseChapterIndex(url.toString()) ?: return base
        return ChapterResource(base, chapterIndex)
    }

    suspend fun isChapterCached(url: Url): Boolean {
        val chapterIndex = WebNovelEpubBuilder.parseChapterIndex(url.toString()) ?: return true
        if (getCachedBytes(chapterIndex) != null) return true
        // Only the null flag, not SELECT *: opening a book asks this for every chapter.
        return webNovel.dao.hasChapterContent(bookKey, chapterIndex) == true
    }

    override fun close() {
        lastPrefetchIndex = -1
        prefetchJob?.cancel()
        scope.cancel()
        delegate.close()
    }

    private fun schedulePrefetch(currentIndex: Int) {
        if (!networkAllowed) return
        val prefetchCount = webNovel.prefs.onlinePrefetchCount.value
        if (prefetchCount <= 0) return
        if (currentIndex == lastPrefetchIndex && prefetchJob?.isActive == true) return

        lastPrefetchIndex = currentIndex
        prefetchJob?.cancel()
        val job = scope.launch {
            try {
                val book = webNovel.dao.getBook(bookKey) ?: return@launch
                val maxIndex = (book.totalChapters - 1).coerceAtLeast(0)
                val endIndex = (currentIndex + prefetchCount).coerceAtMost(maxIndex)
                for (target in (currentIndex + 1)..endIndex) {
                    val existing = webNovel.dao.getChapter(bookKey, target) ?: continue
                    if (existing.contentText != null) continue
                    val delaySeconds = webNovel.prefs.onlineDelaySeconds.value
                    if (delaySeconds > 0) {
                        delay(delaySeconds * 1000L)
                    }
                    fetchAndCacheChapter(target)
                }
            } finally {
                if (lastPrefetchIndex == currentIndex) {
                    lastPrefetchIndex = -1
                }
            }
        }
        prefetchJob = job
    }

    private suspend fun fetchAndCacheChapter(chapterIndex: Int): String? {
        val existing = webNovel.dao.getChapter(bookKey, chapterIndex)
        if (existing?.contentText != null) return existing.contentText

        val existingFlight = inFlight[chapterIndex]
        if (existingFlight != null) return existingFlight.await()

        lateinit var deferred: Deferred<String?>
        deferred = scope.async(start = CoroutineStart.LAZY) {
            try {
                webNovel.fetchAndCacheChapter(bookKey, chapterIndex)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                inFlight.remove(chapterIndex, deferred)
            }
        }
        val winner = inFlight.putIfAbsent(chapterIndex, deferred)
        return if (winner != null) {
            deferred.cancel()
            winner.await()
        } else {
            deferred.start()
            deferred.await()
        }
    }

    private inner class ChapterResource(
        private val base: Resource,
        private val chapterIndex: Int,
    ) : Resource {
        override val sourceUrl: AbsoluteUrl?
            get() = base.sourceUrl

        override suspend fun properties(): Try<Resource.Properties, ReadError> = base.properties()

        override suspend fun length(): Try<Long, ReadError> {
            getCachedBytes(chapterIndex)?.let { return Try.success(it.size.toLong()) }
            val chapter = webNovel.dao.getChapter(bookKey, chapterIndex)
            if (chapter?.contentText != null) {
                val bytes = renderCachedBytes(chapter.title, chapter.contentText)
                return Try.success(bytes.size.toLong())
            }
            return Try.success(ESTIMATED_CHAPTER_BYTES)
        }

        override suspend fun read(range: LongRange?): Try<ByteArray, ReadError> {
            getCachedBytes(chapterIndex)?.let { cached ->
                if (networkAllowed) schedulePrefetch(chapterIndex)
                return Try.success(slice(cached, range))
            }

            val chapter = webNovel.dao.getChapter(bookKey, chapterIndex)
            if (chapter?.contentText != null) {
                val bytes = renderCachedBytes(chapter.title, chapter.contentText)
                if (networkAllowed) schedulePrefetch(chapterIndex)
                return Try.success(slice(bytes, range))
            }

            if (!networkAllowed) {
                return base.read(range)
            }

            // Reader actively navigated to this uncached chapter: prioritize it over prefetch.
            lastPrefetchIndex = -1
            prefetchJob?.cancel()
            val fetched = fetchAndCacheChapter(chapterIndex)
            if (fetched != null) {
                val title = chapter?.title ?: webNovel.appContext.getString(
                    R.string.webnovel_chapter_fallback,
                    chapterIndex + 1,
                )
                val bytes = renderCachedBytes(title, fetched)
                schedulePrefetch(chapterIndex)
                return Try.success(slice(bytes, range))
            }

            val title = chapter?.title ?: webNovel.appContext.getString(
                R.string.webnovel_chapter_fallback,
                chapterIndex + 1,
            )
            val errHtml = WebNovelEpubBuilder.renderErrorXhtml(
                title = title,
                language = webNovel.languageTagForBook(bookKey),
                errorHeading = webNovel.chapterLoadErrorHeading,
                errorHint = webNovel.chapterLoadErrorHint,
            ).toByteArray(Charsets.UTF_8)
            return Try.success(slice(errHtml, range))
        }

        override fun close() = base.close()

        private fun renderCachedBytes(title: String, contentText: String): ByteArray {
            val lang = webNovel.languageTagForBook(bookKey)
            val bytes = WebNovelEpubBuilder.renderChapterXhtml(
                title = title,
                bodyText = contentText,
                language = lang,
                placeholderText = webNovel.placeholderChapterText,
            ).toByteArray(Charsets.UTF_8)
            putCachedBytes(chapterIndex, bytes)
            return bytes
        }

        private fun slice(bytes: ByteArray, range: LongRange?): ByteArray {
            if (range == null) return bytes
            val start = range.first.coerceIn(0L, bytes.size.toLong()).toInt()
            val endExclusive = (range.last + 1L).coerceIn(start.toLong(), bytes.size.toLong()).toInt()
            return bytes.copyOfRange(start, endExclusive)
        }
    }

    private companion object {
        const val ESTIMATED_CHAPTER_BYTES = 6144L
        const val MAX_RENDERED_CACHE = 20
    }
}
