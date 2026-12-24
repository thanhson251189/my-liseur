package com.chmouel.liseur.reader.focus

import android.app.Application
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.reader.ReaderFocusReadingActions
import com.chmouel.liseur.translate.BookFacts
import com.chmouel.liseur.translate.MemoryPageTranslationCache
import com.chmouel.liseur.translate.PageSentences
import com.chmouel.liseur.translate.PageTranslation
import com.chmouel.liseur.translate.SentenceTranslator
import com.chmouel.liseur.translate.Translated
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

    @Test
    fun `a translated page starts from its translator when one is wired`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var translatedStart: Locator? = null
            var started: Locator? = null
            val actions = ReaderFocusReadingActions(
                start = { started = it },
                startTranslated = { locator, _ -> translatedStart = locator },
            )

            actions.startFromPlace(place, voice = null, bilingual = false, pageTranslation = translatedPage(scope))

            assertSame(place, translatedStart)
            assertNull(started)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a translated page without a translated starter falls back to the book's own words`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var started: Locator? = null
            val actions = ReaderFocusReadingActions(start = { started = it })

            actions.startFromPlace(place, voice = null, bilingual = false, pageTranslation = translatedPage(scope))

            assertSame(place, started)
        } finally {
            scope.cancel()
        }
    }

    private fun translatedPage(scope: CoroutineScope): PageTranslation<Locator> = PageTranslation(
        scope = scope,
        translator = object : SentenceTranslator {
            override val source: String? = "zh"
            override val target: String = "vi"
            override val destination: String? = null
            override suspend fun answering(): String = "fake"
            override suspend fun translate(sentence: String, context: String?, identity: String, book: BookFacts?): Translated =
                Translated(sentence, answering())
            override fun close() = Unit
        },
        cache = MemoryPageTranslationCache(),
        sentencesFrom = { PageSentences { null } },
    )
}
