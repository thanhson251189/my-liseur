package com.chmouel.liseur.reader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudAwayTest {

    @Test
    fun `nothing is away from without a voice`() {
        assertFalse(readAloudAway(voice = false, playing = true, followDetached = true, pausedShowing = null))
        assertFalse(readAloudAway(voice = false, playing = false, followDetached = true, pausedShowing = false))
    }

    @Test
    fun `playing, only the reader's own move away counts`() {
        assertFalse(readAloudAway(voice = true, playing = true, followDetached = false, pausedShowing = null))
        assertTrue(readAloudAway(voice = true, playing = true, followDetached = true, pausedShowing = null))
    }

    @Test
    fun `paused, the page in front decides`() {
        assertFalse(readAloudAway(voice = true, playing = false, followDetached = false, pausedShowing = true))
        assertTrue(readAloudAway(voice = true, playing = false, followDetached = false, pausedShowing = false))
    }

    @Test
    fun `paused on the sentence's own page is not away, whichever move detached the follow`() {
        assertFalse(readAloudAway(voice = true, playing = false, followDetached = true, pausedShowing = true))
    }

    @Test
    fun `paused with the page still unasked is not away`() {
        assertFalse(readAloudAway(voice = true, playing = false, followDetached = false, pausedShowing = null))
        assertFalse(readAloudAway(voice = true, playing = false, followDetached = true, pausedShowing = null))
    }

    @Test
    fun `translation reflow does not detach the page while the voice plays`() {
        assertFalse(
            shouldDetachFollow(
                listeningPlaying = true,
                event = NavigatorPositionEvent.READER_MOVEMENT,
                requested = null,
                pageTranslated = true,
                msSinceTranslationRewrite = 120L,
                readerMovedSinceRewrite = false,
            ),
        )
        assertTrue(
            shouldDetachFollow(
                listeningPlaying = true,
                event = NavigatorPositionEvent.READER_MOVEMENT,
                requested = null,
                pageTranslated = true,
                msSinceTranslationRewrite = 120L,
                readerMovedSinceRewrite = true,
            ),
        )
        assertTrue(
            shouldDetachFollow(
                listeningPlaying = true,
                event = NavigatorPositionEvent.READER_MOVEMENT,
                requested = null,
                pageTranslated = true,
                msSinceTranslationRewrite = 4_000L,
                readerMovedSinceRewrite = false,
            ),
        )
        assertTrue(
            shouldDetachFollow(
                listeningPlaying = true,
                event = NavigatorPositionEvent.READER_MOVEMENT,
                requested = null,
                pageTranslated = false,
                msSinceTranslationRewrite = 120L,
                readerMovedSinceRewrite = false,
            ),
        )
    }

    @Test
    fun `a marked app move or a paused voice never detaches as a reader move`() {
        assertFalse(
            shouldDetachFollow(
                listeningPlaying = true,
                event = NavigatorPositionEvent.TTS_FOLLOW,
                requested = null,
                pageTranslated = true,
                msSinceTranslationRewrite = 120L,
                readerMovedSinceRewrite = false,
            ),
        )
        assertTrue(
            shouldDetachFollow(
                listeningPlaying = true,
                event = NavigatorPositionEvent.LOCAL_JUMP,
                requested = NavigatorPositionEvent.LOCAL_JUMP,
                pageTranslated = true,
                msSinceTranslationRewrite = 120L,
                readerMovedSinceRewrite = false,
            ),
        )
        assertFalse(
            shouldDetachFollow(
                listeningPlaying = false,
                event = NavigatorPositionEvent.READER_MOVEMENT,
                requested = null,
                pageTranslated = false,
                msSinceTranslationRewrite = null,
                readerMovedSinceRewrite = false,
            ),
        )
    }
}
