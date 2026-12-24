package com.chmouel.liseur.reader

/** How long after page translation rewrites the page its reflow is still a translation side effect, not a reader move. */
internal const val TRANSLATION_REWRITE_SETTLE_MS = 1_500L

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
    event != NavigatorPositionEvent.READER_MOVEMENT && event != NavigatorPositionEvent.LOCAL_JUMP -> false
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
