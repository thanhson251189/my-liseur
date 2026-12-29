package com.chmouel.liseur.mymoxhimt

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.data.settings.AppSettings
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class MoxhiTranslationServiceTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun fakeDownloaded(set: MoxhiModelSet): MoxhiModelStore {
        val dir = temp.newFolder(set.folder)
        val files = MoxhiModelFiles.filesFor(set).map { it.copy(size = 2L) }
        files.forEach { file ->
            val target = File(dir, file.fileName)
            target.parentFile?.mkdirs()
            target.writeBytes(byteArrayOf(1, 2))
            File(target.parentFile, "${target.name}.meta").writeText("size=2\nsha256=${file.sha256}\n")
        }
        return MoxhiModelStore(root = dir, repo = set.repo, files = files)
    }

    private fun fakeMissing(set: MoxhiModelSet): MoxhiModelStore {
        val dir = temp.newFolder("missing-${set.folder}")
        return MoxhiModelStore(root = dir, repo = set.repo, files = MoxhiModelFiles.filesFor(set))
    }

    @Test
    fun `model caches encoder shas and updates on refresh and deleteModel`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val selectedSet = MoxhiPreferences(context).modelChoice.value
        val selectedStore = fakeDownloaded(selectedSet)
        val stores = MoxhiModelSet.entries.associateWith { set ->
            if (set == selectedSet) selectedStore else fakeMissing(set)
        }
        val service = MoxhiTranslationService(context = context, stores = stores)
        val settings = AppSettings()

        val initial = service.model(settings)
        assertNotNull(initial)
        assertTrue(initial!!.contains(selectedSet.name))

        // Cached value stays until refresh() or deleteModel() updates cachedEncoderShas off main.
        selectedStore.deleteAll()
        assertEquals(initial, service.model(settings))
        service.refresh()
        assertNull(service.model(settings))

        // Restore files, refresh, then delete via service.deleteModel.
        val files = MoxhiModelFiles.filesFor(selectedSet).map { it.copy(size = 2L) }
        files.forEach { file ->
            val target = selectedStore.file(file)
            target.parentFile?.mkdirs()
            target.writeBytes(byteArrayOf(1, 2))
            File(target.parentFile, "${target.name}.meta")
                .writeText("size=2\nsha256=${file.sha256}\n")
        }
        service.refresh()
        assertEquals(initial, service.model(settings))

        service.deleteModel(selectedSet)
        assertNull(service.model(settings))
    }

    @Test
    fun `traditional glossary terms match simplified passages after simplification`() {
        val converter = MoxhiTextConverter(mapOf('劍' to '剑', '塚' to '冢'))
        val term = MoxhiTerm("劍塚", "mộ kiếm", "Kiếm Trủng")
        val simplified = converter.convertText("他走进了劍塚。")
        val normalized = listOf(term.copy(source = converter.convertText(term.source)))
        assertEquals("Hắn đi vào Kiếm Trủng.", MoxhiGlossary.apply(simplified, "Hắn đi vào mộ kiếm.", normalized))
    }
}
