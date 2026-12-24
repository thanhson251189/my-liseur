package com.chmouel.liseur.mywebnovel

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebNovelEngineLogicTest {

    private fun fakeSource(
        id: String,
        type: ContentType = ContentType.TEXT,
        lang: SourceLanguage = SourceLanguage.ZH,
        tags: Set<SourceTag> = emptySet(),
    ): WebNovelSource = object : WebNovelSource {
        override val id = id
        override val name = id
        override val defaultBaseUrl = "https://$id.example"
        override val contentType = type
        override val language = lang
        override val tags = tags
        override val browseSections = emptyList<WebNovelBrowseSection>()
        override suspend fun browse(client: WebNovelHttp, baseUrl: String, sectionId: String, pagePath: String?) =
            WebNovelBrowsePage(emptyList())
        override suspend fun search(client: WebNovelHttp, baseUrl: String, query: String) = emptyList<WebNovelSummary>()
        override suspend fun detail(client: WebNovelHttp, baseUrl: String, bookPath: String) =
            WebNovelDetail(id, bookPath, id, chapters = emptyList())
        override suspend fun chapterContent(client: WebNovelHttp, baseUrl: String, chapterPath: String) = ""
        override fun matchBookPath(url: String, effectiveBaseUrl: String): String? = null
    }

    @Test
    fun `source filter applies hideAdult, OR within group, AND across groups`() {
        val zhRaw = fakeSource("zh", ContentType.TEXT, SourceLanguage.ZH, setOf(SourceTag.RAW))
        val enAdult = fakeSource("en18", ContentType.TEXT, SourceLanguage.EN, setOf(SourceTag.ADULT_18))
        val zhComic = fakeSource("comic", ContentType.COMIC, SourceLanguage.ZH, setOf(SourceTag.TRANSLATED))

        val empty = SourceFilter()
        assertTrue(empty.matches(zhRaw, hideAdult = true))
        assertFalse(empty.matches(enAdult, hideAdult = true))
        assertTrue(empty.matches(enAdult, hideAdult = false))

        // OR inside languages, AND with ContentType.TEXT.
        val filter = SourceFilter(
            contentTypes = setOf(ContentType.TEXT),
            languages = setOf(SourceLanguage.ZH, SourceLanguage.EN),
        )
        assertTrue(filter.matches(zhRaw, hideAdult = true))
        assertFalse(filter.matches(zhComic, hideAdult = true))
        assertTrue(filter.matches(enAdult, hideAdult = false))
    }

    @Test
    fun `normalizeBaseUrl cleans trailing slash and rejects unsafe schemes`() {
        assertEquals("https://sudugu520.com", normalizeBaseUrl("  sudugu520.com/  "))
        assertEquals("https://www.sudugu520.com", normalizeBaseUrl("https://www.sudugu520.com/"))
        assertEquals("http://localhost:8080", normalizeBaseUrl("http://localhost:8080/"))
        assertNull(normalizeBaseUrl("javascript:alert(1)"))
        assertNull(normalizeBaseUrl("   "))
    }

    @Test
    fun `smart throttle jitter, backoff, recovery, and pause recommendation`() {
        val policy = SmartThrottlePolicy(
            baseDelayMs = 1_000L,
            smartEnabled = true,
            randomDouble = { 0.5 }, // midpoint: jitter 1.0x, randomBetween midpoint
        )
        assertEquals(1_000L, policy.nextNormalDelayMs())

        // Attempt 1 failure increases extraPenaltyMs (+3500ms) and backs off (7500ms midpoint).
        val d1 = policy.onRetryableAttemptFailure(attempt = 1, retryAfterSeconds = null)
        assertTrue(d1 is BackoffDecision.RetryAfterDelay)
        assertEquals(7_500L, (d1 as BackoffDecision.RetryAfterDelay).delayMs)
        assertEquals(3_500L, policy.extraPenaltyMs)

        // Retry-After header larger than base backoff is honored.
        val d2 = policy.onRetryableAttemptFailure(attempt = 2, retryAfterSeconds = 25)
        assertNotNull(d2)
        assertTrue((d2 as BackoffDecision.RetryAfterDelay).delayMs >= 25_000L)

        // Attempt 3 hits MAX_ATTEMPTS -> returns null.
        assertNull(policy.onRetryableAttemptFailure(attempt = 3, retryAfterSeconds = null))

        // 10 consecutive chapter successes decay penalty.
        val beforeDecay = policy.extraPenaltyMs
        repeat(SmartThrottlePolicy.SUCCESS_STREAK_TO_RECOVER) {
            policy.onChapterSucceeded()
        }
        assertTrue(policy.extraPenaltyMs < beforeDecay)

        // 3 consecutive failed chapters recommend pausing safely.
        assertTrue(policy.onChapterFailed() is BackoffDecision.RetryAfterDelay)
        assertTrue(policy.onChapterFailed() is BackoffDecision.RetryAfterDelay)
        assertEquals(BackoffDecision.PauseRecommended, policy.onChapterFailed())
    }

    @Test
    fun `toRelativePath keeps cross-host CDN URLs and strips same-host origins`() {
        assertEquals("/files/c1.jpg", toRelativePath("https://www.sudugu520.com/files/c1.jpg", "https://sudugu520.com"))
        assertEquals(
            "https://cdn.otherhost.net/covers/123.jpg",
            toRelativePath("https://cdn.otherhost.net/covers/123.jpg", "https://www.sudugu520.com"),
        )
        assertEquals("/14/p-2.html", extractNormalizedPath("https://www.sudugu520.com/14/p-2.html?from=share#dir"))
    }

    @Test
    fun `WebNovelHttp getBytes enforces maxBytes even when contentLength is unknown`() = runBlocking {
        fun unknownLengthClient(payload: ByteArray): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val body = object : ResponseBody() {
                    override fun contentType() = "image/jpeg".toMediaType()
                    override fun contentLength() = -1L
                    override fun source(): BufferedSource = Buffer().write(payload)
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build()
            }
            .build()

        val small = byteArrayOf(1, 2, 3, 4)
        val okHttp = WebNovelHttp(unknownLengthClient(small))
        assertEquals(small.toList(), okHttp.getBytes("https://example.test/cover.jpg", maxBytes = 64)?.toList())

        val oversized = ByteArray(128) { 0x5A }
        val boundedHttp = WebNovelHttp(unknownLengthClient(oversized))
        assertNull(boundedHttp.getBytes("https://example.test/big.jpg", maxBytes = 64))
    }
}
