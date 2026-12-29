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
    fun `displaySessionKey changes with enMt, mlKit, appModelFingerprint, and sourceTagOverride`() {
        val base = displaySessionKey(
            sourceLang = SourceLanguage.OTHER,
            targetPref = "vi",
            zhProvider = "",
            otherProvider = "",
            appTarget = "vi",
            moxhiModel = "MOXHI60",
            moxhiContext = false,
            moxhiTermsRevision = 0,
            cacheEpoch = 0,
            multiline = false,
            text = "Chapitre 1",
        )
        assertTrue(
            base != displaySessionKey(
                sourceLang = SourceLanguage.OTHER,
                targetPref = "vi",
                zhProvider = "",
                otherProvider = "",
                appTarget = "vi",
                moxhiModel = "MOXHI60",
                moxhiContext = false,
                moxhiTermsRevision = 0,
                cacheEpoch = 0,
                multiline = false,
                text = "Chapitre 1",
                enMtModelRevision = 1,
            ),
        )
        assertTrue(
            base != displaySessionKey(
                sourceLang = SourceLanguage.OTHER,
                targetPref = "vi",
                zhProvider = "",
                otherProvider = "",
                appTarget = "vi",
                moxhiModel = "MOXHI60",
                moxhiContext = false,
                moxhiTermsRevision = 0,
                cacheEpoch = 0,
                multiline = false,
                text = "Chapitre 1",
                mlKitModelRevision = 1,
            ),
        )
        assertTrue(
            base != displaySessionKey(
                sourceLang = SourceLanguage.OTHER,
                targetPref = "vi",
                zhProvider = "",
                otherProvider = "",
                appTarget = "vi",
                moxhiModel = "MOXHI60",
                moxhiContext = false,
                moxhiTermsRevision = 0,
                cacheEpoch = 0,
                multiline = false,
                text = "Chapitre 1",
                appModelFingerprint = "gemini-2.5-flash||",
            ),
        )
        val frKey = displaySessionKey(
            sourceLang = SourceLanguage.OTHER,
            targetPref = "vi",
            zhProvider = "",
            otherProvider = "",
            appTarget = "vi",
            moxhiModel = "MOXHI60",
            moxhiContext = false,
            moxhiTermsRevision = 0,
            cacheEpoch = 0,
            multiline = false,
            text = "Chapitre 1",
            sourceTagOverride = "fr",
        )
        val esKey = displaySessionKey(
            sourceLang = SourceLanguage.OTHER,
            targetPref = "vi",
            zhProvider = "",
            otherProvider = "",
            appTarget = "vi",
            moxhiModel = "MOXHI60",
            moxhiContext = false,
            moxhiTermsRevision = 0,
            cacheEpoch = 0,
            multiline = false,
            text = "Chapitre 1",
            sourceTagOverride = "es",
        )
        assertTrue(frKey != esKey && frKey != base)
    }
}
