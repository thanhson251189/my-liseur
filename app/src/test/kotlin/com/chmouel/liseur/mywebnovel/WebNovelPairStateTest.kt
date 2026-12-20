package com.chmouel.liseur.mywebnovel

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.TranslationService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class WebNovelPairStateTest {

    private fun service(targets: suspend (String?) -> Map<String, PairState>?) = object : TranslationService {
        override val id = "fake"
        override val label = 0
        override val summary = 0
        override val icon: ImageVector = Icons.Filled.Add
        override val configured: Flow<Boolean> = flowOf(true)
        override val detectsLanguage: Boolean = false
        override fun destination(s: AppSettings): String? = null
        override fun owner(s: AppSettings): String? = null
        @Composable
        override fun SettingsRows(onManageServices: () -> Unit, onOpenPage: () -> Unit) = Unit
        override suspend fun targets(source: String?): Map<String, PairState>? = targets(source)
        override suspend fun sources(): Set<String>? = null
        override suspend fun translate(passage: String, source: String?, target: String, context: String?, book: String?): String =
            passage
    }

    @Test
    fun `a service that takes any language is ready`() = runBlocking {
        assertEquals(PairState.Ready, resolvePairState(service { null }, "zh-Hans", "vi"))
    }

    @Test
    fun `an exact target match keeps its state and an unknown target is unsupported`() = runBlocking {
        val svc = service { source ->
            if (source == "zh-Hans") mapOf("en" to PairState.Ready, "vi" to PairState.NeedsDownload) else null
        }
        assertEquals(PairState.NeedsDownload, resolvePairState(svc, "zh-Hans", "vi"))
        assertEquals(PairState.Unsupported, resolvePairState(svc, "zh-Hans", "fr"))
    }

    @Test
    fun `a source tag falls back to its base language when the full tag fails`() = runBlocking {
        val calls = mutableListOf<String?>()
        val svc = service { source ->
            calls += source
            if (source == "zh") mapOf("zh" to PairState.Ready) else error("no list for $source")
        }
        assertEquals(PairState.Ready, resolvePairState(svc, "zh-Hans-CN", "zh"))
        assertEquals(listOf("zh-Hans-CN", "zh"), calls)
    }

    @Test
    fun `targets match through shared language aliases`() = runBlocking {
        val svc = service { mapOf("nb" to PairState.Ready) }
        assertEquals(PairState.Ready, resolvePairState(svc, "en", "no"))
    }

    @Test
    fun `a service that cannot list targets is treated as ready`() = runBlocking {
        val svc = service { error("boom") }
        assertEquals(PairState.Ready, resolvePairState(svc, "zh", "vi"))
    }
}
