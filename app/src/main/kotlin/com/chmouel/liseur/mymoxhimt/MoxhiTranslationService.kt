package com.chmouel.liseur.mymoxhimt

import ai.onnxruntime.OrtException
import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.runtime.Composable
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.TranslationError
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.TranslationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/**
 * The fork's on-device translator: Chinese (simplified) to Vietnamese with
 * a downloaded MoxhiMT ONNX model. Nothing leaves the phone; until the
 * chosen model set is downloaded it reports the pair as needing a
 * download, which the translation sheet turns into a download button.
 *
 * Three model sets exist (see [MoxhiModelSet]) and [MoxhiPreferences]
 * picks which one runs; all can live on the phone side by side.
 */
internal class MoxhiTranslationService(
    context: Context,
    val preferences: MoxhiPreferences = MoxhiPreferences(context),
) : TranslationService {
    override val id = ID
    override val label = R.string.moxhi_label
    override val summary = R.string.moxhi_summary
    override val icon = Icons.Outlined.Translate
    override val detectsLanguage = false

    private val stores = MoxhiModelSet.entries.associateWith {
        MoxhiModelStore(context, it)
    }

    /** Bumped whenever a download/delete may have changed what is on disk. */
    private val diskTick = MutableStateFlow(0)

    /** The set this phone translates with right now. */
    val selected: StateFlow<MoxhiModelSet> get() = preferences.modelChoice
    /** Whether the sheet shows the original above the translation (see the fork hook there). */
    val bilingual: StateFlow<Boolean> get() = preferences.bilingual

    /** Whether translated pages wrap quoted dialogue in real italics (see the fork hook there). */
    val italicDialogue: StateFlow<Boolean> get() = preferences.italicDialogue

    override val configured: Flow<Boolean> =
        combine(selected, diskTick) { set, _ -> stores.getValue(set).isDownloaded() }
            .distinctUntilChanged()

    fun storeFor(set: MoxhiModelSet): MoxhiModelStore = stores.getValue(set)

    override suspend fun refresh() {
        diskTick.value = diskTick.value + 1
    }

    override fun destination(s: AppSettings): String? = null

    override fun owner(s: AppSettings): String? = null

    // The running set's own fingerprint, plus the decoding methods: a
    // newer model, a different set, or a decoding change gets a new
    // identity, so sentences are not served from the old cache.
    override fun model(s: AppSettings): String? {
        val set = selected.value
        val suffix = if (set.gen > 1) "-g${set.gen}" else ""
        return stores.getValue(set).storedVersion(MoxhiModelFiles.encoderOf(set))
            ?.sha256?.take(12)
            ?.let { "$it-${set.name}-beam${set.beamWidth}$suffix" }
    }

    override suspend fun targets(source: String?): Map<String, PairState>? {
        if (source != null && !TranslationLanguages.same(source, SOURCE)) return emptyMap()
        val state = if (stores.getValue(selected.value).isDownloaded()) PairState.Ready else PairState.NeedsDownload
        return mapOf(TARGET to state)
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
        if (!TranslationLanguages.same(target, TARGET)) throw TranslationError.Unsupported()
        if (!stores.getValue(selected.value).isDownloaded()) throw TranslationError.NotDownloaded()
        val output = try {
            withContext(Dispatchers.IO) { translator().translate(passage) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: OrtException) {
            // The message names only the failure class: never the passage.
            throw TranslationError.Failed("moxhi ${error.javaClass.simpleName}")
        }
        return output.trim().ifEmpty { throw TranslationError.Empty() }
    }

    override suspend fun hasDownloads(): Boolean = true

    /** Downloads whatever the chosen set's repo has that this phone lacks, then refreshes [configured]. */
    suspend fun downloadModel(onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit) {
        stores.getValue(selected.value).downloadMissing { _, downloaded, total -> onProgress(downloaded, total) }
        refresh()
    }

    /** Whether the chosen set's repo has moved on since the download on this phone. */
    suspend fun updateAvailable(): Boolean {
        val store = stores.getValue(selected.value)
        if (!store.isDownloaded()) return false
        return MoxhiModelFiles.filesFor(selected.value).any { store.needsDownload(it) }
    }

    fun deleteModel() {
        synchronized(this) {
            heldTranslator?.close()
            heldTranslator = null
            heldVersion = null
        }
        stores.getValue(selected.value).deleteAll()
        diskTick.value = diskTick.value + 1
    }

    @Composable
    override fun SettingsRows(onManageServices: () -> Unit, onOpenPage: () -> Unit) {
        MoxhiSettingsRows(this)
    }

    @Composable
    override fun Downloads(source: String?, target: String, onReady: () -> Unit, onDismiss: () -> Unit) {
        MoxhiDownloadDialog(this, onReady, onDismiss)
    }

    private var heldTranslator: MoxhiOnnxTranslator? = null
    private var heldVersion: String? = null

    /** The running model, reopened when the choice or the downloaded files changed. */
    @Synchronized
    private fun translator(): MoxhiOnnxTranslator {
        val set = selected.value
        val store = stores.getValue(set)
        val encoder = MoxhiModelFiles.encoderOf(set)
        val version = "${set.name}:" + store.storedVersion(encoder)?.sha256
        heldTranslator?.takeIf { heldVersion == version }?.let { return it }
        heldTranslator?.close()
        val tokenizer = MoxhiTokenizer.fromTokenizerJson(store.file(MoxhiModelFiles.tokenizerOf(set)).readText())
        val config = MoxhiConfig.fromJson(store.file(MoxhiModelFiles.configOf(set)).readText())
        // Split exports (HachimiMT-60-QT) trim their output vocabulary and
        // ship the reverse table; merged exports answer with full ids.
        val trimFile = MoxhiModelFiles.trimMetaOf(set)?.let(store::file)?.takeIf { it.isFile }
        val keepIds = trimFile?.let { MoxhiOnnxTranslator.keepIdsFrom(it.readText()) }
        val created = MoxhiOnnxTranslator.open(
            encoderFile = store.file(encoder),
            decoderFile = store.file(MoxhiModelFiles.decoderOf(set)),
            tokenizer = tokenizer,
            config = config,
            keepIds = keepIds,
            beamWidth = set.beamWidth,
        )
        heldTranslator = created
        heldVersion = version
        return created
    }

    companion object {
        const val ID = "moxhimt"
        const val SOURCE = "zh-Hans"
        const val TARGET = "vi"
    }
}
