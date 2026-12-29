package com.chmouel.liseur.mypretranslate

import com.chmouel.liseur.translate.BookFacts
import com.chmouel.liseur.translate.MemoryPageTranslationCache
import com.chmouel.liseur.translate.PageReader
import com.chmouel.liseur.translate.PageSentence
import com.chmouel.liseur.translate.PageSentences
import com.chmouel.liseur.translate.PageTranslation
import com.chmouel.liseur.translate.PageTranslationState
import com.chmouel.liseur.translate.SentenceTranslator
import com.chmouel.liseur.translate.Translated
import com.chmouel.liseur.translate.TranslationError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTranslationBackfillTest {

    private class FakeTranslator : SentenceTranslator {
        override val source = "zh"
        override val target = "vi"
        override val destination: String? = null
        override suspend fun answering() = "moxhi"

        val asked = mutableListOf<Pair<String, String?>>()
        var failWith: ((String) -> TranslationError?)? = null
        var gateOn: ((String) -> CompletableDeferred<Unit>?)? = null

        override suspend fun translate(
            sentence: String,
            context: String?,
            identity: String,
            book: BookFacts?,
        ): Translated? {
            asked += sentence to context
            gateOn?.invoke(sentence)?.await()
            failWith?.invoke(sentence)?.let { throw it }
            return Translated(sentence.uppercase(), identity)
        }

        override fun close() = Unit
    }

    private fun chapterBook(count: Int = 20, href: String = "ch1.xhtml"): List<PageSentence> =
        (0 until count).map { i ->
            PageSentence("s$i", href, "#p$i", if (i > 0) "s${i - 1}" else null)
        }

    private fun sentencesOf(items: List<PageSentence>): (Int) -> PageSentences = { start ->
        var at = start
        PageSentences { items.getOrNull(at++) }
    }

    @Test
    fun `prioritizes visible screen and backfills skipped sentences in reverse order with original context`() = runTest {
        val book = chapterBook(20)
        val translator = FakeTranslator()
        val page = PageTranslation(
            scope = backgroundScope,
            translator = translator,
            cache = MemoryPageTranslationCache(),
            sentencesFrom = sentencesOf(book),
            ahead = 4,
            behind = { it.text.drop(1).toInt() < 10 },
            backfillSkipped = true,
        )

        page.start(0, "start")
        runCurrent()
        assertEquals(listOf("s0", "s1", "s2", "s3"), translator.asked.map { it.first })

        // Reader jumped past s4..s9 in the same chapter; translate s10..s13 first, then idle backfill s9..s4.
        page.onReader(PageReader.Beyond)
        runCurrent()

        assertEquals(
            listOf(
                "s0" to null,
                "s1" to "s0",
                "s2" to "s1",
                "s3" to "s2",
                "s10" to "s9",
                "s11" to "s10",
                "s12" to "s11",
                "s13" to "s12",
                "s9" to "s8",
                "s8" to "s7",
                "s7" to "s6",
                "s6" to "s5",
                "s5" to "s4",
                "s4" to "s3",
            ),
            translator.asked,
        )
        assertEquals(PageTranslationState.Ahead, page.state.value)
        for (i in 0..13) {
            assertEquals("S$i", page.translationOf(book[i])?.translation)
        }
    }

    @Test
    fun `visible skipped sentence preempts off-screen ahead sentences when scrolling back up`() = runTest {
        val book = chapterBook(25)
        val gate = CompletableDeferred<Unit>()
        var behindCutoff = 10
        val translator = FakeTranslator().apply {
            gateOn = { text -> if (text == "s11") gate else null }
        }
        val page = PageTranslation(
            scope = backgroundScope,
            translator = translator,
            cache = MemoryPageTranslationCache(),
            sentencesFrom = sentencesOf(book),
            ahead = 4,
            behind = { it.text.drop(1).toInt() < behindCutoff },
            backfillSkipped = true,
        )

        page.start(0, "start")
        runCurrent()

        page.onReader(PageReader.Beyond)
        runCurrent()
        // s10 translated, s11 waiting on gate.
        assertEquals(listOf("s0", "s1", "s2", "s3", "s10", "s11"), translator.asked.map { it.first })

        // Reader scrolls up so s9 is back on screen before s12..s14 are asked.
        behindCutoff = 9
        page.onReader(PageReader.Within(book[10]))
        gate.complete(Unit)
        runCurrent()

        val order = translator.asked.map { it.first }
        assertTrue(order.indexOf("s9") < order.indexOf("s12"))
        assertTrue(order.indexOf("s8") > order.indexOf("s14"))
    }

    @Test
    fun `does not backfill sentences from a previous chapter once reader moves to next chapter`() = runTest {
        val ch1 = (0 until 8).map { i -> PageSentence("c$i", "ch1.xhtml", "#p$i", null) }
        val ch2 = (0 until 6).map { i -> PageSentence("d$i", "ch2.xhtml", "#p$i", null) }
        val book = ch1 + ch2
        val gateC6 = CompletableDeferred<Unit>()
        val translator = FakeTranslator().apply {
            gateOn = { text -> if (text == "c6") gateC6 else null }
        }
        val page = PageTranslation(
            scope = backgroundScope,
            translator = translator,
            cache = MemoryPageTranslationCache(),
            sentencesFrom = sentencesOf(book),
            ahead = 2,
            behind = { s -> s.href == "ch1.xhtml" && s.text.drop(1).toInt() < 6 },
            backfillSkipped = true,
        )

        page.start(0, "start")
        runCurrent()

        // Skip c2..c5, suspend on c6.
        page.onReader(PageReader.Beyond)
        runCurrent()
        assertEquals(listOf("c0", "c1", "c6"), translator.asked.map { it.first })

        // Jump straight into ch2 while c2..c5 were pending in ch1.
        page.onReader(PageReader.Elsewhere(ch1.size, "ch2.xhtml#p0"))
        gateC6.complete(Unit)
        runCurrent()

        val askedTexts = translator.asked.map { it.first }
        assertFalse("c2" in askedTexts)
        assertFalse("c3" in askedTexts)
        assertFalse("c4" in askedTexts)
        assertFalse("c5" in askedTexts)
        assertTrue("d0" in askedTexts)
        assertTrue("d1" in askedTexts)
    }

    @Test
    fun `backfills remaining skipped sentences even when forward walk reaches end of book`() = runTest {
        val book = chapterBook(8)
        val translator = FakeTranslator()
        val page = PageTranslation(
            scope = backgroundScope,
            translator = translator,
            cache = MemoryPageTranslationCache(),
            sentencesFrom = sentencesOf(book),
            ahead = 4,
            behind = { it.text.drop(1).toInt() < 6 },
            backfillSkipped = true,
        )

        page.start(0, "start")
        runCurrent()
        page.onReader(PageReader.Beyond)
        runCurrent()

        assertEquals(
            listOf("s0", "s1", "s2", "s3", "s6", "s7", "s5", "s4"),
            translator.asked.map { it.first },
        )
        assertEquals(PageTranslationState.Ended, page.state.value)
    }

    @Test
    fun `retries halted backfill sentence on retry`() = runTest {
        val book = chapterBook(8)
        var failOnce = true
        val translator = FakeTranslator().apply {
            failWith = { text ->
                if (text == "s5" && failOnce) {
                    failOnce = false
                    TranslationError.InvalidKey(401)
                } else {
                    null
                }
            }
        }
        val page = PageTranslation(
            scope = backgroundScope,
            translator = translator,
            cache = MemoryPageTranslationCache(),
            sentencesFrom = sentencesOf(book),
            ahead = 4,
            behind = { it.text.drop(1).toInt() < 6 },
            backfillSkipped = true,
        )

        page.start(0, "start")
        runCurrent()
        page.onReader(PageReader.Beyond)
        runCurrent()

        assertTrue(page.state.value is PageTranslationState.Halted)

        page.retry()
        runCurrent()

        assertEquals(PageTranslationState.Ended, page.state.value)
        assertEquals("S5", page.translationOf(book[5])?.translation)
        assertEquals("S4", page.translationOf(book[4])?.translation)
    }

    @Test
    fun `stop while checking skipped visibility does not throw IllegalStateException`() = runTest {
        val book = chapterBook(25)
        val gate = CompletableDeferred<Unit>()
        val behindCheck = CompletableDeferred<Boolean>()
        var checkStarted = false
        val translator = FakeTranslator().apply {
            gateOn = { text -> if (text == "s11") gate else null }
        }
        val page = PageTranslation(
            scope = backgroundScope,
            translator = translator,
            cache = MemoryPageTranslationCache(),
            sentencesFrom = sentencesOf(book),
            ahead = 4,
            behind = { sentence ->
                if (checkStarted && sentence.text == "s9") {
                    behindCheck.await()
                } else {
                    sentence.text.drop(1).toInt() < 10
                }
            },
            backfillSkipped = true,
        )

        page.start(0, "start")
        runCurrent()
        page.onReader(PageReader.Beyond)
        runCurrent()

        checkStarted = true
        page.onReader(PageReader.Within(book[10]))
        gate.complete(Unit)
        runCurrent()

        // Stop clears failureScope before behind() finishes returning false.
        page.stop()
        behindCheck.complete(false)
        runCurrent()
    }
}
