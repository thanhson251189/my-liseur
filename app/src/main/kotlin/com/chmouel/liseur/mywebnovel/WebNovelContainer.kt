package com.chmouel.liseur.mywebnovel

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
    private val renderedCache = ConcurrentHashMap<Int, ByteArray>()

    @Volatile
    private var networkAllowed = false

    @Volatile
    private var prefetchJob: Job? = null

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

    override fun close() {
        prefetchJob?.cancel()
        scope.cancel()
        delegate.close()
    }

    private fun schedulePrefetch(currentIndex: Int) {
        if (!networkAllowed) return
        val prefetchCount = webNovel.prefs.onlinePrefetchCount.value
        if (prefetchCount <= 0) return

        prefetchJob?.cancel()
        prefetchJob = scope.launch {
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
        }
    }

    private suspend fun fetchAndCacheChapter(chapterIndex: Int): String? {
        val existing = webNovel.dao.getChapter(bookKey, chapterIndex)
        if (existing?.contentText != null) return existing.contentText

        val created = CompletableDeferred<String?>()
        val winner = inFlight.putIfAbsent(chapterIndex, created)
        if (winner != null) return winner.await()

        return try {
            val content = webNovel.fetchAndCacheChapter(bookKey, chapterIndex)
            created.complete(content)
            content
        } catch (e: CancellationException) {
            created.cancel(e)
            throw e
        } catch (_: Exception) {
            created.complete(null)
            null
        } finally {
            inFlight.remove(chapterIndex, created)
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
            renderedCache[chapterIndex]?.let { return Try.success(it.size.toLong()) }
            val chapter = webNovel.dao.getChapter(bookKey, chapterIndex)
            if (chapter?.contentText != null) {
                val bytes = renderCachedBytes(chapter.title, chapter.contentText)
                return Try.success(bytes.size.toLong())
            }
            return Try.success(ESTIMATED_CHAPTER_BYTES)
        }

        override suspend fun read(range: LongRange?): Try<ByteArray, ReadError> {
            renderedCache[chapterIndex]?.let { cached ->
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
            prefetchJob?.cancel()
            val fetched = fetchAndCacheChapter(chapterIndex)
            if (fetched != null) {
                val title = chapter?.title ?: "Chapter ${chapterIndex + 1}"
                val bytes = renderCachedBytes(title, fetched)
                schedulePrefetch(chapterIndex)
                return Try.success(slice(bytes, range))
            }

            val title = chapter?.title ?: "Chapter ${chapterIndex + 1}"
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
            renderedCache[chapterIndex] = bytes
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
    }
}
