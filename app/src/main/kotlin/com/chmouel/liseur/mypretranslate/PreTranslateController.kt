package com.chmouel.liseur.mypretranslate

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import com.chmouel.liseur.container
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.mywebnovel.WebNovel
import com.chmouel.liseur.reader.PublicationContext
import com.chmouel.liseur.reader.ResourceAddress
import com.chmouel.liseur.translate.SentenceRequests
import com.chmouel.liseur.translate.TranslationError
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.toAbsoluteUrl

/**
 * Coordinates sliding N-chapter lookahead and whole-book background pre-translation.
 * Runs off the main thread in [Dispatchers.IO] and writes raw sentence translations
 * into `SavedTranslations` so reading pages and read-aloud share every cached hit.
 */
internal class PreTranslateController internal constructor(context: Context) {
    private val appContext = context.applicationContext
    val prefs = PreTranslatePreferences(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<PreTranslateState>(PreTranslateState.Idle)
    val state: StateFlow<PreTranslateState> get() = _state.asStateFlow()

    private val _visiblePageBusy = MutableStateFlow(false)
    val visiblePageBusy: StateFlow<Boolean> get() = _visiblePageBusy.asStateFlow()

    private var activeJob: Job? = null
    private var activeSpec: JobSpec? = null

    private data class JobSpec(
        val bookUrl: String,
        val mode: PreTranslateMode,
        val chapterAnchor: Int,
        val aheadChapters: Int,
        val source: String?,
        val target: String,
        val identityKey: List<Any?>?,
    )

    private class RunCounters(
        var bookTitle: String?,
        var totalChapters: Int,
        var completedChapters: Int = 0,
        var translated: Int = 0,
        var cached: Int = 0,
        var failed: Int = 0,
        var skippedChapters: Int = 0,
        var currentChapterIndex: Int = 0,
    )

    fun setVisiblePageBusy(busy: Boolean) {
        _visiblePageBusy.value = busy
    }

    /**
     * Aligns background pre-translation with the active reader session:
     * - [PreTranslateMode.AHEAD_CHAPTERS]: translates `currentChapterIndex .. +N` using the open [publication].
     * - [PreTranslateMode.WHOLE_BOOK]: launches a self-contained Foreground Service job for the entire book.
     */
    fun syncReaderWindow(
        bookUrl: String,
        bookTitle: String?,
        publication: Publication,
        currentChapterIndex: Int,
        source: String?,
        target: String,
        mode: PreTranslateMode,
        aheadChapters: Int,
        identityKey: List<Any?>?,
    ) {
        if (mode == PreTranslateMode.OFF || currentChapterIndex < 0) return
        val anchor = if (mode == PreTranslateMode.WHOLE_BOOK) 0 else currentChapterIndex
        val spec = JobSpec(
            bookUrl = bookUrl,
            mode = mode,
            chapterAnchor = anchor,
            aheadChapters = if (mode == PreTranslateMode.AHEAD_CHAPTERS) aheadChapters else 0,
            source = source,
            target = target,
            identityKey = identityKey,
        )
        if (spec == activeSpec) {
            val current = _state.value
            if (activeJob?.isActive == true || current is PreTranslateState.Paused || current is PreTranslateState.Completed) {
                return
            }
        }
        startJob(
            spec = spec,
            bookTitle = bookTitle,
            startChapterIndex = currentChapterIndex,
            readerPublication = if (mode == PreTranslateMode.AHEAD_CHAPTERS) publication else null,
        )
    }

    fun startWholeBook(
        bookUrl: String,
        bookTitle: String?,
        startChapterIndex: Int,
        source: String?,
        target: String,
        identityKey: List<Any?>? = null,
    ) {
        val spec = JobSpec(
            bookUrl = bookUrl,
            mode = PreTranslateMode.WHOLE_BOOK,
            chapterAnchor = 0,
            aheadChapters = 0,
            source = source,
            target = target,
            identityKey = identityKey,
        )
        startJob(
            spec = spec,
            bookTitle = bookTitle,
            startChapterIndex = startChapterIndex.coerceAtLeast(0),
            readerPublication = null,
        )
    }

    /** Stops only the reader-scoped ahead job for [bookUrl]; whole-book FGS jobs keep running. */
    fun stopAheadForBook(bookUrl: String?) {
        if (bookUrl == null) return
        val spec = activeSpec ?: return
        if (spec.bookUrl == bookUrl && spec.mode == PreTranslateMode.AHEAD_CHAPTERS) {
            activeJob?.cancel()
            activeJob = null
            activeSpec = null
            val current = _state.value
            val matching = (current as? PreTranslateState.Running)?.bookUrl == bookUrl ||
                (current as? PreTranslateState.Paused)?.bookUrl == bookUrl ||
                (current as? PreTranslateState.Completed)?.bookUrl == bookUrl
            if (matching) _state.value = PreTranslateState.Idle
        }
    }

    fun pause() {
        val current = _state.value as? PreTranslateState.Running ?: return
        val spec = activeSpec ?: return
        activeJob?.cancel()
        activeJob = null
        val resumeIndex = (current.currentChapterNumber - 1).coerceAtLeast(0)
        _state.value = PreTranslateState.Paused(
            bookUrl = current.bookUrl,
            bookTitle = current.bookTitle,
            mode = current.mode,
            resumeChapterIndex = resumeIndex,
            source = spec.source,
            target = spec.target,
            completedChapters = current.completedChapters,
            totalChapters = current.totalChapters,
            translatedSentences = current.translatedSentences,
            cachedSentences = current.cachedSentences,
            failedSentences = current.failedSentences,
            skippedChapters = current.skippedChapters,
            reason = PreTranslatePauseReason.UserPaused,
        )
    }

    fun resume() {
        val paused = _state.value as? PreTranslateState.Paused ?: return
        val spec = activeSpec ?: JobSpec(
            bookUrl = paused.bookUrl,
            mode = paused.mode,
            chapterAnchor = if (paused.mode == PreTranslateMode.WHOLE_BOOK) 0 else paused.resumeChapterIndex,
            aheadChapters = prefs.aheadChapters.value,
            source = paused.source,
            target = paused.target,
            identityKey = null,
        )
        startJob(
            spec = spec,
            bookTitle = paused.bookTitle,
            startChapterIndex = paused.resumeChapterIndex,
            readerPublication = null,
        )
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
        activeSpec = null
        _state.value = PreTranslateState.Idle
    }

    private fun startJob(
        spec: JobSpec,
        bookTitle: String?,
        startChapterIndex: Int,
        readerPublication: Publication?,
    ) {
        activeJob?.cancel()
        activeSpec = spec
        val counters = RunCounters(bookTitle = bookTitle, totalChapters = 0, currentChapterIndex = startChapterIndex)
        val initialChapters = readerPublication?.readingOrder?.size ?: 0
        if (initialChapters > 0) counters.totalChapters = initialChapters
        _state.value = counters.toRunning(spec)
        if (spec.mode == PreTranslateMode.WHOLE_BOOK) {
            PreTranslateService.start(appContext)
        }

        val launched = scope.launch {
            try {
                if (readerPublication != null) {
                    runWithPublication(spec, readerPublication, startChapterIndex, counters)
                } else {
                    openPublicationForPreTranslate(spec.bookUrl) { publication ->
                        runWithPublication(spec, publication, startChapterIndex, counters)
                    }
                }
                currentCoroutineContext().ensureActive()
                _state.value = counters.toCompleted(spec)
            } catch (e: CancellationException) {
                throw e
            } catch (e: TranslationError) {
                val reason = PreTranslatePauseReason.Error(
                    classifyPreTranslateError(e) ?: PreTranslateErrorKind.Other,
                )
                _state.value = counters.toPaused(spec, reason)
            } catch (e: Exception) {
                Log.w(TAG, "Pre-translation paused: ${e.javaClass.simpleName}")
                _state.value = counters.toPaused(spec, PreTranslatePauseReason.Error(PreTranslateErrorKind.Other))
            }
        }
        activeJob = launched
    }

    private suspend fun runWithPublication(
        spec: JobSpec,
        publication: Publication,
        startChapterIndex: Int,
        counters: RunCounters,
    ) {
        val total = publication.readingOrder.size
        val indices = orderedChapterIndices(
            currentIndex = startChapterIndex.coerceIn(0, (total - 1).coerceAtLeast(0)),
            totalChapters = total,
            mode = spec.mode,
            aheadChapters = spec.aheadChapters,
        )
        counters.bookTitle = counters.bookTitle ?: publication.metadata.title
        counters.totalChapters = indices.size
        if (indices.isEmpty()) return

        val appContainer = appContext.container
        val translator = appContainer.translate.openPage(spec.source, spec.target, spec.bookUrl)
            ?: throw TranslationError.NotSetUp()
        try {
            val cache = appContainer.pageTranslations(spec.bookUrl)
            val requests = SentenceRequests(
                translator = translator,
                preceding = PublicationContext.preceding(publication, spec.source),
                book = PublicationContext.bookFacts(publication),
            )
            val webKey = resolveWebNovelBookKey(spec.bookUrl)
            val webNovel = if (webKey != null) WebNovel.get(appContext) else null

            for ((position, chapterIndex) in indices.withIndex()) {
                currentCoroutineContext().ensureActive()
                counters.currentChapterIndex = chapterIndex
                counters.completedChapters = position
                _state.value = counters.toRunning(spec)

                if (webKey != null && webNovel != null) {
                    val existing = webNovel.dao.getChapter(webKey, chapterIndex)
                    if (existing?.contentText == null) {
                        val fetched = if (spec.mode == PreTranslateMode.AHEAD_CHAPTERS) {
                            val delaySec = webNovel.prefs.onlineDelaySeconds.value
                            if (delaySec > 0) delay(delaySec * 1_000L)
                            runCatching { webNovel.fetchAndCacheChapter(webKey, chapterIndex) }.getOrNull()
                        } else {
                            null
                        }
                        if (fetched == null) {
                            counters.skippedChapters++
                            continue
                        }
                    }
                }

                val link = publication.readingOrder.getOrNull(chapterIndex) ?: continue
                val startLocator = publication.locatorFromLink(link) ?: continue
                val rawHref = link.url().toString()
                val targetHref = ResourceAddress.canonicalPath(rawHref) ?: rawHref
                val sentences = PublicationContext.sentences(publication, startLocator, spec.source)

                preTranslateChapter(
                    sentences = sentences,
                    targetHref = targetHref,
                    translator = translator,
                    requests = requests,
                    cache = cache,
                    visiblePageBusy = _visiblePageBusy,
                ) { didTranslate, didCache, didFail ->
                    if (didTranslate) counters.translated++
                    if (didCache) counters.cached++
                    if (didFail) counters.failed++
                    if ((counters.translated + counters.cached + counters.failed) % PROGRESS_EMIT_EVERY == 0) {
                        _state.value = counters.toRunning(spec)
                    }
                }
            }
            counters.completedChapters = indices.size
        } finally {
            translator.close()
        }
    }

    private suspend fun openPublicationForPreTranslate(
        bookUrl: String,
        block: suspend (Publication) -> Unit,
    ) {
        val appContainer = appContext.container
        val libraryUri = appContainer.database.bookDao().getByUrl(bookUrl)?.openableUri()
        val rawUri = (libraryUri ?: bookUrl).toUri()
        val url = rawUri.toAbsoluteUrl() ?: throw IllegalArgumentException("Unopenable book URI: $bookUrl")
        appContainer.translationPublicationOpener.withPublication(url, bookUrl = bookUrl, block = block)
    }

    private suspend fun resolveWebNovelBookKey(bookUrl: String): String? {
        val path = bookUrl.toUri().takeIf { it.scheme == "file" }?.path ?: return null
        val webDir = File(appContext.filesDir, WebNovel.EPUB_DIR)
        if (!isWebNovelEpubPath(path, webDir)) return null
        return WebNovel.get(appContext).dao.getBookByEpubPath(path)?.bookKey
    }

    private fun RunCounters.toRunning(spec: JobSpec) = PreTranslateState.Running(
        bookUrl = spec.bookUrl,
        bookTitle = bookTitle,
        mode = spec.mode,
        currentChapterNumber = currentChapterIndex + 1,
        completedChapters = completedChapters,
        totalChapters = totalChapters,
        translatedSentences = translated,
        cachedSentences = cached,
        failedSentences = failed,
        skippedChapters = skippedChapters,
    )

    private fun RunCounters.toPaused(spec: JobSpec, reason: PreTranslatePauseReason) = PreTranslateState.Paused(
        bookUrl = spec.bookUrl,
        bookTitle = bookTitle,
        mode = spec.mode,
        resumeChapterIndex = currentChapterIndex,
        source = spec.source,
        target = spec.target,
        completedChapters = completedChapters,
        totalChapters = totalChapters,
        translatedSentences = translated,
        cachedSentences = cached,
        failedSentences = failed,
        skippedChapters = skippedChapters,
        reason = reason,
    )

    private fun RunCounters.toCompleted(spec: JobSpec) = PreTranslateState.Completed(
        bookUrl = spec.bookUrl,
        bookTitle = bookTitle,
        mode = spec.mode,
        completedChapters = completedChapters,
        totalChapters = totalChapters,
        translatedSentences = translated,
        cachedSentences = cached,
        failedSentences = failed,
        skippedChapters = skippedChapters,
    )

    companion object {
        private const val TAG = "PreTranslate"
        private const val PROGRESS_EMIT_EVERY = 5
    }
}

/** Process-wide [PreTranslateController] singleton. */
internal object PreTranslate {
    @Volatile
    private var controller: PreTranslateController? = null

    fun get(context: Context): PreTranslateController {
        controller?.let { return it }
        synchronized(this) {
            controller?.let { return it }
            return PreTranslateController(context.applicationContext).also { controller = it }
        }
    }
}
