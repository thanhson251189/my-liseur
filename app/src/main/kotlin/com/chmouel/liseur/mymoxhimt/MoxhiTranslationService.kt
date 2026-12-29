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
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The fork's on-device translator: Chinese (simplified) to Vietnamese with
 * a downloaded MoxhiMT ONNX model. Nothing leaves the phone; until the
 * chosen model set is downloaded it reports the pair as needing a
 * download, which the translation sheet turns into a download button.
 *
 * Four model sets exist (see [MoxhiModelSet]) and [MoxhiPreferences]
 * picks which one runs; all can live on the phone side by side.
 */
internal class MoxhiTranslationService(
    context: Context,
    val preferences: MoxhiPreferences = MoxhiPreferences(context),
    /** Where page translations are kept, which a model switch clears (fork-only hook). */
    private val savedTranslations: Lazy<SavedTranslations>? = null,
    private val stores: Map<MoxhiModelSet, MoxhiModelStore> = MoxhiModelSet.entries.associateWith {
        MoxhiModelStore(context, it)
    },
) : TranslationService {
    override val id = ID
    override val label = R.string.moxhi_label
    override val summary = R.string.moxhi_summary
    override val icon = Icons.Outlined.Translate
    override val detectsLanguage = false

    private val appContext = context.applicationContext

    /** Bumped whenever a download/delete may have changed what is on disk. */
    private val diskTick = MutableStateFlow(0)
    internal val diskRevision: StateFlow<Int> get() = diskTick.asStateFlow()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var comparePassage: String? = null
    private val compareResults = androidx.compose.runtime.mutableStateMapOf<MoxhiModelSet, MoxhiCompareOutcome>()

    internal fun compareCacheFor(passage: String): MutableMap<MoxhiModelSet, MoxhiCompareOutcome> {
        if (comparePassage != passage) {
            comparePassage = passage
            compareResults.clear()
        }
        return compareResults
    }

    @Volatile
    private var cachedEncoderShas: Map<MoxhiModelSet, String?>? = null

    private fun readEncoderShas(): Map<MoxhiModelSet, String?> = MoxhiModelSet.entries.associateWith { set ->
        stores.getValue(set).storedVersion(MoxhiModelFiles.encoderOf(set))?.sha256?.take(12)
    }

    init {
        serviceScope.launch {
            stores.values.forEach { it.migrateLegacyFolders() }
            cachedEncoderShas = readEncoderShas()
        }
    }

    private val _downloadState = MutableStateFlow<MoxhiDownloadState>(MoxhiDownloadState.Idle)
    val downloadState: StateFlow<MoxhiDownloadState> get() = _downloadState.asStateFlow()
    @Volatile
    private var downloadJob: Job? = null
    @Volatile
    private var cleanupJob: Job? = null
    @Volatile private var downloadCancelledByUser = false

    private val _benchmarkState = MutableStateFlow<MoxhiBenchmarkState>(MoxhiBenchmarkState.Idle)
    val benchmarkState: StateFlow<MoxhiBenchmarkState> get() = _benchmarkState.asStateFlow()
    private var benchmarkJob: Job? = null

    /** The set this phone translates with right now. */
    val selected: StateFlow<MoxhiModelSet> get() = preferences.modelChoice
    /** Whether the page translation shows the original above the translation (the translation sheet always shows both). */
    val bilingual: StateFlow<Boolean> get() = preferences.bilingual

    /** Whether translated pages wrap quoted dialogue in real italics (see the fork hook there). */
    val italicDialogue: StateFlow<Boolean> get() = preferences.italicDialogue

    override val configured: Flow<Boolean> =
        combine(selected, diskTick) { set, _ -> stores.getValue(set).isDownloaded() }
            .flowOn(Dispatchers.IO)
            .distinctUntilChanged()

    fun storeFor(set: MoxhiModelSet): MoxhiModelStore = stores.getValue(set)

    override suspend fun refresh() {
        cachedEncoderShas = withContext(Dispatchers.IO) { readEncoderShas() }
        diskTick.update { it + 1 }
    }

    override fun destination(s: AppSettings): String? = null

    override fun owner(s: AppSettings): String? = null

    // The running set's own fingerprint, plus the decoding methods: a
    // newer model, a different set, or a decoding change gets a new
    // identity, so sentences are not served from the old cache. The reader's
    // terms join it for the same reason: a sentence saved before a term existed
    // was answered without it.
    override fun model(s: AppSettings): String? {
        val set = selected.value
        val suffix = if (set.gen > 1) "-g${set.gen}" else ""
        // Turning the window on changes what the model answers, so it changes the cache too.
        val window = if (preferences.contextWindow.value) "-ctx1" else ""
        val revision = preferences.termsRevision.value
        val terms = if (revision > 0) "-gl$revision" else ""
        val shas = cachedEncoderShas ?: readEncoderShas().also { cachedEncoderShas = it }
        return shas[set]?.let { "$it-${set.name}-beam${set.beamWidth}$suffix$window$terms" }
    }

    /**
     * Adds [source] to the reader's terms, recording what the running model answers
     * for the bare word as the rendering to look for. Returns false when the model
     * is not downloaded or fails to translate; cancellation still propagates.
     */
    suspend fun learnTerm(source: String, wanted: String): Boolean {
        val word = source.trim()
        val form = wanted.trim()
        if (word.isEmpty() || form.isEmpty()) return false
        val currentSet = selected.value
        val downloaded = withContext(Dispatchers.IO) { stores.getValue(currentSet).isDownloaded() }
        if (!downloaded) return false
        val found = try {
            // Learn the model's un-glossed output (punctuation repaired only) so updating
            // an existing term does not record the old glossary's replacement as `found`.
            translateWith(currentSet, word, applyGlossary = false).trim()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        currentCoroutineContext().ensureActive()
        val canonicalWord = withContext(Dispatchers.IO) { simplifiedInput(word) }
        preferences.addTerm(MoxhiTerm(canonicalWord, found, form))
        return true
    }

    /**
     * With the fork's switch on, the sentences before a passage go into the
     * model with it, so upstream gathers that window and keeps its cache by it.
     */
    override fun usesContext(s: AppSettings) = preferences.contextWindow.value

    override suspend fun targets(source: String?): Map<String, PairState>? = withContext(Dispatchers.IO) {
        if (source != null && !TranslationLanguages.same(source, SOURCE)) return@withContext emptyMap()
        val state = if (stores.getValue(selected.value).isDownloaded()) PairState.Ready else PairState.NeedsDownload
        mapOf(TARGET to state)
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
        val downloaded = withContext(Dispatchers.IO) { stores.getValue(selected.value).isDownloaded() }
        if (!downloaded) throw TranslationError.NotDownloaded()
        if (!SourceScriptGuard.matchesSourceScript(SOURCE, passage)) return passage
        val cancelledFlag = AtomicBoolean(false)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) cancelledFlag.set(true)
        }
        var preparedPassage = passage
        var terms: List<MoxhiTerm> = emptyList()
        val output = try {
            inference.withLock {
                withContext(Dispatchers.IO) {
                    currentCoroutineContext().ensureActive()
                    if (!stores.getValue(selected.value).isDownloaded()) {
                        throw TranslationError.NotDownloaded()
                    }
                    preparedPassage = simplifiedInput(passage)
                    terms = normalizedTerms()
                    val preparedContext = context.takeIf { preferences.contextWindow.value }?.let(::simplifiedInput)
                    translator().translate(
                        text = preparedPassage,
                        context = preparedContext,
                        isCancelled = cancelledFlag::get,
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // The sheet, the page and the book flows only handle TranslationError: a model
            // failure escaping as a bare exception takes the reader down with it.
            throw moxhiFailure(error)
        } finally {
            cancelHandle?.dispose()
        }
        return postProcess(preparedPassage, output, terms)
    }

    // Fork fix (review 21/12): the model only reads simplified Chinese; traditional input
    // (web-novel text, Compare, or a reader with simplifyReading off) is converted first.
    private val traditionalToSimplified: MoxhiTextConverter? by lazy {
        runCatching {
            val text = appContext.assets.open(TRAD_SIMP_ASSET).bufferedReader().use { it.readText() }
            MoxhiTextConverter(MoxhiTextConverter.parseMap(text))
        }.getOrNull()
    }

    private fun simplifiedInput(text: String): String =
        traditionalToSimplified?.convertText(text) ?: text

    /** The sets whole on this phone, in picker order; comparing is worth it with two or more. */
    fun downloadedSets(): List<MoxhiModelSet> = MoxhiModelSet.entries.filter { stores.getValue(it).isDownloaded() }

    /**
     * [passage] translated by [set] without disturbing the running choice: the
     * comparison asks every downloaded set the same passage. A set's own session
     * is the held one; any other opens for the call and closes again, and every
     * run holds [inference], so the phone never works two model sessions at once.
     * Throws [TranslationError].
     */
    suspend fun translateWith(
        set: MoxhiModelSet,
        passage: String,
        context: String? = null,
        applyGlossary: Boolean = true,
    ): String = withModelSession(set, applyGlossary) { runTranslate -> runTranslate(passage, context) }

    /**
     * Opens [set]'s session once across all calls inside [block] while holding
     * [inference], so multi-sentence runs (the speed test) measure translation
     * instead of re-reading hundreds of megabytes per sentence.
     */
    suspend fun <T> withModelSession(
        set: MoxhiModelSet,
        applyGlossary: Boolean = true,
        block: suspend (translate: suspend (passage: String, context: String?) -> String) -> T,
    ): T {
        val cancelledFlag = AtomicBoolean(false)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) cancelledFlag.set(true)
        }
        return try {
            inference.withLock {
                withContext(Dispatchers.IO) {
                    currentCoroutineContext().ensureActive()
                    if (!stores.getValue(set).isDownloaded()) throw TranslationError.NotDownloaded()
                    val owned: MoxhiOnnxTranslator? = if (set == selected.value) null else {
                        // Never keep the selected set's session open while another one runs
                        // (Compare/Speed test): two ONNX graphs at once cost hundreds of MB of
                        // native memory. The held session reopens on the next translate().
                        closeHeld()
                        try {
                            openTranslator(set)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Throwable) {
                            throw moxhiFailure(error)
                        }
                    }
                    val session = owned ?: try {
                        translator()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        throw moxhiFailure(error)
                    }
                    try {
                        block { passage, context ->
                            currentCoroutineContext().ensureActive()
                            val prepared = simplifiedInput(passage)
                            val raw = try {
                                session.translate(
                                    prepared,
                                    context?.let(::simplifiedInput),
                                    isCancelled = cancelledFlag::get,
                                )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Throwable) {
                                throw moxhiFailure(error)
                            }
                            postProcess(prepared, raw, if (applyGlossary) normalizedTerms() else emptyList(), applyGlossary)
                        }
                    } finally {
                        if (owned != null) runCatching { owned.close() }
                    }
                }
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    // Simplify stored term sources too so Traditional terms saved earlier still match simplified passages.
    private fun normalizedTerms(): List<MoxhiTerm> =
        preferences.terms.value.map { term -> term.copy(source = simplifiedInput(term.source)) }

    private fun postProcess(
        passage: String,
        output: String,
        terms: List<MoxhiTerm>,
        applyGlossary: Boolean = true,
    ): String {
        val polished = MoxhiPolish.repair(passage, output)
        if (polished != output) {
            // Counted, never quoted: how often the repair fires is the evidence that
            // it is worth keeping; the sentence itself is the reader's book.
            android.util.Log.d("moxhi-polish", "repaired")
        }
        val kept = if (applyGlossary) MoxhiGlossary.apply(passage, polished, terms) else polished
        if (kept != polished) {
            // Counted, never quoted: how often a term fires, not what the book says.
            android.util.Log.d("moxhi-glossary", "applied")
        }
        return kept.ifEmpty { throw TranslationError.Empty() }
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
        // Close held session, clear saved sentence cache and emit the new modelChoice under
        // the inference lock, so no translation can reopen the old session in between.
        inference.withLock {
            if (set == selected.value) return
            closeHeld()
            savedTranslations?.value?.clear()
            preferences.setModelChoice(set)
        }
        refresh()
    }

    fun switchModelAsync(set: MoxhiModelSet) {
        serviceScope.launch { switchModel(set) }
    }

    fun startBenchmark() {
        if (benchmarkJob?.isActive == true || _benchmarkState.value is MoxhiBenchmarkState.Done) return
        _benchmarkState.value = MoxhiBenchmarkState.Running(0, 0)
        benchmarkJob = serviceScope.launch {
            try {
                val results = runMoxhiBenchmark(this@MoxhiTranslationService) { done, total ->
                    _benchmarkState.value = MoxhiBenchmarkState.Running(done, total)
                }
                _benchmarkState.value = MoxhiBenchmarkState.Done(results)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _benchmarkState.value = MoxhiBenchmarkState.Failed
            }
        }
    }

    fun stopBenchmark() {
        benchmarkJob?.cancel()
        benchmarkJob = null
        _benchmarkState.value = MoxhiBenchmarkState.Idle
    }

    override suspend fun hasDownloads(): Boolean = true

    /**
     * Starts downloading [set] on [serviceScope] backed by [MoxhiDownloadService]
     * so switching apps or closing the settings dialog never cancels the run.
     */
    fun startDownload(set: MoxhiModelSet = selected.value) {
        if (downloadJob?.isActive == true) return
        val store = stores.getValue(set)
        val estimatedTotal = MoxhiModelFiles.filesFor(set).sumOf { it.size }
        downloadCancelledByUser = false
        _downloadState.value = MoxhiDownloadState.Running(set, 0L, estimatedTotal)
        MoxhiDownloadService.start(appContext)
        val launched = serviceScope.launch(start = CoroutineStart.LAZY) {
            val myJob = currentCoroutineContext()[Job]
            try {
                // Wait for a previous cancel's staging cleanup so it cannot delete this run's files.
                cleanupJob?.join()
                store.downloadMissing { _, downloaded, total ->
                    if (downloadJob === myJob) {
                        _downloadState.value = MoxhiDownloadState.Running(set, downloaded, total)
                    }
                }
                if (downloadJob === myJob) {
                    refresh()
                    _downloadState.value = MoxhiDownloadState.Idle
                }
            } catch (cancelled: CancellationException) {
                if (downloadJob === myJob || downloadCancelledByUser) {
                    store.clearStaging()
                    if (downloadJob === myJob) {
                        _downloadState.value = MoxhiDownloadState.Idle
                    }
                }
                throw cancelled
            } catch (_: MoxhiChecksumMismatch) {
                if (downloadJob === myJob) {
                    _downloadState.value = MoxhiDownloadState.Failed(set, integrity = true)
                }
            } catch (_: Exception) {
                if (downloadJob === myJob) {
                    _downloadState.value = MoxhiDownloadState.Failed(set, integrity = false)
                }
            }
        }
        downloadJob = launched
        launched.start()
    }

    /** Cancels an active download, clearing partial staged files when requested by the user. */
    fun cancelDownload(clearStaging: Boolean = true) {
        downloadCancelledByUser = clearStaging
        val active = downloadJob
        downloadJob = null
        active?.cancel()
        if (clearStaging) {
            cleanupJob = serviceScope.launch {
                active?.join()
                stores.values.forEach { it.clearStaging() }
            }
        }
        _downloadState.value = MoxhiDownloadState.Idle
    }

    /**
     * Whether the repo of the chosen set holds a newer model than the commit
     * this fork pinned, or null when the repo cannot be asked. The pinned
     * bytes never change under the app, so this is a notice, not an offer:
     * a new commit runs the author's sample sentence first, then ships in
     * an app update.
     */
    suspend fun updateAvailable(): Boolean? = stores.getValue(selected.value).repoDrift()

    /** Takes [set]'s files off this phone. Call off the main thread: it deletes and closes. */
    suspend fun deleteModel(set: MoxhiModelSet = selected.value) {
        val running = _downloadState.value
        if (running is MoxhiDownloadState.Running && running.set == set) {
            cancelDownload(clearStaging = true)
        }
        cleanupJob?.join()
        // The lock covers the delete too: no session (Translate, Compare, Benchmark) may open
        // or keep reading this set's files, whichever set is selected.
        inference.withLock {
            withContext(Dispatchers.IO) {
                if (set == selected.value) closeHeld()
                stores.getValue(set).deleteAll()
                cachedEncoderShas = readEncoderShas()
            }
        }
        diskTick.update { it + 1 }
    }

    fun deleteModelAsync(set: MoxhiModelSet = selected.value) {
        serviceScope.launch { deleteModel(set) }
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
            setLabel = set.name,
        )
    }

    companion object {
        const val ID = "moxhimt"
        // Bare "zh" matches any Chinese script: a traditional book reaches the model
        // simplified (MoxhiSimplifiedContainer), so rejecting zh-Hant/zh-TW/zh-HK is wrong.
        const val SOURCE = "zh"
        const val TARGET = "vi"
        private const val TRAD_SIMP_ASSET = "mymoxhimt/trad_simp.txt"
    }
}

/** Progress and failure state of a background MoxhiMT model download. */
internal sealed interface MoxhiDownloadState {
    data object Idle : MoxhiDownloadState
    data class Running(val set: MoxhiModelSet, val downloadedBytes: Long, val totalBytes: Long) : MoxhiDownloadState
    data class Failed(val set: MoxhiModelSet, val integrity: Boolean) : MoxhiDownloadState
}

/**
 * What a model stumble becomes where only [TranslationError] is expected:
 * the message names the failure class only, never the passage.
 */
internal fun moxhiFailure(error: Throwable): TranslationError = when (error) {
    is TranslationError -> error
    else -> TranslationError.Failed("moxhi ${error.javaClass.simpleName}")
}
