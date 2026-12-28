package com.chmouel.liseur.mymlkit

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.mymoxhimt.MoxhiModelSet
import com.chmouel.liseur.mymoxhimt.MoxhiTerm
import com.chmouel.liseur.mymoxhimt.pageTranslationSettingsSnapshot
import com.chmouel.liseur.mypretranslate.preTranslateIdentityKey
import com.chmouel.liseur.translate.MlKitEngine
import com.chmouel.liseur.translate.MlKitTranslationService
import com.chmouel.liseur.translate.MlKitTranslator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class MlKitForkOptionsTest {

    private class FakeMlKitEngine(
        private val answers: Map<String, String> = emptyMap(),
        private val downloaded: Set<String> = setOf("vi", "zh", "en", "ja"),
    ) : MlKitEngine {
        var translateCalls = 0
        val openedPairs = mutableListOf<Pair<String, String>>()
        override fun languages() = setOf("vi", "zh", "en", "ja")
        override suspend fun downloaded() = downloaded
        override suspend fun download(code: String, wifiOnly: Boolean) = Unit
        override suspend fun delete(code: String) = Unit
        override fun open(source: String, target: String): MlKitTranslator {
            openedPairs.add(source to target)
            return object : MlKitTranslator {
                override suspend fun translate(text: String): String {
                    translateCalls++
                    return answers[text] ?: "[$source>$target] $text"
                }

                override fun close() = Unit
            }
        }
    }

    private fun cleanPrefs(context: Application): MlKitForkPreferences {
        val prefs = MlKitForkPreferences(context)
        prefs.setBilingual(false)
        prefs.setItalicDialogue(false)
        prefs.setPolish(false)
        prefs.setScriptGuard(false)
        return prefs
    }

    @Test
    fun `preferences share state and separate display from model revisions`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val a = cleanPrefs(context)
        val b = MlKitForkPreferences(context)

        val d0 = a.displayRevision.value
        val m0 = a.modelRevision.value
        a.setBilingual(!a.bilingual.value)
        assertEquals(a.bilingual.value, b.bilingual.value)
        assertEquals(d0 + 1, b.displayRevision.value)
        assertEquals(m0, b.modelRevision.value)

        val d1 = a.displayRevision.value
        val m1 = a.modelRevision.value
        a.setItalicDialogue(!a.italicDialogue.value)
        assertEquals(d1 + 1, b.displayRevision.value)
        assertEquals(m1, b.modelRevision.value)

        val d2 = a.displayRevision.value
        val m2 = a.modelRevision.value
        a.setPolish(true)
        a.setScriptGuard(true)
        assertTrue(b.polish.value)
        assertTrue(b.scriptGuard.value)
        assertEquals(m2 + 2, b.modelRevision.value)
        assertEquals(d2, b.displayRevision.value)

        val term = MoxhiTerm("tên này", "this name", "this guy")
        val m3 = a.modelRevision.value
        a.addTerm(term)
        assertEquals(m3 + 1, b.modelRevision.value)
        assertTrue(term in b.terms.value)

        a.removeTerm(term)
        assertFalse(term in b.terms.value)
        cleanPrefs(context)
    }

    @Test
    fun `script guard is off by default and skips mismatched text only when enabled`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val engine = FakeMlKitEngine()
        val prefs = cleanPrefs(context)
        val service = MlKitTranslationService(engine, onWifi = { true }, preferences = prefs)

        assertEquals("[zh>en] Hello world", service.translate("Hello world", "zh", "en"))
        assertEquals(1, engine.translateCalls)

        prefs.setScriptGuard(true)
        assertEquals("Hello world", service.translate("Hello world", "zh", "en"))
        assertEquals("你好世界", service.translate("你好世界", "vi", "en"))
        assertEquals(1, engine.translateCalls)
        prefs.setScriptGuard(false)
    }

    @Test
    fun `polish is off by default, glossary still applies, and learnTerm uses chosen codes`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val engine = FakeMlKitEngine(
            answers = mapOf(
                "tên này" to "this name",
                "tên này rất kỳ quặc." to "\"this name\" is weird",
                "先生" to "giáo viên Nhật",
            ),
        )
        val prefs = cleanPrefs(context)
        val service = MlKitTranslationService(engine, onWifi = { true }, preferences = prefs)
        val termVi = MoxhiTerm("tên này", "this name", "this guy")
        val termJa = MoxhiTerm("先生", "giáo viên Nhật", "sensei")

        try {
            assertEquals(null, service.model(AppSettings()))
            assertTrue(service.learnTerm("tên này", "this guy", "vi", "en"))
            assertTrue("vi" to "en" in engine.openedPairs)
            assertTrue(service.learnTerm("先生", "sensei", "ja", "vi"))
            assertTrue("ja" to "vi" in engine.openedPairs)
            assertFalse(service.learnTerm("先生", "x", "ja", "ja"))
            assertFalse(service.learnTerm("先生", "x", "zh", "zh-Hant"))

            val revAfter = prefs.termsRevision.value
            assertEquals("gl$revAfter", service.model(AppSettings()))

            // Polish off: straight quotes and missing final dot stay untouched, glossary still swaps.
            assertEquals(
                "\"this guy\" is weird",
                service.translate("tên này rất kỳ quặc.", "vi", "en"),
            )

            prefs.setPolish(true)
            assertEquals("gl$revAfter-pol", service.model(AppSettings()))
            assertEquals(
                "“this guy” is weird.",
                service.translate("tên này rất kỳ quặc.", "vi", "en"),
            )

            prefs.setScriptGuard(true)
            assertEquals("gl$revAfter-pol-sg", service.model(AppSettings()))
        } finally {
            prefs.removeTerm(termVi)
            prefs.removeTerm(termJa)
            cleanPrefs(context)
        }
    }

    @Test
    fun `preTranslateIdentityKey ignores mlKitDisplayRevision but reacts to mlKitModelRevision`() {
        val base = pageTranslationSettingsSnapshot(
            app = AppSettings(),
            bilingual = false,
            italicDialogue = false,
            modelChoice = MoxhiModelSet.MOXHI60,
            contextWindow = false,
            termsRevision = 0,
            textFixRevision = 0,
            cacheClearRevision = 0,
            mlKitDisplayRevision = 1,
            mlKitModelRevision = 1,
        )
        assertEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(base.copy(mlKitDisplayRevision = 2)))
        assertNotEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(base.copy(mlKitModelRevision = 2)))
    }
}
