package com.chmouel.liseur.myhyllm

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.runtime.Composable
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.TranslationError
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.TranslationService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * This fork's second on-device translator: Tencent Hy-MT3 running on the
 * phone through the downloaded llama.cpp engine. Nothing leaves the device;
 * until both downloads are on the phone it reports [PairState.NeedsDownload],
 * which the translation sheet turns into a download button. Unlike MoxhiMT
 * it translates between many language pairs, so it takes any source and
 * offers the target set in [HyLanguages].
 */
internal class HyTranslationService(
    context: Context,
    private val store: HyStore = HyStore(context),
    private val llama: HyLlama = HyLlama(context, store),
    val preferences: HyPreferences = HyPreferences(context),
) : TranslationService {
    override val id = ID
    override val label = R.string.hy_label
    override val summary = R.string.hy_summary
    override val icon = Icons.Outlined.AutoAwesome
    override val detectsLanguage = false

    private val readyState = MutableStateFlow(store.isModelReady())
    override val configured: Flow<Boolean> get() = readyState

    override suspend fun refresh() {
        readyState.value = store.isModelReady()
    }

    // The text stays on the phone, like the device translator: no destination
    // and no owner, so nothing keys a remote account.
    override fun destination(s: AppSettings): String? = null

    override fun owner(s: AppSettings): String? = null

    // The downloaded model's fingerprint, plus the prompt register: switching
    // the xianxia style changes the answers, so it must change the cache key.
    override fun model(s: AppSettings): String? =
        store.modelVersion()?.sha256?.take(12)?.let {
            "$it-hy-" + if (preferences.xianxiaStyle.value) "sx" else "pl"
        }

    override suspend fun sources(): Set<String>? = null

    override suspend fun targets(source: String?): Map<String, PairState> {
        val state = if (store.isModelReady()) PairState.Ready else PairState.NeedsDownload
        return HyLanguages.targets
            .filterNot { source != null && TranslationLanguages.same(source, it) }
            .associateWith { state }
    }

    override suspend fun translate(
        passage: String,
        source: String?,
        target: String,
        context: String?,
        book: String?,
    ): String {
        val name = HyLanguages.nameFor(target) ?: throw TranslationError.Unsupported()
        if (!store.isModelReady()) throw TranslationError.NotDownloaded()
        return withContext(Dispatchers.IO) {
            try {
                llama.complete(
                    HyLanguages.prompt(name, passage, xianxia = preferences.xianxiaStyle.value),
                ).trim().ifEmpty { throw TranslationError.Empty() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: TranslationError) {
                throw error
            } catch (error: Exception) {
                // The message names only the failure class: never the passage.
                throw TranslationError.Failed("hy ${error.javaClass.simpleName}")
            }
        }
    }

    override suspend fun hasDownloads(): Boolean = true

    /** Fetches the model, reporting byte progress, then refreshes [configured]. */
    suspend fun downloadAll(onProgress: (doneBytes: Long, totalBytes: Long) -> Unit) {
        withContext(Dispatchers.IO) {
            store.ensureModel(client) { done, total -> onProgress(done, if (total > 0) total else HyFiles.MODEL_SIZE) }
        }
        refresh()
    }

    /** Releases the loaded model's native memory; the next translation loads again. */
    suspend fun stopEngine() = llama.unload()

    suspend fun deleteFiles() {
        llama.unload()
        store.deleteAll()
        readyState.value = false
    }

    @Composable
    override fun SettingsRows(onManageServices: () -> Unit, onOpenPage: () -> Unit) {
        HySettingsRows(this)
    }

    @Composable
    override fun Downloads(source: String?, target: String, onReady: () -> Unit, onDismiss: () -> Unit) {
        HyDownloadDialog(this, onReady, onDismiss)
    }

    /** One client for the downloads and the loopback API; long reads for big files. */
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    companion object {
        const val ID = "hyllm"
    }
}
