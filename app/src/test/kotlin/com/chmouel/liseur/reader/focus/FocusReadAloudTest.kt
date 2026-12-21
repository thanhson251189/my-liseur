package com.chmouel.liseur.reader.focus

import android.app.Application
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.ReaderFocusReadingActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class FocusReadAloudTest {
    private val place = Locator(href = Url("https://example.org/chapter.xhtml")!!, mediaType = MediaType.XHTML)

    @Test
    fun `a voice with nothing to show yet falls back to the page instead of a blank follow`() {
        var followed: String? = null
        var started: Locator? = null
        val actions = ReaderFocusReadingActions(
            start = { started = it },
            startFollowing = { text, _, _, _ -> followed = text },
        )
        val preparing = ReadAloudUi(bookId = "b", playing = false, utterance = null, preparing = true)

        actions.startFromPlace(place, voice = preparing, bilingual = false, pageTranslation = null)

        assertNull(followed)
        assertSame(place, started)
    }

    @Test
    fun `a voice reading its sentence is followed`() {
        var followed: String? = null
        var started: Locator? = null
        val actions = ReaderFocusReadingActions(
            start = { started = it },
            startFollowing = { text, _, _, _ -> followed = text },
        )
        val speaking = ReadAloudUi(
            bookId = "b",
            playing = true,
            utterance = place,
            utteranceText = "Xin chào.",
            preparing = false,
        )

        actions.startFromPlace(place, voice = speaking, bilingual = false, pageTranslation = null)

        assertEquals("Xin chào.", followed)
        assertNull(started)
    }
}
