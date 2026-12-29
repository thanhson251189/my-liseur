package com.chmouel.liseur.mypretranslate

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import com.chmouel.liseur.container
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.mywebnovel.WebNovel
import com.chmouel.liseur.mywebnovel.WebNovelEpubBuilder
import com.chmouel.liseur.reader.PublicationContext
import com.chmouel.liseur.reader.ResourceAddress
import com.chmouel.liseur.translate.SentenceRequests
import com.chmouel.liseur.translate.TranslationError
import java.io.File
import java.lang.ref.WeakReference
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
    private val stateLock = Any()
    private val _state = MutableStateFlow<PreTranslateState>(PreTranslateState.Idle)
    val state: StateFlow<PreTranslateState> get() = _state.asStateFlow()

    private val _visiblePageBusy = MutableStateFlow(false)
    val visiblePageBusy: StateFlow<Boolean> get() = _visiblePageBusy.asStateFlow()

    private var activeJob: Job? = null
    private var activeSpec: JobSpec? = null
    private var activeCounters: RunCounters? = null
    private var activeDestination: String? = null
    private var suppressedBookUrl: String? = null
    private var openPublicationRef: WeakReference<Pair<String, Publication>>? = null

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
        var anchorChapterIndex: Int = 0,
        var resumePosition: Int = 0,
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
        val initialTotal = orderedChapterIndices(
            currentIndex = currentChapterIndex,
            totalChapters = publication.readingOrder.size,
            mode = mode,
            aheadChapters = aheadChapters,
        ).size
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
        synchronized(stateLock) {
            if (suppressedBookUrl != null && suppressedBookUrl != bookUrl) {
                suppressedBookUrl = null
            }
            if (suppressedBookUrl == bookUrl) return
            openPublicationRef = WeakReference(bookUrl to publication)

            val current = _state.value
            if (current is PreTranslateState.Paused &&
                current.bookUrl == bookUrl &&
                current.mode == mode &&
                current.source == source &&
                current.target == target &&
                activeSpec?.identityKey == identityKey
            ) {
                return
            }
            if (spec == activeSpec) {
                if (activeJob?.isActive == true || current is PreTranslateState.Paused || current is PreTranslateState.Completed) {
                    return
                }
            }
            startJobLocked(
                spec = spec,
                bookTitle = bookTitle,
                startChapterIndex = currentChapterIndex,
                initialTotal = initialTotal,
                readerPublication = if (mode == PreTranslateMode.AHEAD_CHAPTERS) publication else null,
            )
        }
    }

    /** Stops only the reader-scoped ahead job for [bookUrl]; whole-book FGS jobs keep running. */
    fun stopAheadForBook(bookUrl: String?) {
        if (bookUrl == null) return
        synchronized(stateLock) {
            val spec = activeSpec ?: return
            if (spec.bookUrl == bookUrl && spec.mode == PreTranslateMode.AHEAD_CHAPTERS) {
                clearActiveLocked(onlyIfBookUrl = bookUrl)
            }
        }
    }

    /** Stops pre-translation of any mode for [bookUrl], e.g. when turning translation off for a book. */
    fun stopForBook(bookUrl: String?) {
        if (bookUrl == null) return
        synchronized(stateLock) {
            val spec = activeSpec
            val current = _state.value
            val currentBook = (current as? PreTranslateState.Running)?.bookUrl
                ?: (current as? PreTranslateState.Paused)?.bookUrl
                ?: (current as? PreTranslateState.Completed)?.bookUrl
            if (spec?.bookUrl == bookUrl || currentBook == bookUrl) {
                clearActiveLocked(onlyIfBookUrl = bookUrl)
            }
        }
    }

    fun onModeChanged(mode: PreTranslateMode) {
        synchronized(stateLock) {
            suppressedBookUrl = null
            if (mode == PreTranslateMode.OFF || (activeSpec != null && activeSpec?.mode != mode)) {
                clearActiveLocked(onlyIfBookUrl = null)
            }
        }
    }

    fun onAheadChaptersChanged() {
        synchronized(stateLock) {
            suppressedBookUrl = null
        }
    }

    fun onOnDeviceOnlyChanged(onDeviceOnly: Boolean) {
        synchronized(stateLock) {
            suppressedBookUrl = null
            if (onDeviceOnly && activeDestination != null) {
                clearActiveLocked(onlyIfBookUrl = null)
            }
        }
    }

    fun pause(reason: PreTranslatePauseReason = PreTranslatePauseReason.UserPaused) {
        synchronized(stateLock) {
            val current = _state.value as? PreTranslateState.Running ?: return
            val spec = activeSpec ?: return
            val counters = activeCounters
            activeJob?.cancel()
            activeJob = null
            val resumeIndex = counters?.currentChapterIndex ?: (current.currentChapterNumber - 1).coerceAtLeast(0)
            _state.value = PreTranslateState.Paused(
                bookUrl = current.bookUrl,
                bookTitle = current.bookTitle,
                mode = current.mode,
                resumeChapterIndex = resumeIndex,
                resumePosition = counters?.resumePosition ?: current.completedChapters,
                anchorChapterIndex = counters?.anchorChapterIndex ?: 0,
                source = spec.source,
                target = spec.target,
                completedChapters = current.completedChapters,
                totalChapters = current.totalChapters,
                translatedSentences = current.translatedSentences,
                cachedSentences = current.cachedSentences,
                failedSentences = current.failedSentences,
                skippedChapters = current.skippedChapters,
                reason = reason,
            )
        }
    }

    fun resume() {
        synchronized(stateLock) {
            val paused = _state.value as? PreTranslateState.Paused ?: return
            suppressedBookUrl = null
            val spec = activeSpec ?: JobSpec(
                bookUrl = paused.bookUrl,
                mode = paused.mode,
                chapterAnchor = if (paused.mode == PreTranslateMode.WHOLE_BOOK) 0 else paused.anchorChapterIndex,
                aheadChapters = if (paused.mode == PreTranslateMode.AHEAD_CHAPTERS) prefs.aheadChapters.value else 0,
                source = paused.source,
                target = paused.target,
                identityKey = null,
            )
            val counters = RunCounters(
                bookTitle = paused.bookTitle,
                totalChapters = paused.totalChapters,
                anchorChapterIndex = paused.anchorChapterIndex,
                resumePosition = paused.resumePosition,
                completedChapters = paused.completedChapters,
                translated = paused.translatedSentences,
                cached = paused.cachedSentences,
                failed = paused.failedSentences,
                skippedChapters = paused.skippedChapters,
                currentChapterIndex = paused.resumeChapterIndex,
            )
            val openPub = if (paused.mode == PreTranslateMode.AHEAD_CHAPTERS) {
                openPublicationRef?.get()?.takeIf { it.first == paused.bookUrl }?.second
            } else {
                null
            }
            startJobLocked(
                spec = spec,
                bookTitle = paused.bookTitle,
                startChapterIndex = paused.anchorChapterIndex,
                initialTotal = paused.totalChapters,
                readerPublication = openPub,
                initialCounters = counters,
            )
        }
    }

    fun stop(suppressCurrentBook: Boolean = true) {
        synchronized(stateLock) {
            if (suppressCurrentBook) {
                suppressedBookUrl = activeSpec?.bookUrl
                    ?: (_state.value as? PreTranslateState.Running)?.bookUrl
                    ?: (_state.value as? PreTranslateState.Paused)?.bookUrl
            } else {
                suppressedBookUrl = null
            }
            clearActiveLocked(onlyIfBookUrl = null)
        }
    }

    private fun clearActiveLocked(onlyIfBookUrl: String?) {
        activeJob?.cancel()
        activeJob = null
        activeSpec = null
        activeCounters = null
        activeDestination = null
        val current = _state.value
        val matching = onlyIfBookUrl == null ||
            (current as? PreTranslateState.Running)?.bookUrl == onlyIfBookUrl ||
            (current as? PreTranslateState.Paused)?.bookUrl == onlyIfBookUrl ||
            (current as? PreTranslateState.Completed)?.bookUrl == onlyIfBookUrl
        if (matching) _state.value = PreTranslateState.Idle
    }

    private fun startJobLocked(
        spec: JobSpec,
        bookTitle: String?,
        startChapterIndex: Int,
        initialTotal: Int,
        readerPublication: Publication?,
        initialCounters: RunCounters? = null,
    ) {
        activeJob?.cancel()
        activeSpec = spec
        activeDestination = null
        val counters = initialCounters ?: RunCounters(
            bookTitle = bookTitle,
            totalChapters = initialTotal.coerceAtLeast(0),
            anchorChapterIndex = startChapterIndex.coerceAtLeast(0),
            currentChapterIndex = startChapterIndex.coerceAtLeast(0),
        )
        activeCounters = counters
        _state.value = counters.toRunning(spec)
        if (spec.mode == PreTranslateMode.WHOLE_BOOK) {
            PreTranslateService.start(appContext)
        }

        activeJob = scope.launch {
            val myJob = currentCoroutineContext()[Job]
            try {
                var restarts = 0
                while (true) {
                    val finished = if (readerPublication != null) {
                        runWithPublication(myJob, spec, readerPublication, counters)
                    } else {
                        var done = false
                        openPublicationForPreTranslate(spec.bookUrl) { publication ->
                            done = runWithPublication(myJob, spec, publication, counters)
                        }
                        done
                    }
                    currentCoroutineContext().ensureActive()
                    if (finished) {
                        updateStateIfOwner(myJob) { counters.toCompleted(spec) }
                        break
                    }
                    // A run that paused itself (OnDeviceOnly) keeps its Paused state for the user.
                    val stillRunning = synchronized(stateLock) {
                        activeJob === myJob && _state.value is PreTranslateState.Running
                    }
                    if (!stillRunning) break
                    // Model/settings changed mid-chapter: reopen the translator with the new
                    // config and carry on from the aborted chapter. A whole-book job has no
                    // reader sync to restart it, so leaving Running here would keep the FGS
                    // and its wake lock alive with nothing translating.
                    if (++restarts > MAX_ABORT_RESTARTS) {
                        updateStateIfOwner(myJob) {
                            counters.toPaused(spec, PreTranslatePauseReason.Error(PreTranslateErrorKind.Other))
                        }
                        break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TranslationError) {
                currentCoroutineContext().ensureActive()
                val reason = PreTranslatePauseReason.Error(
                    classifyPreTranslateError(e) ?: PreTranslateErrorKind.Other,
                )
                updateStateIfOwner(myJob) { counters.toPaused(spec, reason) }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Pre-translation paused: ${e.javaClass.simpleName}")
                updateStateIfOwner(myJob) {
                    counters.toPaused(spec, PreTranslatePauseReason.Error(PreTranslateErrorKind.Other))
                }
            }
        }
    }

    private inline fun updateStateIfOwner(ownerJob: Job?, build: () -> PreTranslateState) {
        synchronized(stateLock) {
            if (activeJob === ownerJob) {
                _state.value = build()
            }
        }
    }

    /** Returns true when the run reached its end; false when it paused itself (OnDeviceOnly). */
    private suspend fun runWithPublication(
        ownerJob: Job?,
        spec: JobSpec,
        publication: Publication,
        counters: RunCounters,
    ): Boolean {
        val total = publication.readingOrder.size
        val allIndices = orderedChapterIndices(
            currentIndex = counters.anchorChapterIndex.coerceIn(0, (total - 1).coerceAtLeast(0)),
            totalChapters = total,
            mode = spec.mode,
            aheadChapters = spec.aheadChapters,
        )
        counters.bookTitle = counters.bookTitle ?: publication.metadata.title
        counters.totalChapters = allIndices.size
        val startOffset = counters.resumePosition.coerceIn(0, allIndices.size)
        val remaining = allIndices.drop(startOffset)
        if (remaining.isEmpty()) return true

        val appContainer = appContext.container
        val translator = appContainer.translate.openPage(spec.source, spec.target, spec.bookUrl)
            ?: throw TranslationError.NotSetUp()
        try {
            val initialIdentity = translator.answering()
            synchronized(stateLock) {
                if (activeJob !== ownerJob) return true
                activeDestination = translator.destination
            }
            if (prefs.onDeviceOnly.value && !isOnDeviceProvider(translator.destination)) {
                updateStateIfOwner(ownerJob) {
                    counters.toPaused(
                        spec,
                        PreTranslatePauseReason.Error(PreTranslateErrorKind.OnDeviceOnly),
                    )
                }
                return false
            }
            val cache = appContainer.pageTranslations(spec.bookUrl)
            val requests = SentenceRequests(
                translator = translator,
                preceding = PublicationContext.preceding(publication, spec.source),
                book = PublicationContext.bookFacts(publication),
            )
            val webKey = resolveWebNovelBookKey(spec.bookUrl)
            val webNovel = if (webKey != null) WebNovel.get(appContext) else null

            for ((offset, chapterIndex) in remaining.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (prefs.onDeviceOnly.value && !isOnDeviceProvider(translator.destination)) {
                    updateStateIfOwner(ownerJob) {
                        counters.toPaused(
                            spec,
                            PreTranslatePauseReason.Error(PreTranslateErrorKind.OnDeviceOnly),
                        )
                    }
                    return false
                }
                val position = startOffset + offset
                counters.resumePosition = position
                counters.currentChapterIndex = chapterIndex
                updateStateIfOwner(ownerJob) { counters.toRunning(spec) }

                val link = publication.readingOrder.getOrNull(chapterIndex) ?: continue
                val rawHref = link.url().toString()

                if (webKey != null && webNovel != null) {
                    val webChapterIndex = WebNovelEpubBuilder.parseChapterIndex(rawHref) ?: chapterIndex
                    val existing = webNovel.dao.getChapter(webKey, webChapterIndex)
                    if (existing?.contentText == null) {
                        val fetched = if (spec.mode == PreTranslateMode.AHEAD_CHAPTERS) {
                            val delaySec = webNovel.prefs.onlineDelaySeconds.value
                            if (delaySec > 0) delay(delaySec * 1_000L)
                            try {
                                webNovel.fetchAndCacheChapter(webKey, webChapterIndex)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(TAG, "Fetching web chapter $webChapterIndex failed", e)
                                null
                            }
                        } else {
                            null
                        }
                        if (fetched == null) {
                            counters.skippedChapters++
                            counters.resumePosition = position + 1
                            continue
                        }
                    }
                }

                val startLocator = publication.locatorFromLink(link) ?: continue
                val targetHref = ResourceAddress.canonicalPath(rawHref) ?: rawHref
                val sentences = PublicationContext.sentences(publication, startLocator, spec.source)

                val stats = preTranslateChapter(
                    sentences = sentences,
                    targetHref = targetHref,
                    translator = translator,
                    requests = requests,
                    cache = cache,
                    visiblePageBusy = _visiblePageBusy,
                    expectedIdentity = initialIdentity,
                ) { didTranslate, didCache, didFail ->
                    if (didTranslate) counters.translated++
                    if (didCache) counters.cached++
                    if (didFail) counters.failed++
                    if ((counters.translated + counters.cached + counters.failed) % PROGRESS_EMIT_EVERY == 0) {
                        updateStateIfOwner(ownerJob) { counters.toRunning(spec) }
                    }
                }
                if (stats.aborted) {
                    // Model/settings changed mid-chapter: leave it uncounted and stay on it, so
                    // the restarted job finishes it instead of reporting it as completed.
                    counters.resumePosition = position
                    currentCoroutineContext().ensureActive()
                    return false
                }
                counters.completedChapters++
                counters.resumePosition = position + 1
            }
        } finally {
            translator.close()
        }
        return true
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
        resumePosition = resumePosition,
        anchorChapterIndex = anchorChapterIndex,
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
        private const val MAX_ABORT_RESTARTS = 3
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
