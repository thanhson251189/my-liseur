package com.chmouel.liseur.mywebnovel

import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

class WebNovelLogicTest {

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
        override suspend fun browse(client: WebNovelHttp, baseUrl: String, sectionId: String) = emptyList<WebNovelSummary>()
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
    fun `custom base URL persists until app update changes defaultBaseUrl`() {
        val cfg = SourceOverrideConfig(
            enabled = true,
            customBaseUrl = "https://mirror.example.com",
            defaultUrlWhenEdited = "https://v1.example.com",
        )
        // App default unchanged -> keep user's custom mirror.
        val kept = resolveEffectiveBaseUrl("https://v1.example.com", cfg)
        assertEquals("https://mirror.example.com", kept.effectiveUrl)
        assertTrue(kept.isCustom)
        assertFalse(kept.overriddenByAppUpdate)

        // App update ships new defaultBaseUrl -> overwrite custom URL automatically.
        val updated = resolveEffectiveBaseUrl("https://v2.example.com", cfg)
        assertEquals("https://v2.example.com", updated.effectiveUrl)
        assertFalse(updated.isCustom)
        assertTrue(updated.overriddenByAppUpdate)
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
    fun `needsQueryTranslation skips same-script queries and translates Vietnamese queries`() {
        assertTrue(needsQueryTranslation("Phàm nhân tu tiên", SourceLanguage.ZH))
        assertFalse(needsQueryTranslation("凡人修仙传", SourceLanguage.ZH))
        assertTrue(needsQueryTranslation("Kiếm lai", SourceLanguage.EN))
        assertFalse(needsQueryTranslation("Shadow Slave", SourceLanguage.EN))
        assertFalse(needsQueryTranslation("Truyện bất kỳ", SourceLanguage.VI))
    }

    @Test
    fun `needsDisplayTranslation checks same language, blanks and digits`() {
        assertFalse(needsDisplayTranslation("   ", SourceLanguage.ZH, "vi"))
        assertFalse(needsDisplayTranslation("12345 - 67", SourceLanguage.ZH, "vi"))
        assertFalse(needsDisplayTranslation("Chapter 1", SourceLanguage.EN, "en"))
        assertFalse(needsDisplayTranslation("Chương 1", SourceLanguage.VI, "vi"))
        assertFalse(needsDisplayTranslation("第1章", SourceLanguage.ZH, "zh-Hans"))
        assertTrue(needsDisplayTranslation("第1章 陨落的天才", SourceLanguage.ZH, "vi"))
        assertTrue(needsDisplayTranslation("Chapter 1: Beginning", SourceLanguage.EN, "vi"))
    }

    @Test
    fun `selectDisplayServiceIds separates Chinese and English provider policies`() {
        // Auto ZH -> vi prioritizes QT Translator, then MoxhiMT, and stays on-device only.
        val available = listOf("device", "moxhimt", "myqt", "mlkit", "gemini", "openai")

        val zhViAuto = selectDisplayServiceIds(
            sourceLang = SourceLanguage.ZH,
            targetTag = "vi",
            chosenZhProvider = "",
            chosenOtherProvider = "",
            availableIds = available,
        )
        assertEquals(listOf("myqt", "moxhimt", "mlkit", "device"), zhViAuto)

        // Auto ZH -> en excludes one-way ZH->VI engines and stays on-device only.
        val zhEnAuto = selectDisplayServiceIds(
            sourceLang = SourceLanguage.ZH,
            targetTag = "en",
            chosenZhProvider = "",
            chosenOtherProvider = "",
            availableIds = available,
        )
        assertFalse("myqt" in zhEnAuto)
        assertFalse("moxhimt" in zhEnAuto)
        assertFalse("gemini" in zhEnAuto)
        assertFalse("openai" in zhEnAuto)
        assertEquals(listOf("mlkit", "device"), zhEnAuto)

        // Explicit ZH provider overrides Auto (allows cloud/API when chosen explicitly).
        assertEquals(
            listOf("gemini"),
            selectDisplayServiceIds(
                sourceLang = SourceLanguage.ZH,
                targetTag = "vi",
                chosenZhProvider = "gemini",
                chosenOtherProvider = "mlkit",
                availableIds = available,
            ),
        )

        // Auto EN -> vi skips MoxhiMT and honors separate English preference.
        val enViExplicit = selectDisplayServiceIds(
            sourceLang = SourceLanguage.EN,
            targetTag = "vi",
            chosenZhProvider = "moxhimt",
            chosenOtherProvider = "device",
            availableIds = available,
        )
        assertEquals(listOf("device"), enViExplicit)
    }

    @Test
    fun `translationCacheKey is deterministic and splitDescriptionForTranslation caps size`() {
        val k1 = translationCacheKey("moxhimt:abc", "zh", "vi", "  凡人修仙传  ")
        val k2 = translationCacheKey("moxhimt:abc", "zh", "vi", "凡人修仙传")
        val k3 = translationCacheKey("mlkit:", "zh", "vi", "凡人修仙传")
        assertEquals(k1, k2)
        assertFalse(k1 == k3)

        val parts = splitDescriptionForTranslation("  Line one\n\nLine two exceeds cap ", maxChars = 15)
        assertEquals(listOf("Line one", "Line tw…"), parts)
    }

    @Test
    fun `displaySessionKey changes whenever model, context, terms, display prefs, app target or cacheEpoch change`() {
        val base = displaySessionKey(
            sourceLang = SourceLanguage.ZH,
            targetPref = "",
            zhProvider = "",
            otherProvider = "",
            appTarget = "vi",
            moxhiModel = "MOXHI60",
            moxhiContext = false,
            moxhiTermsRevision = 0,
            cacheEpoch = 0,
            multiline = false,
            text = "没钱修什么仙？",
        )
        assertFalse(base == displaySessionKey(SourceLanguage.ZH, "", "", "", "vi", "HACHIMI60", false, 0, 0, false, "没钱修什么仙？"))
        assertFalse(base == displaySessionKey(SourceLanguage.ZH, "", "", "", "vi", "MOXHI60", true, 0, 0, false, "没钱修什么仙？"))
        assertFalse(base == displaySessionKey(SourceLanguage.ZH, "", "", "", "vi", "MOXHI60", false, 1, 0, false, "没钱修什么仙？"))
        assertFalse(base == displaySessionKey(SourceLanguage.ZH, "", "mlkit", "", "vi", "MOXHI60", false, 0, 0, false, "没钱修什么仙？"))
        assertFalse(base == displaySessionKey(SourceLanguage.ZH, "", "", "device", "vi", "MOXHI60", false, 0, 0, false, "没钱修什么仙？"))
        assertFalse(base == displaySessionKey(SourceLanguage.ZH, "", "", "", "en", "MOXHI60", false, 0, 0, false, "没钱修什么仙？"))
        assertFalse(base == displaySessionKey(SourceLanguage.ZH, "", "", "", "vi", "MOXHI60", false, 0, 1, false, "没钱修什么仙？"))
        assertFalse(base == displaySessionKey(SourceLanguage.ZH, "", "", "", "vi", "MOXHI60", false, 0, 0, false, "没钱修什么仙？", qtRevision = 1))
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
    fun `inferQuerySourceTag detects Vietnamese diacritics and respects device locale otherwise`() {
        assertEquals("vi", inferQuerySourceTag("Đấu phá thương khung", Locale.ENGLISH))
        assertEquals("vi", inferQuerySourceTag("Tu tiên truyện", Locale.ENGLISH))
        assertEquals("vi", inferQuerySourceTag("trùng sinh", Locale.ENGLISH))
        assertEquals("vi", inferQuerySourceTag("phàm nhân", Locale.ENGLISH))
        assertEquals("vi", inferQuerySourceTag("ta là", Locale.ENGLISH))
        assertEquals("vi", inferQuerySourceTag("ngã dục", Locale.ENGLISH))
        assertEquals("zh-Hans", inferQuerySourceTag("凡人修仙传", Locale.ENGLISH))
        assertEquals("ja", inferQuerySourceTag("進撃の巨人", Locale.ENGLISH))
        assertEquals("en", inferQuerySourceTag("Shadow Slave", Locale.ENGLISH))
        assertEquals("fr", inferQuerySourceTag("Shadow Slave", Locale.FRENCH))
    }

    @Test
    fun `googleTranslateTargetTag maps source languages and parseGoogleTranslateResponse joins segments`() {
        assertEquals("zh-CN", googleTranslateTargetTag(SourceLanguage.ZH))
        assertEquals("en", googleTranslateTargetTag(SourceLanguage.EN))
        assertEquals("ja", googleTranslateTargetTag(SourceLanguage.JA))
        assertEquals("vi", googleTranslateTargetTag(SourceLanguage.VI))

        val single = """[[["凡人修仙传","phàm nhân tu tiên",null,null,1]],null,"vi"]"""
        assertEquals("凡人修仙传", parseGoogleTranslateResponse(single))

        val multiQuoted = """[[["《凡人","a",null,null,1],["修仙传》","b",null,null,1]],null,"vi"]"""
        assertEquals("凡人修仙传", parseGoogleTranslateResponse(multiQuoted))

        assertNull(parseGoogleTranslateResponse("not json"))
        assertNull(parseGoogleTranslateResponse("[[],null,\"vi\"]"))
    }

    @Test
    fun `mergeChaptersList preserves downloaded content while updating titles and appending new chapters`() {
        val bookKey = "sudugu520|/14/"
        val existing = listOf(
            WebChapterEntity(bookKey, 0, "/14/1.html", "Old Ch 1", contentText = "Downloaded body", downloadedAt = 100L),
            WebChapterEntity(bookKey, 1, "/14/2.html", "Ch 2", contentText = null),
        )
        val remote = listOf(
            WebNovelChapterRef(0, "/14/1.html", "New Ch 1"),
            WebNovelChapterRef(1, "/14/2.html", "Ch 2"),
            WebNovelChapterRef(2, "/14/3.html", "Ch 3"),
        )
        val merged = mergeChaptersList(bookKey, existing, remote)
        assertEquals(3, merged.size)
        assertEquals("New Ch 1", merged[0].title)
        assertEquals("Downloaded body", merged[0].contentText)
        assertEquals(2, merged[2].chapterIndex)
        assertEquals("Ch 3", merged[2].title)
    }

    @Test
    fun `translateDescriptionParts skips punctuation lines and preserves double newlines`() = runBlocking {
        val called = mutableListOf<String>()
        val outcome = translateDescriptionParts(
            parts = listOf("第一段", "……", "第三段"),
            sourceLang = SourceLanguage.ZH,
            targetTag = "vi",
        ) { part ->
            called += part
            "Dịch $part"
        }
        assertEquals(listOf("第一段", "第三段"), called)
        assertTrue(outcome.complete)
        assertEquals("Dịch 第一段\n\n……\n\nDịch 第三段", outcome.text)
    }

    @Test
    fun `translateDescriptionParts isolates per-paragraph errors and timeouts without dropping others`() = runBlocking {
        val outcome = translateDescriptionParts(
            parts = listOf("第一段", "第二段", "第三段"),
            sourceLang = SourceLanguage.ZH,
            targetTag = "vi",
        ) { part ->
            when (part) {
                "第一段" -> "Đoạn 1"
                "第二段" -> withTimeout(10L) {
                    delay(100L)
                    "unreachable"
                }
                else -> error("model error")
            }
        }
        assertFalse(outcome.complete)
        assertEquals("Đoạn 1\n\n第二段\n\n第三段", outcome.text)
    }

    @Test
    fun `translateDescriptionParts returns null when all translatable lines fail and rethrows cancellation`() = runBlocking {
        val allFailed = translateDescriptionParts(
            parts = listOf("……", "第一段"),
            sourceLang = SourceLanguage.ZH,
            targetTag = "vi",
        ) { _ ->
            error("boom")
        }
        assertNull(allFailed.text)
        assertFalse(allFailed.complete)

        var cancelled = false
        try {
            translateDescriptionParts(
                parts = listOf("第一段"),
                sourceLang = SourceLanguage.ZH,
                targetTag = "vi",
            ) { _ ->
                throw CancellationException("caller cancelled")
            }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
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
