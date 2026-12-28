package com.chmouel.liseur.myqt

import android.content.Context
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.runtime.Composable
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.mymoxhimt.MoxhiTextConverter
import com.chmouel.liseur.mymoxhimt.SourceScriptGuard
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.TranslationError
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.TranslationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

/**
 * On-device Chinese (Simplified & Traditional) to Vietnamese Quick Translator
 * powered by a memory-mapped `QTDB` binary dictionary. Works 100% offline in
 * both `play` and `foss` flavors with zero network or proprietary SDKs.
 */
internal class QtTranslationService(
    context: Context,
    val preferences: QtPreferences = QtPreferences(context),
) : TranslationService {
    override val id = ID
    override val label = R.string.myqt_label
    override val summary = R.string.myqt_summary
    override val icon = Icons.Outlined.Translate
    override val detectsLanguage = false
    override val configured: Flow<Boolean> = flowOf(true)

    private val appContext = context.applicationContext
    val store = QtDictStore(appContext)
    private val engineLock = Any()

    @Volatile
    private var cachedEngine: Pair<Int, QtEngine>? = null

    private val t2sConverter: MoxhiTextConverter? by lazy {
        runCatching {
            val mapText = appContext.assets.open(TRAD_SIMP_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            MoxhiTextConverter(MoxhiTextConverter.parseMap(mapText))
        }.getOrNull()
    }

    val bilingual: StateFlow<Boolean> get() = preferences.bilingual
    val italicDialogue: StateFlow<Boolean> get() = preferences.italicDialogue

    override fun destination(s: AppSettings): String? = null

    override fun owner(s: AppSettings): String? = null

    override fun model(s: AppSettings): String {
        val fp = store.meta.fingerprint.ifBlank { "base" }
        val mode = preferences.mode.value.name
        val style = preferences.style.value.name
        val ext = if (preferences.useExtendedNames.value) 1 else 0
        val drop = if (preferences.dropParticles.value) 1 else 0
        val ov = preferences.overrideRevision.value
        return "v2-$fp-$mode-$style-ext$ext-dp$drop-ov$ov"
    }

    override suspend fun targets(source: String?): Map<String, PairState> {
        if (source != null && !TranslationLanguages.same(source, SOURCE)) return emptyMap()
        return mapOf(TARGET to PairState.Ready)
    }

    override suspend fun sources(): Set<String> = setOf(SOURCE)

    override suspend fun translate(
        passage: String,
        source: String?,
        target: String,
        context: String?,
        book: String?,
    ): String {
        if (source != null && !TranslationLanguages.same(source, SOURCE)) {
            throw TranslationError.Unsupported()
        }
        if (!TranslationLanguages.same(target, TARGET)) {
            throw TranslationError.Unsupported()
        }
        if (!SourceScriptGuard.matchesSourceScript(SOURCE, passage)) return passage
        return try {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val simplified = t2sConverter?.convertText(passage) ?: passage
                currentCoroutineContext().ensureActive()
                val output = engine().translate(simplified, preferences.options())
                // Particle-only input ("的" / "了" / "着") can vanish under dropParticles;
                // report it as Empty like MoxhiMT instead of handing back "".
                if (simplified.isNotBlank() && output.isBlank()) throw TranslationError.Empty()
                output
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: TranslationError) {
            throw error
        } catch (error: Throwable) {
            throw TranslationError.Failed("myqt ${error.javaClass.simpleName}")
        }
    }

    suspend fun importOverride(kind: QtOverrideKind, uri: Uri): Int = withContext(Dispatchers.IO) {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: error("Unable to open selected file")
        val count = input.use { stream -> store.importOverride(kind, stream) }
        preferences.bumpOverrideRevision()
        count
    }

    suspend fun clearOverride(kind: QtOverrideKind) = withContext(Dispatchers.IO) {
        store.clearOverride(kind)
        preferences.bumpOverrideRevision()
    }

    @Composable
    override fun SettingsRows(onManageServices: () -> Unit, onOpenPage: () -> Unit) {
        QtSettingsRows(this)
    }

    private fun engine(): QtEngine {
        val rev = preferences.overrideRevision.value
        cachedEngine?.let { (cachedRev, instance) ->
            if (cachedRev == rev) return instance
        }
        synchronized(engineLock) {
            val currentRev = preferences.overrideRevision.value
            cachedEngine?.let { (cachedRev, instance) ->
                if (cachedRev == currentRev) return instance
            }
            val dict = store.openBaseDict()
            val overrides = store.loadOverrides()
            val created = QtEngine(QtCompositeSource(dict, overrides))
            cachedEngine = currentRev to created
            return created
        }
    }

    companion object {
        const val ID = "myqt"
        private const val SOURCE = "zh"
        private const val TARGET = "vi"
        private const val TRAD_SIMP_ASSET = "mymoxhimt/trad_simp.txt"
    }
}
