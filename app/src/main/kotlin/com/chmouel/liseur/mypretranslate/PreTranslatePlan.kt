package com.chmouel.liseur.mypretranslate

import com.chmouel.liseur.mymoxhimt.PageTranslationSettingsSnapshot
import com.chmouel.liseur.translate.TranslationError
import java.io.File

/**
 * How background pre-translation schedules chapters around the reader's
 * current position.
 */
internal enum class PreTranslateMode {
    OFF,
    AHEAD_CHAPTERS,
    WHOLE_BOOK,
}

internal data class ChapterTranslateStats(
    val translated: Int = 0,
    val cached: Int = 0,
    val failed: Int = 0,
    /** The chapter was cut short by a model/settings change and was not finished. */
    val aborted: Boolean = false,
)

internal enum class PreTranslateErrorKind {
    Network,
    NotDownloaded,
    NotSetUp,
    RateLimited,
    OnDeviceOnly,
    Other,
}

internal sealed interface PreTranslatePauseReason {
    data object UserPaused : PreTranslatePauseReason
    data class Error(val kind: PreTranslateErrorKind) : PreTranslatePauseReason
}

internal sealed interface PreTranslateState {
    data object Idle : PreTranslateState

    data class Running(
        val bookUrl: String,
        val bookTitle: String?,
        val mode: PreTranslateMode,
        val currentChapterNumber: Int,
        val completedChapters: Int,
        val totalChapters: Int,
        val translatedSentences: Int,
        val cachedSentences: Int,
        val failedSentences: Int,
        val skippedChapters: Int,
    ) : PreTranslateState

    data class Paused(
        val bookUrl: String,
        val bookTitle: String?,
        val mode: PreTranslateMode,
        val resumeChapterIndex: Int,
        val resumePosition: Int = 0,
        val anchorChapterIndex: Int = 0,
        val source: String?,
        val target: String,
        val completedChapters: Int,
        val totalChapters: Int,
        val translatedSentences: Int,
        val cachedSentences: Int,
        val failedSentences: Int,
        val skippedChapters: Int,
        val reason: PreTranslatePauseReason,
    ) : PreTranslateState

    data class Completed(
        val bookUrl: String,
        val bookTitle: String?,
        val mode: PreTranslateMode,
        val completedChapters: Int,
        val totalChapters: Int,
        val translatedSentences: Int,
        val cachedSentences: Int,
        val failedSentences: Int,
        val skippedChapters: Int,
    ) : PreTranslateState
}

/**
 * Computes chapter indices to pre-translate in execution order.
 *
 * - [PreTranslateMode.OFF]: empty.
 * - [PreTranslateMode.AHEAD_CHAPTERS]: `[currentIndex .. min(currentIndex + aheadChapters, totalChapters - 1)]`.
 * - [PreTranslateMode.WHOLE_BOOK]: `[currentIndex .. totalChapters - 1]` then `[0 .. currentIndex - 1]` so upcoming chapters finish first.
 */
internal fun orderedChapterIndices(
    currentIndex: Int,
    totalChapters: Int,
    mode: PreTranslateMode,
    aheadChapters: Int,
): List<Int> {
    if (totalChapters <= 0 || currentIndex !in 0 until totalChapters) return emptyList()
    return when (mode) {
        PreTranslateMode.OFF -> emptyList()
        PreTranslateMode.AHEAD_CHAPTERS -> {
            val end = (currentIndex + aheadChapters.coerceAtLeast(0)).coerceAtMost(totalChapters - 1)
            (currentIndex..end).toList()
        }
        PreTranslateMode.WHOLE_BOOK -> {
            val forward = (currentIndex until totalChapters).toList()
            val preceding = (0 until currentIndex).toList()
            forward + preceding
        }
    }
}

/** On-device translators carry a null destination; cloud/server translators name a host or brand. */
internal fun isOnDeviceProvider(destination: String?): Boolean = destination == null

/**
 * True when automatic pre-translation should start for the active reader run.
 * When [onDeviceOnly] is true, paid/cloud services are left untouched.
 */
internal fun shouldAutoPreTranslate(
    mode: PreTranslateMode,
    onDeviceOnly: Boolean,
    destination: String?,
): Boolean = mode != PreTranslateMode.OFF && (!onDeviceOnly || isOnDeviceProvider(destination))

/**
 * Verifies whether [filePath] points to an existing EPUB inside [webNovelDir],
 * allowing `SavedTranslations` to persist cached sentences for unshelved web novels.
 */
internal fun isWebNovelEpubPath(filePath: String?, webNovelDir: File): Boolean {
    if (filePath.isNullOrBlank()) return false
    val file = File(filePath)
    if (!file.isFile) return false
    return runCatching {
        val dirCanonical = webNovelDir.canonicalPath
        val fileCanonical = file.canonicalPath
        fileCanonical.startsWith(dirCanonical + File.separator)
    }.getOrDefault(false)
}

/**
 * Extracts only the settings that change raw translation output, intentionally
 * ignoring display-only toggles (`bilingual`, `italicDialogue`, `textFixRevision`)
 * so restyling the visible page never restarts a background pre-translate job.
 */
internal fun preTranslateIdentityKey(snapshot: PageTranslationSettingsSnapshot?): List<Any?>? {
    snapshot ?: return null
    return listOf(
        snapshot.modelChoice,
        snapshot.contextWindow,
        snapshot.termsRevision,
        snapshot.cacheClearRevision,
        snapshot.qtRevision,
        snapshot.enMtModelRevision,
        snapshot.mlKitModelRevision,
        snapshot.provider,
        snapshot.server,
        snapshot.translationStates,
        snapshot.geminiModel,
        snapshot.target,
        snapshot.context,
        snapshot.bookContext,
    )
}

/**
 * Classifies [error] for background pre-translation. Returns `null` when the
 * failure is isolated to a single sentence (so pre-translation skips it and
 * continues), or a [PreTranslateErrorKind] when the job should pause.
 */
internal fun classifyPreTranslateError(error: TranslationError): PreTranslateErrorKind? =
    when (error) {
        is TranslationError.Refused,
        is TranslationError.Empty,
        is TranslationError.Truncated,
        is TranslationError.Malformed,
        -> null
        is TranslationError.Network -> PreTranslateErrorKind.Network
        is TranslationError.RateLimited -> PreTranslateErrorKind.RateLimited
        is TranslationError.NotDownloaded -> PreTranslateErrorKind.NotDownloaded
        is TranslationError.NotSetUp,
        is TranslationError.InvalidKey,
        is TranslationError.NoEndpoint,
        is TranslationError.ModelNotFound,
        is TranslationError.LocalNetworkBlocked,
        is TranslationError.Unsupported,
        -> PreTranslateErrorKind.NotSetUp
        else -> PreTranslateErrorKind.Other
    }
