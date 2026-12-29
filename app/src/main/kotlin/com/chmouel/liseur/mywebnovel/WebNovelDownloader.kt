package com.chmouel.liseur.mywebnovel

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DownloadStatus {
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
}

data class BookDownloadProgress(
    val bookKey: String,
    val status: DownloadStatus,
    val startIndex: Int,
    val endIndex: Int,
    val currentIndex: Int,
    val completedCount: Int,
    val totalTarget: Int,
    val currentDelayMs: Long = 0L,
    val errorMessage: String? = null,
) {
    val fraction: Float
        get() = if (totalTarget <= 0) 0f else (completedCount.toFloat() / totalTarget).coerceIn(0f, 1f)
}

/**
 * App-scoped background downloader for caching web novel chapters and building offline EPUBs.
 * Survives screen navigation and configuration changes.
 */
class WebNovelDownloader internal constructor(
    private val scope: CoroutineScope,
    private val webNovel: WebNovel,
) {
    private val jobs = ConcurrentHashMap<String, Job>()
    private val _progress = MutableStateFlow<Map<String, BookDownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, BookDownloadProgress>> = _progress.asStateFlow()

    fun start(bookKey: String, range: IntRange) {
        if (range.isEmpty()) return
        jobs.remove(bookKey)?.cancel()
        val job = scope.launch {
            runDownload(bookKey, range)
        }
        jobs[bookKey] = job
    }

    fun pause(bookKey: String) {
        jobs.remove(bookKey)?.cancel()
        markPaused(bookKey)
    }

    /** Cancels [bookKey]'s download and waits for it to stop so callers cannot race DB cleanup. */
    suspend fun pauseAndWait(bookKey: String) {
        val job = jobs.remove(bookKey)
        markPaused(bookKey)
        job?.cancelAndJoin()
    }

    private fun markPaused(bookKey: String) {
        _progress.update { current ->
            val existing = current[bookKey] ?: return@update current
            if (existing.status == DownloadStatus.RUNNING) {
                current + (bookKey to existing.copy(status = DownloadStatus.PAUSED))
            } else {
                current
            }
        }
    }

    fun resume(bookKey: String) {
        val existing = _progress.value[bookKey] ?: return
        if (existing.status == DownloadStatus.RUNNING) return
        start(bookKey, existing.startIndex..existing.endIndex)
    }

    fun clearStatus(bookKey: String) {
        jobs.remove(bookKey)?.cancel()
        _progress.update { it - bookKey }
    }

    /** Cancels [bookKey]'s download, clears status, and waits for the job to terminate. */
    suspend fun clearStatusAndWait(bookKey: String) {
        val job = jobs.remove(bookKey)
        _progress.update { it - bookKey }
        job?.cancelAndJoin()
    }

    fun pauseAll() {
        val activeJobs = jobs.keys.toList()
        for (key in activeJobs) {
            jobs.remove(key)?.cancel()
        }
        markAllPaused()
    }

    /** Cancels every active download and waits until all of them stop before cache cleanup runs. */
    suspend fun pauseAllAndWait() {
        val activeJobs = jobs.keys.toList().mapNotNull { jobs.remove(it) }
        activeJobs.forEach { it.cancel() }
        markAllPaused()
        activeJobs.forEach { it.join() }
    }

    private fun markAllPaused() {
        _progress.update { current ->
            if (current.values.none { it.status == DownloadStatus.RUNNING }) return@update current
            current.mapValues { (_, prog) ->
                if (prog.status == DownloadStatus.RUNNING) prog.copy(status = DownloadStatus.PAUSED) else prog
            }
        }
    }

    private suspend fun runDownload(bookKey: String, range: IntRange) {
        val myJob = currentCoroutineContext()[Job]
        val book = webNovel.dao.getBook(bookKey) ?: run {
            if (myJob != null) jobs.remove(bookKey, myJob)
            return
        }
        val chapters = webNovel.dao.getChapters(bookKey)
        val targets = chapters.filter { it.chapterIndex in range }
        if (targets.isEmpty()) {
            if (myJob != null) jobs.remove(bookKey, myJob)
            return
        }

        val totalTarget = targets.size
        var completed = targets.count { it.contentText != null }

        _progress.update {
            it + (
                bookKey to BookDownloadProgress(
                    bookKey = bookKey,
                    status = DownloadStatus.RUNNING,
                    startIndex = range.first,
                    endIndex = range.last,
                    currentIndex = targets.firstOrNull { ch -> ch.contentText == null }?.chapterIndex ?: range.last,
                    completedCount = completed,
                    totalTarget = totalTarget,
                )
            )
        }

        val throttle = SmartThrottlePolicy(
            baseDelayMs = webNovel.prefs.offlineDelaySeconds.value * 1000L,
            smartEnabled = webNovel.prefs.offlineSmartThrottle.value,
        )

        var fetchedSinceBuild = 0
        var pausedForSafety = false
        var safetyError: String? = null

        try {
            var fetchedAnyBefore = false
            for (ch in targets) {
                if (ch.contentText != null) continue

                if (fetchedAnyBefore) {
                    val waitMs = throttle.nextNormalDelayMs()
                    if (waitMs > 0L) {
                        _progress.update { map ->
                            val cur = map[bookKey] ?: return@update map
                            map + (bookKey to cur.copy(currentDelayMs = waitMs))
                        }
                        delay(waitMs)
                    }
                }

                _progress.update { map ->
                    val cur = map[bookKey] ?: return@update map
                    map + (bookKey to cur.copy(currentIndex = ch.chapterIndex))
                }

                var chapterSaved = false
                var lastErr: Throwable? = null
                for (attempt in 1..SmartThrottlePolicy.MAX_ATTEMPTS) {
                    try {
                        val content = webNovel.fetchAndCacheChapter(bookKey, ch.chapterIndex)
                        if (!content.isNullOrBlank()) {
                            chapterSaved = true
                            break
                        }
                        throw WebNovelHttpException(message = "Empty chapter")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastErr = e
                        if (e is WebNovelHttpException && e.statusCode in PERMANENT_HTTP_CODES) {
                            break
                        }
                        val retryAfter = (e as? WebNovelHttpException)?.retryAfterSeconds
                        val decision = throttle.onRetryableAttemptFailure(attempt, retryAfter)
                        if (decision is BackoffDecision.RetryAfterDelay) {
                            _progress.update { map ->
                                val cur = map[bookKey] ?: return@update map
                                map + (bookKey to cur.copy(currentDelayMs = decision.delayMs))
                            }
                            delay(decision.delayMs)
                        }
                    }
                }

                fetchedAnyBefore = true
                if (chapterSaved) {
                    throttle.onChapterSucceeded()
                    completed++
                    fetchedSinceBuild++
                    _progress.update { map ->
                        val cur = map[bookKey] ?: return@update map
                        map + (bookKey to cur.copy(completedCount = completed))
                    }
                    if (fetchedSinceBuild >= REBUILD_INTERVAL_CHAPTERS) {
                        webNovel.rebuildEpubAndMaybeShelve(bookKey, addToShelf = false)
                        fetchedSinceBuild = 0
                    }
                } else {
                    val err = lastErr
                    val rateLimitedOrBlocked =
                        err !is WebNovelHttpException || err.isRateLimitedOrBlocked
                    if (rateLimitedOrBlocked) {
                        val afterFail = throttle.onChapterFailed()
                        if (afterFail is BackoffDecision.PauseRecommended) {
                            pausedForSafety = true
                            safetyError = err?.message ?: "Rate limited"
                            break
                        }
                    } else if (safetyError == null) {
                        safetyError = err.message
                    }
                }
            }

            // Always rebuild EPUB on finish/pause if new chapters landed.
            val shouldShelve = !pausedForSafety && completed >= totalTarget
            webNovel.rebuildEpubAndMaybeShelve(bookKey, addToShelf = shouldShelve || book.shelved)

            _progress.update { map ->
                val cur = map[bookKey] ?: return@update map
                val finalStatus = when {
                    pausedForSafety -> DownloadStatus.PAUSED
                    completed < totalTarget -> DownloadStatus.FAILED
                    else -> DownloadStatus.COMPLETED
                }
                map + (
                    bookKey to cur.copy(
                        status = finalStatus,
                        completedCount = completed,
                        errorMessage = safetyError,
                    )
                )
            }
        } catch (e: CancellationException) {
            if (fetchedSinceBuild > 0) {
                withContext(NonCancellable) {
                    runCatching { webNovel.rebuildEpubAndMaybeShelve(bookKey, addToShelf = book.shelved) }
                }
            }
            throw e
        } catch (e: Exception) {
            _progress.update { map ->
                val cur = map[bookKey] ?: return@update map
                map + (bookKey to cur.copy(status = DownloadStatus.FAILED, errorMessage = e.message))
            }
        } finally {
            if (myJob != null) {
                jobs.remove(bookKey, myJob)
            } else {
                jobs.remove(bookKey)
            }
        }
    }

    private companion object {
        const val REBUILD_INTERVAL_CHAPTERS = 50
        val PERMANENT_HTTP_CODES = setOf(404, 410)
    }
}
