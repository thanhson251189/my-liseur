package com.chmouel.liseur.reader

import com.chmouel.liseur.readaloud.ListeningPlayerState
import com.chmouel.liseur.readaloud.ListeningPresentation
import com.chmouel.liseur.readaloud.ReadAloudUi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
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

    private fun locatorAt(text: String) = Locator(
        href = Url("chapter.xhtml")!!,
        mediaType = MediaType.XHTML,
        text = Locator.Text(highlight = text),
    )

    @Test
    fun `waking while playing always returns to the voice`() {
        val voice = ReadAloudUi(bookId = "book", playing = true, utterance = locatorAt("now"))
        assertTrue(shouldReturnToVoiceOnWake("book", voice, beforeBackground = null))
        assertTrue(
            shouldReturnToVoiceOnWake(
                "book",
                voice,
                beforeBackground = BackgroundListening(wasPlaying = false, utterance = locatorAt("before")),
            ),
        )
    }

    @Test
    fun `waking after headphone pause while screen was off returns to the paused sentence`() {
        val movedVoice = ReadAloudUi(bookId = "book", playing = false, utterance = locatorAt("later"))
        assertTrue(
            shouldReturnToVoiceOnWake(
                "book",
                movedVoice,
                beforeBackground = BackgroundListening(wasPlaying = true, utterance = locatorAt("before")),
            ),
        )
        val sameSentenceVoice = ReadAloudUi(bookId = "book", playing = false, utterance = locatorAt("before"))
        assertTrue(
            shouldReturnToVoiceOnWake(
                "book",
                sameSentenceVoice,
                beforeBackground = BackgroundListening(wasPlaying = true, utterance = locatorAt("before")),
            ),
        )
    }

    @Test
    fun `waking paused with no background playback or movement preserves the reader's page`() {
        val sentence = locatorAt("same")
        val paused = ReadAloudUi(bookId = "book", playing = false, utterance = sentence)
        assertFalse(
            shouldReturnToVoiceOnWake(
                "book",
                paused,
                beforeBackground = BackgroundListening(wasPlaying = false, utterance = sentence),
            ),
        )
        assertFalse(shouldReturnToVoiceOnWake("book", paused, beforeBackground = null))
    }

    @Test
    fun `waking paused after the sentence moved in background returns to the new sentence`() {
        val pausedMoved = ReadAloudUi(bookId = "book", playing = false, utterance = locatorAt("next"))
        assertTrue(
            shouldReturnToVoiceOnWake(
                "book",
                pausedMoved,
                beforeBackground = BackgroundListening(wasPlaying = false, utterance = locatorAt("old")),
            ),
        )
    }

    @Test
    fun `waking ignores missing, foreign, empty, or listen-only sessions`() {
        val sentence = locatorAt("now")
        val bg = BackgroundListening(wasPlaying = true, utterance = locatorAt("before"))
        assertFalse(shouldReturnToVoiceOnWake(null, ReadAloudUi("book", true, sentence), bg))
        assertFalse(shouldReturnToVoiceOnWake("book", null, bg))
        assertFalse(shouldReturnToVoiceOnWake("book", ReadAloudUi("other", true, sentence), bg))
        assertFalse(shouldReturnToVoiceOnWake("book", ReadAloudUi("book", true, null), bg))
        assertFalse(
            shouldReturnToVoiceOnWake(
                "book",
                ReadAloudUi(
                    bookId = "book",
                    playing = true,
                    utterance = sentence,
                    player = ListeningPlayerState(ListeningPresentation(listenOnly = true)),
                ),
                bg,
            ),
        )
    }
}
