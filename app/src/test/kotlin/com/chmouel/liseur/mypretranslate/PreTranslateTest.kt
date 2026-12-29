package com.chmouel.liseur.mypretranslate

import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.TranslationContextSize
import com.chmouel.liseur.mymoxhimt.MoxhiModelSet
import com.chmouel.liseur.mymoxhimt.pageTranslationSettingsSnapshot
import com.chmouel.liseur.translate.BookFacts
import com.chmouel.liseur.translate.MemoryPageTranslationCache
import com.chmouel.liseur.translate.PageSentence
import com.chmouel.liseur.translate.PageSentences
import com.chmouel.liseur.translate.PageTranslationCache
import com.chmouel.liseur.translate.SentenceRequests
import com.chmouel.liseur.translate.SentenceTranslations
import com.chmouel.liseur.translate.SentenceTranslator
import com.chmouel.liseur.translate.Translated
import com.chmouel.liseur.translate.TranslationError
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PreTranslateTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeTranslator(
        override val destination: String? = null,
    ) : SentenceTranslator {
        override val source = "zh"
        override val target = "vi"
        val asked = mutableListOf<String>()
        var failFor: MutableMap<String, TranslationError> = mutableMapOf()

        override suspend fun answering(): String = "moxhi|MOXHI60|zh|vi"

        override suspend fun translate(
            sentence: String,
            context: String?,
            identity: String,
            book: BookFacts?,
        ): Translated {
            failFor[sentence]?.let { throw it }
            asked += sentence
            return Translated("vi:$sentence", identity)
        }

        override fun close() = Unit
    }

    @Test
    fun `orderedChapterIndices handles off, ahead chapters, and whole book forward wrap`() {
        assertEquals(emptyList<Int>(), orderedChapterIndices(2, 10, PreTranslateMode.OFF, 5))
        assertEquals(listOf(2, 3, 4, 5, 6, 7), orderedChapterIndices(2, 10, PreTranslateMode.AHEAD_CHAPTERS, 5))
        assertEquals(listOf(8, 9), orderedChapterIndices(8, 10, PreTranslateMode.AHEAD_CHAPTERS, 5))
        assertEquals(listOf(3), orderedChapterIndices(3, 10, PreTranslateMode.AHEAD_CHAPTERS, 0))
        assertEquals(emptyList<Int>(), orderedChapterIndices(-1, 10, PreTranslateMode.AHEAD_CHAPTERS, 5))
        assertEquals(emptyList<Int>(), orderedChapterIndices(0, 0, PreTranslateMode.WHOLE_BOOK, 5))
        assertEquals(
            listOf(3, 4, 5, 0, 1, 2),
            orderedChapterIndices(3, 6, PreTranslateMode.WHOLE_BOOK, 5),
        )
    }

    @Test
    fun `shouldAutoPreTranslate protects paid providers when onDeviceOnly is enabled`() {
        assertTrue(isOnDeviceProvider(null))
        assertFalse(isOnDeviceProvider("api.openai.com"))

        assertFalse(shouldAutoPreTranslate(PreTranslateMode.OFF, onDeviceOnly = false, destination = null))
        assertTrue(shouldAutoPreTranslate(PreTranslateMode.AHEAD_CHAPTERS, onDeviceOnly = true, destination = null))
        assertTrue(shouldAutoPreTranslate(PreTranslateMode.WHOLE_BOOK, onDeviceOnly = true, destination = null))
        assertFalse(shouldAutoPreTranslate(PreTranslateMode.AHEAD_CHAPTERS, onDeviceOnly = true, destination = "Gemini"))
        assertTrue(shouldAutoPreTranslate(PreTranslateMode.AHEAD_CHAPTERS, onDeviceOnly = false, destination = "Gemini"))
    }

    @Test
    fun `isWebNovelEpubPath accepts existing epubs inside webnovel dir and rejects traversal`() {
        val webDir = tempFolder.newFolder("mywebnovel")
        val inside = File(webDir, "book.epub").apply { writeText("epub") }
        val missing = File(webDir, "missing.epub")
        val outside = tempFolder.newFile("outside.epub")

        assertTrue(isWebNovelEpubPath(inside.absolutePath, webDir))
        assertFalse(isWebNovelEpubPath(missing.absolutePath, webDir))
        assertFalse(isWebNovelEpubPath(outside.absolutePath, webDir))
        assertFalse(isWebNovelEpubPath("${webDir.absolutePath}/../outside.epub", webDir))
        assertFalse(isWebNovelEpubPath(null, webDir))
    }

    @Test
    fun `preTranslateIdentityKey ignores display switches and detects model or settings changes`() {
        val base = pageTranslationSettingsSnapshot(
            app = AppSettings(translationProvider = "moxhi", translationTarget = "vi"),
            bilingual = false,
            italicDialogue = false,
            modelChoice = MoxhiModelSet.MOXHI60,
            contextWindow = false,
            termsRevision = 0,
            textFixRevision = 0,
            cacheClearRevision = 0,
        )
        val displayOnly = base.copy(bilingual = true, italicDialogue = true, textFixRevision = 9)
        assertEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(displayOnly))

        assertNotEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(base.copy(modelChoice = MoxhiModelSet.HACHIMI60)))
        assertNotEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(base.copy(contextWindow = true)))
        assertNotEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(base.copy(termsRevision = 1)))
        assertNotEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(base.copy(cacheClearRevision = 1)))
        assertNotEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(base.copy(target = "en")))
        assertNotEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(base.copy(context = TranslationContextSize.LARGE)))
        assertNotEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(base.copy(qtRevision = 1)))
    }

    @Test
    fun `classifyPreTranslateError skips sentence errors and maps blocking errors`() {
        assertNull(classifyPreTranslateError(TranslationError.Refused()))
        assertNull(classifyPreTranslateError(TranslationError.Empty()))
        assertNull(classifyPreTranslateError(TranslationError.Truncated()))
        assertNull(classifyPreTranslateError(TranslationError.Malformed("bad")))
        assertEquals(PreTranslateErrorKind.Network, classifyPreTranslateError(TranslationError.Network(IOException("offline"))))
        assertEquals(PreTranslateErrorKind.NotDownloaded, classifyPreTranslateError(TranslationError.NotDownloaded()))
        assertEquals(PreTranslateErrorKind.RateLimited, classifyPreTranslateError(TranslationError.RateLimited(429)))
        assertEquals(PreTranslateErrorKind.NotSetUp, classifyPreTranslateError(TranslationError.InvalidKey()))
    }

    @Test
    fun `preTranslateChapter stops at boundary, shares cache with reader, and handles errors`() = runTest {
        val cache = MemoryPageTranslationCache()
        val translator = FakeTranslator().apply {
            failFor["bad"] = TranslationError.Refused()
        }
        val ch1S1 = PageSentence("s1", "ch1.xhtml", "#p1", null)
        val ch1S2 = PageSentence("bad", "ch1.xhtml", "#p2", "s1")
        val ch1S3 = PageSentence("s3", "ch1.xhtml", "#p3", "bad")
        val ch2S1 = PageSentence("next", "ch2.xhtml", "#p1", null)
        val list = listOf(ch1S1, ch1S2, ch1S3, ch2S1)
        var idx = 0
        val sentences = PageSentences { list.getOrNull(idx++) }
        val requests = SentenceRequests(translator, null, null)

        val stats = preTranslateChapter(
            sentences = sentences,
            targetHref = "ch1.xhtml",
            translator = translator,
            requests = requests,
            cache = cache,
            visiblePageBusy = MutableStateFlow(false),
        )
        assertEquals(ChapterTranslateStats(translated = 2, cached = 0, failed = 1), stats)
        assertEquals(listOf("s1", "s3"), translator.asked)

        // Visible reader resolving the pre-translated sentences gets instant cache hits.
        val readerTranslations = SentenceTranslations(translator, cache)
        assertEquals("vi:s1", readerTranslations.resolve(ch1S1, null).text)
        assertEquals("vi:s3", readerTranslations.resolve(ch1S3, "bad").text)
        assertEquals(2, translator.asked.size)
    }

    @Test
    fun `preTranslateChapter yields while visible page is busy and rethrows blocking errors`() = runTest {
        val busy = MutableStateFlow(true)
        val cache = MemoryPageTranslationCache()
        val translator = FakeTranslator().apply {
            failFor["net"] = TranslationError.Network(IOException("offline"))
        }
        val gate = CompletableDeferred<Unit>()
        val items = listOf(
            PageSentence("s1", "ch1.xhtml", "#p1", null),
            PageSentence("net", "ch1.xhtml", "#p2", "s1"),
        )
        var idx = 0
        val sentences = PageSentences { items.getOrNull(idx++) }
        val requests = SentenceRequests(translator, null, null)

        val job = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching {
                preTranslateChapter(
                    sentences = sentences,
                    targetHref = "ch1.xhtml",
                    translator = translator,
                    requests = requests,
                    cache = cache,
                    visiblePageBusy = busy,
                )
            }.also { gate.complete(Unit) }
        }
        runCurrent()
        assertTrue(translator.asked.isEmpty())
        assertFalse(job.isCompleted)

        busy.value = false
        gate.await()
        val result = job.await()
        assertTrue(result.exceptionOrNull() is TranslationError.Network)
        assertEquals(listOf("s1"), translator.asked)
    }

    private class DroppingPageTranslationCache : PageTranslationCache {
        var stamp: Long = 0L
        var refusedKeys: Set<String> = emptySet()
        val putCalls = mutableListOf<Triple<String, String, Long>>()

        override suspend fun get(key: String): PageTranslationCache.Lookup =
            PageTranslationCache.Lookup(
                translation = null,
                stamp = stamp,
                refused = key in refusedKeys,
            )

        override suspend fun put(key: String, value: String, stamp: Long) {
            putCalls += Triple(key, value, stamp)
        }
    }

    @Test
    fun `sessionFallback reuses translations across stop and restart when delegate drops writes`() = runTest {
        val delegate = DroppingPageTranslationCache()
        val cache = SessionFallbackPageTranslationCache(delegate)
        val translator = FakeTranslator()
        val s1 = PageSentence("s1", "ch1.xhtml", "#p1", null)
        val s2 = PageSentence("s2", "ch1.xhtml", "#p2", "s1")

        // First run (e.g. external unimported EPUB where BookCache.inLibrary() is false).
        val firstRun = SentenceTranslations(translator, cache)
        assertEquals("vi:s1", firstRun.resolve(s1, null).text)
        assertEquals("vi:s2", firstRun.resolve(s2, "s1").text)
        assertEquals(2, translator.asked.size)

        // Simulate user stopping translation (`stopTranslatingPage()` releases SentenceTranslations).
        firstRun.release()

        // Restart translation with the same model and cache: must serve from session fallback with 0 new calls.
        val secondRun = SentenceTranslations(translator, cache)
        assertEquals("vi:s1", secondRun.resolve(s1, null).text)
        assertEquals("vi:s2", secondRun.resolve(s2, "s1").text)
        assertEquals(2, translator.asked.size)
        secondRun.release()
    }

    @Test
    fun `sessionFallback clears when delegate stamp advances and drops stale puts`() = runTest {
        val delegate = DroppingPageTranslationCache().apply { stamp = 5L }
        val cache = SessionFallbackPageTranslationCache(delegate)

        val initial = cache.get("k1")
        assertNull(initial.translation)
        assertEquals(5L, initial.stamp)

        cache.put("k1", "old-translation", stamp = 5L)
        assertEquals("old-translation", cache.get("k1").translation)

        // Simulate SavedTranslations.clear() / clearBook() / switchModel() advancing the stamp.
        delegate.stamp = 6L
        val afterClear = cache.get("k1")
        assertNull(afterClear.translation)
        assertEquals(6L, afterClear.stamp)

        // Late write from the old stamp must be ignored.
        cache.put("k1", "stale-translation", stamp = 5L)
        assertNull(cache.get("k1").translation)

        // Fresh write under the new stamp is retained.
        cache.put("k1", "new-translation", stamp = 6L)
        assertEquals("new-translation", cache.get("k1").translation)
    }

    @Test
    fun `sessionFallback preserves refused flag and ignores missed stamp writes`() = runTest {
        val delegate = DroppingPageTranslationCache().apply { stamp = 0L }
        val cache = SessionFallbackPageTranslationCache(delegate)

        cache.put("k1", "should-not-keep", stamp = -1L)
        assertNull(cache.get("k1").translation)

        cache.put("k2", "cached-before", stamp = 0L)
        delegate.refusedKeys = setOf("k2")
        val lookup = cache.get("k2")
        assertNull(lookup.translation)
        assertTrue(lookup.refused)
    }

    @Test
    fun `isWebNovelEpubPath handles spaces in filenames`() {
        val webDir = tempFolder.newFolder("mywebnovel")
        val inside = File(webDir, "my web novel.epub").apply { writeText("epub") }
        assertTrue(isWebNovelEpubPath(inside.absolutePath, webDir))
    }

    @Test
    fun `sessionFallback never rolls lastStamp backward on out-of-order stale gets`() = runTest {
        val delegate = DroppingPageTranslationCache().apply { stamp = 1L }
        val cache = SessionFallbackPageTranslationCache(delegate)

        cache.put("old", "v1", stamp = 1L)
        delegate.stamp = 3L
        cache.put("new", "v3", stamp = 3L)

        // Simulate a late/stale lookup from an older stamp arriving out of order.
        delegate.stamp = 1L
        val staleLookup = cache.get("new")
        assertNull(staleLookup.translation)

        delegate.stamp = 3L
        assertEquals("v3", cache.get("new").translation)
    }

    @Test
    fun `preTranslateChapter aborts without counting when translator identity shifts mid-sentence`() = runTest {
        val cache = MemoryPageTranslationCache()
        val translator = object : SentenceTranslator {
            override val source = "zh"
            override val target = "vi"
            override val destination: String? = null
            var identity = "moxhi|MOXHI60|zh|vi"

            override suspend fun answering(): String = identity

            override suspend fun translate(
                sentence: String,
                context: String?,
                identity: String,
                book: BookFacts?,
            ): Translated {
                this.identity = "moxhi|HACHIMI60|zh|vi"
                return Translated("vi:$sentence", identity)
            }

            override fun close() = Unit
        }
        val list = listOf(PageSentence("s1", "ch1.xhtml", "#p1", null))
        var idx = 0
        val sentences = PageSentences { list.getOrNull(idx++) }
        val stats = preTranslateChapter(
            sentences = sentences,
            targetHref = "ch1.xhtml",
            translator = translator,
            requests = SentenceRequests(translator, null, null),
            cache = cache,
            visiblePageBusy = MutableStateFlow(false),
        )
        assertEquals(ChapterTranslateStats(translated = 0, cached = 0, failed = 0, aborted = true), stats)
    }

    @Test
    fun `preTranslateChapter aborts when translate returns null after provider rebound`() = runTest {
        val cache = MemoryPageTranslationCache()
        var asked = 0
        val translator = object : SentenceTranslator {
            override val source = "zh"
            override val target = "vi"
            override val destination: String? = null
            var identity = "moxhi|MOXHI60|zh|vi"

            override suspend fun answering(): String = identity

            override suspend fun translate(
                sentence: String,
                context: String?,
                identity: String,
                book: BookFacts?,
            ): Translated? {
                asked++
                this.identity = "gemini|cloud|zh|vi"
                return null
            }

            override fun close() = Unit
        }
        val list = listOf(
            PageSentence("s1", "ch1.xhtml", "#p1", null),
            PageSentence("s2", "ch1.xhtml", "#p2", "s1"),
        )
        var idx = 0
        val stats = preTranslateChapter(
            sentences = PageSentences { list.getOrNull(idx++) },
            targetHref = "ch1.xhtml",
            translator = translator,
            requests = SentenceRequests(translator, null, null),
            cache = cache,
            visiblePageBusy = MutableStateFlow(false),
        )
        assertEquals(ChapterTranslateStats(translated = 0, cached = 0, failed = 0, aborted = true), stats)
        assertEquals(1, asked)
    }

    @Test
    fun `preTranslateChapter aborts immediately when answering differs from expectedIdentity`() = runTest {
        val cache = MemoryPageTranslationCache()
        val translator = FakeTranslator()
        val list = listOf(PageSentence("s1", "ch1.xhtml", "#p1", null))
        var idx = 0
        val stats = preTranslateChapter(
            sentences = PageSentences { list.getOrNull(idx++) },
            targetHref = "ch1.xhtml",
            translator = translator,
            requests = SentenceRequests(translator, null, null),
            cache = cache,
            visiblePageBusy = MutableStateFlow(false),
            expectedIdentity = "different-identity",
        )
        assertEquals(ChapterTranslateStats(translated = 0, cached = 0, failed = 0, aborted = true), stats)
        assertTrue(translator.asked.isEmpty())
    }

    @Test
    fun `preTranslateChapter counts non-halting errors as failed without aborting`() = runTest {
        val cache = MemoryPageTranslationCache()
        val translator = FakeTranslator().apply {
            failFor["s1"] = TranslationError.Empty()
        }
        val list = listOf(
            PageSentence("s1", "ch1.xhtml", "#p1", null),
            PageSentence("s2", "ch1.xhtml", "#p2", "s1"),
        )
        var idx = 0
        val stats = preTranslateChapter(
            sentences = PageSentences { list.getOrNull(idx++) },
            targetHref = "ch1.xhtml",
            translator = translator,
            requests = SentenceRequests(translator, null, null),
            cache = cache,
            visiblePageBusy = MutableStateFlow(false),
        )
        assertEquals(ChapterTranslateStats(translated = 1, cached = 0, failed = 1, aborted = false), stats)
        assertEquals(listOf("s2"), translator.asked)
    }
}
