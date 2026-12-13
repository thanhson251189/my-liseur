package com.chmouel.liseur.mymoxhimt

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.runtime.Composable
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.SavedTranslations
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    /** Where page translations are kept, which a model switch clears (fork-only hook). */
    private val savedTranslations: Lazy<SavedTranslations>? = null,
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
            inference.withLock { withContext(Dispatchers.IO) { translator().translate(passage) } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // The sheet, the page and the book flows only handle TranslationError: a model
            // failure escaping as a bare exception takes the reader down with it.
            throw moxhiFailure(error)
        }
        return output.trim().ifEmpty { throw TranslationError.Empty() }
    }

    /** The sets whole on this phone, in picker order; comparing is worth it with two or more. */
    fun downloadedSets(): List<MoxhiModelSet> = MoxhiModelSet.entries.filter { stores.getValue(it).isDownloaded() }

    /**
     * [passage] translated by [set] without disturbing the running choice: the
     * comparison asks every downloaded set the same passage. A set's own session
     * is the held one; any other opens for the call and closes again, and every
     * run holds [inference], so the phone never works two model sessions at once.
     * Throws [TranslationError].
     */
    suspend fun translateWith(set: MoxhiModelSet, passage: String): String {
        if (!stores.getValue(set).isDownloaded()) throw TranslationError.NotDownloaded()
        val output = try {
            inference.withLock {
                withContext(Dispatchers.IO) {
                    if (set == selected.value) {
                        translator().translate(passage)
                    } else {
                        val opened = openTranslator(set)
                        try {
                            opened.translate(passage)
                        } finally {
                            runCatching { opened.close() }
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw moxhiFailure(error)
        }
        return output.trim().ifEmpty { throw TranslationError.Empty() }
    }

    /**
     * Makes [set] this phone's translator and forgets the cached sentences: the page
     * cache keys each row by a hash of the identity that answered it, so a set's own
     * saved sentences cannot be picked out of it — a model switch clears the whole
     * sentence cache (not kept whole-book jobs), and the new set translates again as
     * the reader reads. The reader's own run re-starts on the choice flow (see the
     * fork hook in ReaderScreen).
     */
    suspend fun switchModel(set: MoxhiModelSet) {
        if (set == selected.value) return
        preferences.setModelChoice(set)
        inference.withLock { closeHeld() }
        savedTranslations?.value?.clear()
        refresh()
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

    /** Takes the chosen set's files off this phone. Call off the main thread: it deletes and closes. */
    suspend fun deleteModel() {
        inference.withLock { closeHeld() }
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

    // One model session works at a time; the held one is closed only while this is held, so a
    // close can never pull a session out from under a sentence in flight (a native crash, 12/2026).
    private val inference = Mutex()

    private var heldTranslator: MoxhiOnnxTranslator? = null
    private var heldVersion: String? = null

    /** The running model, reopened when the choice or the downloaded files changed. Call holding [inference]. */
    @Synchronized
    private fun translator(): MoxhiOnnxTranslator {
        val set = selected.value
        val version = "${set.name}:" + stores.getValue(set).storedVersion(MoxhiModelFiles.encoderOf(set))?.sha256
        heldTranslator?.takeIf { heldVersion == version }?.let { return it }
        closeHeld()
        val created = openTranslator(set)
        heldTranslator = created
        heldVersion = version
        return created
    }

    /** Lets go of the held session. Call holding [inference]; the instance lock waits for a run. */
    @Synchronized
    private fun closeHeld() {
        heldTranslator?.close()
        heldTranslator = null
        heldVersion = null
    }

    /** Opens [set]'s own session; the caller owns it. */
    private fun openTranslator(set: MoxhiModelSet): MoxhiOnnxTranslator {
        val store = stores.getValue(set)
        val tokenizer = MoxhiTokenizer.fromTokenizerJson(store.file(MoxhiModelFiles.tokenizerOf(set)).readText())
        val config = MoxhiConfig.fromJson(store.file(MoxhiModelFiles.configOf(set)).readText())
        // Split exports (HachimiMT-60-QT) trim their output vocabulary and
        // ship the reverse table; merged exports answer with full ids.
        val trimFile = MoxhiModelFiles.trimMetaOf(set)?.let(store::file)?.takeIf { it.isFile }
        val keepIds = trimFile?.let { MoxhiOnnxTranslator.keepIdsFrom(it.readText()) }
        return MoxhiOnnxTranslator.open(
            encoderFile = store.file(MoxhiModelFiles.encoderOf(set)),
            decoderFile = store.file(MoxhiModelFiles.decoderOf(set)),
            tokenizer = tokenizer,
            config = config,
            keepIds = keepIds,
            beamWidth = set.beamWidth,
        )
    }

    companion object {
        const val ID = "moxhimt"
        const val SOURCE = "zh-Hans"
        const val TARGET = "vi"
    }
}

/**
 * What a model stumble becomes where only [TranslationError] is expected:
 * the message names the failure class only, never the passage.
 */
internal fun moxhiFailure(error: Throwable): TranslationError = when (error) {
    is TranslationError -> error
    else -> TranslationError.Failed("moxhi ${error.javaClass.simpleName}")
}
