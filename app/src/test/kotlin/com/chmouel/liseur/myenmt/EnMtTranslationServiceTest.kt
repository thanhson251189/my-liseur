package com.chmouel.liseur.myenmt

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.mymoxhimt.MoxhiModelSet
import com.chmouel.liseur.mymoxhimt.MoxhiModelStore
import com.chmouel.liseur.mymoxhimt.MoxhiTerm
import com.chmouel.liseur.mymoxhimt.pageTranslationSettingsSnapshot
import com.chmouel.liseur.mypretranslate.preTranslateIdentityKey
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.TranslationError
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class EnMtTranslationServiceTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun fakeDownloaded(pair: EnMtPair): MoxhiModelStore {
        val dir = temp.newFolder(pair.folder)
        val files = EnMtModelFiles.filesFor(pair).map { it.copy(size = 2L) }
        files.forEach { file ->
            File(dir, file.fileName).writeBytes(byteArrayOf(1, 2))
            File(dir, "${file.fileName}.meta").writeText("size=2\nsha256=${file.sha256}\n")
        }
        return MoxhiModelStore(root = dir, repo = pair.repo, files = files)
    }

    private fun fakeMissing(pair: EnMtPair): MoxhiModelStore {
        val dir = temp.newFolder("missing-${pair.folder}")
        return MoxhiModelStore(root = dir, repo = pair.repo, files = EnMtModelFiles.filesFor(pair))
    }

    @Test
    fun `sources and targets reflect per-pair download state`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val service = EnMtTranslationService(
            context = context,
            stores = mapOf(
                EnMtPair.ZH_EN to fakeDownloaded(EnMtPair.ZH_EN),
                EnMtPair.VI_EN to fakeMissing(EnMtPair.VI_EN),
            ),
        )
        assertEquals(setOf("zh", "vi"), service.sources())
        assertTrue(service.configured.first())
        assertEquals(mapOf("en" to PairState.Ready), service.targets("zh"))
        assertEquals(mapOf("en" to PairState.Ready), service.targets("zh-Hant"))
        assertEquals(mapOf("en" to PairState.NeedsDownload), service.targets("vi"))
        assertEquals(mapOf("en" to PairState.NeedsDownload), service.targets("vi-VN"))
        assertEquals(emptyMap<String, PairState>(), service.targets("fr"))
        assertEquals(mapOf("en" to PairState.Ready), service.targets(null))
    }

    @Test
    fun `configured is false when no pair is downloaded`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val service = EnMtTranslationService(
            context = context,
            stores = mapOf(
                EnMtPair.ZH_EN to fakeMissing(EnMtPair.ZH_EN),
                EnMtPair.VI_EN to fakeMissing(EnMtPair.VI_EN),
            ),
        )
        assertFalse(service.configured.first())
        assertEquals(mapOf("en" to PairState.NeedsDownload), service.targets(null))
    }

    @Test
    fun `preferences share state and separate display from model revisions`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val a = EnMtPreferences(context)
        val b = EnMtPreferences(context)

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
        a.setContextWindow(!a.contextWindow.value)
        assertEquals(d2 + 1, b.displayRevision.value)
        assertEquals(m2 + 1, b.modelRevision.value)

        val dSplit = a.displayRevision.value
        val mSplit = a.modelRevision.value
        a.setSplitLongChinese(!a.splitLongChinese.value)
        assertEquals(a.splitLongChinese.value, b.splitLongChinese.value)
        assertEquals(dSplit + 1, b.displayRevision.value)
        assertEquals(mSplit + 1, b.modelRevision.value)
        a.setSplitLongChinese(false)

        val term = MoxhiTerm("剑冢", "sword grave", "Sword Tomb")
        val m3 = a.modelRevision.value
        a.addTerm(term)
        assertEquals(m3 + 1, b.modelRevision.value)
        assertTrue(term in b.terms.value)
        a.removeTerm(term)
        assertFalse(term in b.terms.value)
    }

    @Test
    fun `preTranslateIdentityKey ignores enMtDisplayRevision but reacts to enMtModelRevision`() {
        val app = AppSettings()
        val base = pageTranslationSettingsSnapshot(
            app = app,
            bilingual = true,
            italicDialogue = false,
            modelChoice = MoxhiModelSet.MOXHI60,
            contextWindow = false,
            termsRevision = 0,
            textFixRevision = 0,
            cacheClearRevision = 0,
            enMtDisplayRevision = 1,
            enMtModelRevision = 1,
        )
        val displayOnly = base.copy(enMtDisplayRevision = 2)
        val modelChanged = base.copy(enMtModelRevision = 2)
        assertEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(displayOnly))
        assertNotEquals(preTranslateIdentityKey(base), preTranslateIdentityKey(modelChanged))
    }

    @Test
    fun `translate returns mismatched-script passages verbatim without invoking ONNX`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val service = EnMtTranslationService(
            context = context,
            stores = mapOf(
                EnMtPair.ZH_EN to fakeDownloaded(EnMtPair.ZH_EN),
                EnMtPair.VI_EN to fakeDownloaded(EnMtPair.VI_EN),
            ),
        )
        assertEquals("Hello world", service.translate("Hello world", "zh", "en", null, null))
        assertEquals("Xin chào", service.translate("Xin chào", "zh", "en", null, null))
        assertEquals("你好世界", service.translate("你好世界", "vi", "en", null, null))
        val english = "He opened the door and walked inside."
        assertEquals(english, service.translate(english, "vi", "en", null, null))
    }

    @Test(expected = TranslationError.NotDownloaded::class)
    fun `translate still reports NotDownloaded for missing model even when script mismatches`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val service = EnMtTranslationService(
            context = context,
            stores = mapOf(
                EnMtPair.ZH_EN to fakeMissing(EnMtPair.ZH_EN),
                EnMtPair.VI_EN to fakeMissing(EnMtPair.VI_EN),
            ),
        )
        service.translate("Hello world", "zh", "en", null, null)
    }

    @Test
    fun `model caches encoder shas and updates on refresh and deleteModel`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val zhStore = fakeDownloaded(EnMtPair.ZH_EN)
        val viStore = fakeDownloaded(EnMtPair.VI_EN)
        val service = EnMtTranslationService(
            context = context,
            stores = mapOf(
                EnMtPair.ZH_EN to zhStore,
                EnMtPair.VI_EN to viStore,
            ),
        )
        val settings = AppSettings()
        val both = service.model(settings)
        assertTrue(both != null && both.contains("zh:") && both.contains("vi:"))

        service.deleteModel(EnMtPair.VI_EN)
        val zhOnly = service.model(settings)
        assertTrue(zhOnly != null && zhOnly.contains("zh:") && !zhOnly.contains("vi:"))

        zhStore.deleteAll()
        // Cached until refresh() runs off the main thread.
        assertEquals(zhOnly, service.model(settings))
        service.refresh()
        assertEquals(null, service.model(settings))
    }

    @Test
    fun `model includes split flag and excludes partially downloaded pairs`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val zhStore = fakeDownloaded(EnMtPair.ZH_EN)
        val viStore = fakeDownloaded(EnMtPair.VI_EN)
        // Simulate an upgraded install missing the new decoder file while encoder+meta still exist.
        File(viStore.file(EnMtModelFiles.decoderOf(EnMtPair.VI_EN)).parentFile, EnMtModelFiles.decoderOf(EnMtPair.VI_EN).fileName).delete()

        val prefs = EnMtPreferences(context)
        val prevSplit = prefs.splitLongChinese.value
        try {
            prefs.setSplitLongChinese(true)
            val service = EnMtTranslationService(
                context = context,
                preferences = prefs,
                stores = mapOf(
                    EnMtPair.ZH_EN to zhStore,
                    EnMtPair.VI_EN to viStore,
                ),
            )
            val key = service.model(AppSettings())
            assertTrue(key != null && key.contains("zh:") && !key.contains("vi:") && key.contains("-sp1"))
        } finally {
            prefs.setSplitLongChinese(prevSplit)
        }
    }

    @Test
    fun `normalizeGlossaryTerms simplifies traditional Chinese sources for ZH_EN only`() {
        val trad = MoxhiTerm("劍塚", "sword grave", "Sword Tomb")
        val normalizedZh = EnMtTranslationService.normalizeTermsForPair(
            EnMtPair.ZH_EN,
            listOf(trad),
        ) { it.replace('劍', '剑').replace('塚', '冢') }
        assertEquals("剑冢", normalizedZh.single().source)

        val normalizedVi = EnMtTranslationService.normalizeTermsForPair(
            EnMtPair.VI_EN,
            listOf(trad),
        ) { it.replace('劍', '剑').replace('塚', '冢') }
        assertEquals("劍塚", normalizedVi.single().source)
    }
}
