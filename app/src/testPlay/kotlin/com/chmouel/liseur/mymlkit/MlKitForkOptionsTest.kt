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
        private val downloaded: Set<String> = setOf("vi", "zh", "en"),
    ) : MlKitEngine {
        var translateCalls = 0
        override fun languages() = setOf("vi", "zh", "en")
        override suspend fun downloaded() = downloaded
        override suspend fun download(code: String, wifiOnly: Boolean) = Unit
        override suspend fun delete(code: String) = Unit
        override fun open(source: String, target: String) = object : MlKitTranslator {
            override suspend fun translate(text: String): String {
                translateCalls++
                return answers[text] ?: "[$source>$target] $text"
            }

            override fun close() = Unit
        }
    }

    @Test
    fun `preferences share state and separate display from model revisions`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val a = MlKitForkPreferences(context)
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

        val term = MoxhiTerm("tên này", "this name", "this guy")
        val m2 = a.modelRevision.value
        a.addTerm(term)
        assertEquals(m2 + 1, b.modelRevision.value)
        assertTrue(term in b.terms.value)
        a.removeTerm(term)
        assertFalse(term in b.terms.value)
    }

    @Test
    fun `script guard skips mismatched text without invoking ML Kit engine`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val engine = FakeMlKitEngine()
        val prefs = MlKitForkPreferences(context)
        val service = MlKitTranslationService(engine, onWifi = { true }, preferences = prefs)

        assertEquals("Hello world", service.translate("Hello world", "zh", "en"))
        assertEquals("你好世界", service.translate("你好世界", "vi", "en"))
        val english = "He opened the door and walked inside."
        assertEquals(english, service.translate(english, "vi", "en"))
        assertEquals(0, engine.translateCalls)
    }

    @Test
    fun `polish, glossary and learnTerm apply cleanly and update model fingerprint`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val engine = FakeMlKitEngine(
            answers = mapOf(
                "tên này" to "this name",
                "tên này rất kỳ quặc." to "\"this name\" is weird",
            ),
        )
        val prefs = MlKitForkPreferences(context)
        val service = MlKitTranslationService(engine, onWifi = { true }, preferences = prefs)
        val revBefore = prefs.termsRevision.value

        assertTrue(service.learnTerm("tên này", "this guy", "en"))
        val revAfter = prefs.termsRevision.value
        assertEquals(revBefore + 1, revAfter)
        assertEquals("gl$revAfter", service.model(AppSettings()))

        val translated = service.translate("tên này rất kỳ quặc.", "vi", "en")
        assertEquals("“this guy” is weird.", translated)
        // Clean up shared singleton state for test isolation.
        prefs.removeTerm(MoxhiTerm("tên này", "this name", "this guy"))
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
