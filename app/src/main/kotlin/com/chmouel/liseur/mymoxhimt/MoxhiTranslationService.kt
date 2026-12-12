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
import kotlinx.coroutines.withContext

/**
 * The fork's on-device translator: Chinese (simplified) to Vietnamese with
 * the downloaded MoxhiMT ONNX model. Nothing leaves the phone; until the
 * model is downloaded it reports the pair as needing a download, which
 * the translation sheet turns into a download button.
 */
internal class MoxhiTranslationService(
    context: Context,
    private val store: MoxhiModelStore = MoxhiModelStore(context),
    val preferences: MoxhiPreferences = MoxhiPreferences(context),
) : TranslationService {
    override val id = ID
    override val label = R.string.moxhi_label
    override val summary = R.string.moxhi_summary
    override val icon = Icons.Outlined.Translate
    override val detectsLanguage = false

    private val downloadedState = MutableStateFlow(store.isDownloaded())
    override val configured: Flow<Boolean> get() = downloadedState

    /** Whether the sheet shows the original above the translation (see the fork hook there). */
    val bilingual: StateFlow<Boolean> get() = preferences.bilingual

    /** Whether translated pages wrap quoted dialogue in real italics (see the fork hook there). */
    val italicDialogue: StateFlow<Boolean> get() = preferences.italicDialogue

    override suspend fun refresh() {
        downloadedState.value = store.isDownloaded()
    }

    override fun destination(s: AppSettings): String? = null

    override fun owner(s: AppSettings): String? = null

    // The downloaded model's own fingerprint, plus the decoding methods:
    // a newer model from the repo, or a decoding change, gets a new
    // identity, so its sentences are not served from the old cache.
    override fun model(s: AppSettings): String? =
        store.storedVersion(entry("encoder_model.onnx"))?.sha256?.take(12)?.let { "$it-beam${MoxhiOnnxTranslator.BEAM_WIDTH}" }

    override suspend fun targets(source: String?): Map<String, PairState>? {
        if (source != null && !TranslationLanguages.same(source, SOURCE)) return emptyMap()
        val state = if (store.isDownloaded()) PairState.Ready else PairState.NeedsDownload
        return mapOf(TARGET to state)
    }

    override suspend fun sources(): Set<String>? = setOf(SOURCE)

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
        if (!store.isDownloaded()) throw TranslationError.NotDownloaded()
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

    /** Downloads whatever the repo has that this phone has not, then refreshes [configured]. */
    suspend fun downloadModel(onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit) {
        store.downloadMissing { _, downloaded, total -> onProgress(downloaded, total) }
        refresh()
    }

    /** Whether the repo's model has moved on since the download on this phone. */
    suspend fun updateAvailable(): Boolean {
        if (!store.isDownloaded()) return false
        return MoxhiModelFiles.FP32.any { store.needsDownload(it) }
    }

    fun deleteModel() {
        synchronized(this) {
            heldTranslator?.close()
            heldTranslator = null
            heldVersion = null
        }
        store.deleteAll()
        downloadedState.value = false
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

    /** The running model, reopened when the downloaded files were replaced underneath it. */
    @Synchronized
    private fun translator(): MoxhiOnnxTranslator {
        val encoder = entry("encoder_model.onnx")
        val version = store.storedVersion(encoder)?.sha256
        heldTranslator?.takeIf { heldVersion == version }?.let { return it }
        heldTranslator?.close()
        val tokenizer = MoxhiTokenizer.fromTokenizerJson(store.file(entry("tokenizer.json")).readText())
        val config = MoxhiConfig.fromJson(store.file(entry("config.json")).readText())
        val created = MoxhiOnnxTranslator.open(
            encoderFile = store.file(encoder),
            decoderFile = store.file(entry("decoder_model_merged.onnx")),
            tokenizer = tokenizer,
            config = config,
        )
        heldTranslator = created
        heldVersion = version
        return created
    }

    companion object {
        const val ID = "moxhimt"
        const val SOURCE = "zh-Hans"
        const val TARGET = "vi"

        private fun entry(fileName: String): MoxhiModelFile =
            MoxhiModelFiles.FP32.first { it.fileName == fileName }
    }
}
