package com.chmouel.liseur.reader.focus

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.translate.BookFacts
import com.chmouel.liseur.translate.MemoryPageTranslationCache
import com.chmouel.liseur.translate.SentenceTranslations
import com.chmouel.liseur.translate.SentenceTranslator
import com.chmouel.liseur.translate.Translated
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalReadiumApi::class)
@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class FocusTranslatedReadingTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val mainExecutor = Executors.newSingleThreadExecutor { Thread(it, "focus-translation-main") }
    private val main = mainExecutor.asCoroutineDispatcher()
    private val uncaught = LinkedBlockingQueue<Throwable>()
    private val scope = CoroutineScope(
        SupervisorJob() + main + CoroutineExceptionHandler { _, error -> uncaught.put(error) },
    )

    private lateinit var publication: Publication

    @Before
    fun setUp() = runBlocking {
        val epub = File(folder.root, "focus-translation-book.epub").also(::writeEpub)
        val context = ApplicationProvider.getApplicationContext<Application>()
        val http = DefaultHttpClient()
        val assets = AssetRetriever(context.contentResolver, http)
        val asset = assets.retrieve(epub.toUrl(isDirectory = false)).getOrNull()!!
        publication = PublicationOpener(DefaultPublicationParser(context, http, assets, pdfFactory = null))
            .open(asset, allowUserInteraction = false).getOrNull()!!
    }

    @After
    fun tearDown() = runBlocking {
        publication.close()
        scope.coroutineContext.job.cancelAndJoin()
        main.close()
        mainExecutor.shutdownNow()
        assertEquals("Uncaught exception", null, uncaught.poll())
    }

    private fun controller() = FocusReadingController(scope = scope)

    @Test
    fun `focus reading shows translated sentences with the book's own locators`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val controller = controller()
        val translator = FakeFocusTranslator { "VI:$it" }
        withContext(main) {
            assertTrue(controller.start(publication, start, translator))
        }
        assertNotNull(controller.state.value)
        assertEquals("VI:$SENTENCE_1", controller.state.value?.sentence)
        assertEquals(start.href.toString(), controller.state.value?.locator?.href?.toString())

        withContext(main) { controller.next() }
        controller.state.first { it?.sentence == "VI:$SENTENCE_2" }
        withContext(main) { controller.previous() }
        controller.state.first { it?.sentence == "VI:$SENTENCE_1" }
        Unit
    }

    @Test
    fun `bilingual mode shows the original above its translation`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val controller = controller()
        val translator = FakeFocusTranslator(bilingual = true) { "VI:$it" }
        withContext(main) {
            assertTrue(controller.start(publication, start, translator))
        }
        assertEquals("$SENTENCE_1\nVI:$SENTENCE_1", controller.state.value?.sentence)
    }

    @Test
    fun `a failing translation falls back to the original sentence`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val controller = controller()
        val translator = FakeFocusTranslator(fail = true) { it }
        withContext(main) {
            assertTrue(controller.start(publication, start, translator))
        }
        assertEquals(SENTENCE_1, controller.state.value?.sentence)
    }

    @Test
    fun `page translator uses the shared sentence translations and bilingual flag`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val locator = start.copy(text = Locator.Text(highlight = SENTENCE_1))
        val plain = PageFocusTranslator(
            SentenceTranslations(FakeTranslator { "VI:$it" }, MemoryPageTranslationCache()),
        )
        val plainText = plain.display(SENTENCE_1, locator)
        assertEquals("VI:$SENTENCE_1", plainText.text)
        assertEquals(null, plainText.originalLength)

        val bilingual = PageFocusTranslator(
            SentenceTranslations(FakeTranslator(bilingual = true) { "VI:$it" }, MemoryPageTranslationCache()),
        )
        assertTrue(bilingual.bilingual)
        val bilingualText = bilingual.display(SENTENCE_1, locator)
        assertEquals("$SENTENCE_1\nVI:$SENTENCE_1", bilingualText.text)
        assertEquals(SENTENCE_1.length, bilingualText.originalLength)

        val failing = PageFocusTranslator(
            SentenceTranslations(FakeTranslator(fail = true) { it }, MemoryPageTranslationCache()),
        )
        assertEquals(SENTENCE_1, failing.display(SENTENCE_1, locator).text)
    }

    @Test
    fun `focus holds the shared translations until its session ends`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val translations = SentenceTranslations(FakeTranslator { "VI:$it" }, MemoryPageTranslationCache())
        val page = PageFocusTranslator(translations)
        val controller = controller()
        withContext(main) {
            assertTrue(controller.start(publication, start, page))
        }
        // The page run may let go while Focus is open; the Focus hold keeps the translator alive.
        translations.release()
        assertTrue(translations.open)

        withContext(main) { controller.stop() }
        assertFalse(translations.open)
    }

    @Test
    fun `a cancelled first sentence releases the translator hold`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val translations = SentenceTranslations(FakeTranslator { "VI:$it" }, MemoryPageTranslationCache())
        val page = object : FocusSentenceTranslator by PageFocusTranslator(translations) {
            override suspend fun display(original: String, locator: Locator): FocusDisplayText {
                throw CancellationException("reader closed")
            }
        }
        val controller = controller()
        try {
            withContext(main) { controller.start(publication, start, page) }
        } catch (_: CancellationException) {
        }
        // The hold taken before the first sentence must be back to the page's own hold.
        translations.release()
        assertFalse(translations.open)
    }

    @Test
    fun `focus reading follows read aloud sentences and keeps the voice state`() = runBlocking {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val controller = controller()
        withContext(main) {
            controller.startFollowingReadAloud("Câu một.", start, playing = true)
        }
        val first = controller.state.value!!
        assertEquals("Câu một.", first.sentence)
        assertTrue(first.followingReadAloud)
        assertTrue(first.playing)

        withContext(main) {
            controller.updateFollowingReadAloud("Câu hai.", start, playing = false)
            controller.step(forward = true)
            controller.pause()
        }
        val second = controller.state.value!!
        assertEquals("Câu hai.", second.sentence)
        assertFalse(second.playing)
        assertTrue(second.followingReadAloud)

        withContext(main) {
            controller.updateFollowingReadAloud("原文\nDịch", start, playing = true, originalLength = 2)
        }
        assertEquals(2, controller.state.value?.originalLength)

        val exit = withContext(main) { controller.stop() }
        assertEquals(start, exit)
        assertEquals(null, controller.state.value)
    }

    @Test
    fun `focus read aloud text translates or shows bilingual lines`() {
        val start = publication.locatorFromLink(publication.readingOrder.first())!!
        val ui = ReadAloudUi(
            bookId = "book",
            playing = true,
            utterance = start.copy(text = Locator.Text(highlight = "你好。")),
            utteranceText = "Xin chào.",
            translated = true,
        )
        assertEquals("Xin chào.", focusReadAloudText(ui, bilingual = false).text)
        val bilingual = focusReadAloudText(ui, bilingual = true)
        assertEquals("你好。\nXin chào.", bilingual.text)
        assertEquals("你好。".length, bilingual.originalLength)
        val original = ui.copy(translated = false, utteranceText = "你好。")
        assertEquals("你好。", focusReadAloudText(original, bilingual = true).text)
    }

    private class FakeFocusTranslator(
        override val bilingual: Boolean = false,
        private val fail: Boolean = false,
        private val answer: (String) -> String,
    ) : FocusSentenceTranslator {
        override suspend fun display(original: String, locator: Locator): FocusDisplayText {
            if (fail) throw IllegalStateException("boom")
            val translated = answer(original)
            return if (bilingual) {
                FocusDisplayText("$original\n$translated", originalLength = original.length)
            } else {
                FocusDisplayText(translated)
            }
        }
    }

    private class FakeTranslator(
        override val bilingual: Boolean = false,
        private val fail: Boolean = false,
        private val answer: (String) -> String,
    ) : SentenceTranslator {
        override val source: String? = "zh"
        override val target: String = "vi"
        override val destination: String? = null

        override suspend fun answering(): String = if (fail) "fail" else "fake-$bilingual"

        override suspend fun translate(
            sentence: String,
            context: String?,
            identity: String,
            book: BookFacts?,
        ): Translated? {
            if (fail) throw IllegalStateException("boom")
            return Translated(answer(sentence), answering())
        }

        override fun close() = Unit
    }

    private fun writeEpub(target: File) {
        ZipOutputStream(target.outputStream()).use { zip ->
            val mimetype = "application/epub+zip".toByteArray()
            zip.setMethod(ZipOutputStream.STORED)
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    size = mimetype.size.toLong()
                    compressedSize = mimetype.size.toLong()
                    crc = CRC32().apply { update(mimetype) }.value
                },
            )
            zip.write(mimetype)
            zip.closeEntry()
            zip.setMethod(ZipOutputStream.DEFLATED)
            fun put(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            put(
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>""",
            )
            put(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id" xml:lang="en">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="id">urn:uuid:focus-translation-test</dc:identifier>
                    <dc:title>Focus Translation Test</dc:title>
                    <dc:language>en</dc:language>
                    <meta property="dcterms:modified">2020-01-01T00:00:00Z</meta>
                  </metadata>
                  <manifest>
                    <item id="c1" href="one.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="c1"/>
                  </spine>
                </package>""",
            )
            put(
                "OEBPS/one.xhtml",
                """<?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>One</title></head>
                  <body>
                    <p>$SENTENCE_1 $SENTENCE_2</p>
                  </body>
                </html>""",
            )
        }
    }

    private companion object {
        const val SENTENCE_1 = "One two three four five six seven eight nine ten."
        const val SENTENCE_2 = "Another sentence follows in chapter one."
    }
}
