package com.chmouel.liseur.reader

import com.chmouel.liseur.readaloud.ReadAloudUi
import org.readium.r2.shared.publication.Locator

/** How long after page translation rewrites the page its reflow is still a translation side effect, not a reader move. */
internal const val TRANSLATION_REWRITE_SETTLE_MS = 1_500L

/**
 * Read-aloud state captured when the reader leaves the foreground, so
 * waking up can tell whether the voice played on or moved while the
 * screen was off even if it was paused before the user returned.
 */
internal data class BackgroundListening(
    val wasPlaying: Boolean,
    val utterance: Locator?,
)

/**
 * Whether waking the reader should move the page back to [voice]'s
 * current sentence. Always returns when playing; when paused, returns
 * only if the voice was playing when backgrounded or moved to another
 * sentence while away, so a reader who deliberately scrolled away while
 * paused keeps their page.
 */
internal fun shouldReturnToVoiceOnWake(
    bookId: String?,
    voice: ReadAloudUi?,
    beforeBackground: BackgroundListening?,
): Boolean {
    if (bookId == null || voice == null || voice.bookId != bookId || voice.utterance == null) {
        return false
    }
    if (voice.player?.presentation?.listenOnly == true) return false
    if (voice.playing) return true
    if (beforeBackground == null) return false
    return beforeBackground.wasPlaying || voice.utterance != beforeBackground.utterance
}

/**
 * Whether a navigator position emission while the voice plays means the
 * reader moved the page away from the voice. On a translated page, applying
 * translation swaps reflows the document and makes the navigator publish a
 * position nobody asked for; that must not detach the page from the voice.
 */
internal fun shouldDetachFollow(
    listeningPlaying: Boolean,
    event: NavigatorPositionEvent,
    requested: NavigatorPositionEvent?,
    pageTranslated: Boolean,
    msSinceTranslationRewrite: Long?,
    readerMovedSinceRewrite: Boolean,
): Boolean = when {
    !listeningPlaying -> false
    event != NavigatorPositionEvent.READER_MOVEMENT && !event.localJump -> false
    requested != null || !pageTranslated -> true
    else -> {
        val recentRewrite = msSinceTranslationRewrite != null &&
            msSinceTranslationRewrite in 0..TRANSLATION_REWRITE_SETTLE_MS
        !(recentRewrite && !readerMovedSinceRewrite)
    }
}

/**
 * Whether the reader is away from the voice of a session in this book: the
 * page follows while it plays, so only a move the reader made stands, while
 * a paused session follows nothing and is told by whether the sentence is
 * on the page in front ([pausedShowing], null until the page has answered).
 */
internal fun readAloudAway(
    voice: Boolean,
    playing: Boolean,
    followDetached: Boolean,
    pausedShowing: Boolean?,
): Boolean = when {
    !voice -> false
    playing -> followDetached
    else -> pausedShowing == false
}
