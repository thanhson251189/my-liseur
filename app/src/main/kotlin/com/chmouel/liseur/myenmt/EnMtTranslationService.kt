package com.chmouel.liseur.myenmt

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.runtime.Composable
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.mymoxhimt.MoxhiChecksumMismatch
import com.chmouel.liseur.mymoxhimt.MoxhiConfig
import com.chmouel.liseur.mymoxhimt.MoxhiGlossary
import com.chmouel.liseur.mymoxhimt.MoxhiModelStore
import com.chmouel.liseur.mymoxhimt.MoxhiOnnxTranslator
import com.chmouel.liseur.mymoxhimt.MoxhiPolish
import com.chmouel.liseur.mymoxhimt.MoxhiTerm
import com.chmouel.liseur.mymoxhimt.MoxhiTextConverter
import com.chmouel.liseur.mymoxhimt.SourceScriptGuard
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.TranslationError
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.TranslationService
import java.io.File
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * On-device Chinese/Vietnamese → English translator powered by Helsinki-NLP
 * OPUS-MT ONNX models (`Xenova/opus-mt-zh-en` and `onnx-community/opus-mt-vi-en`,
 * CC-BY-4.0). Runs completely offline on the existing ONNX Runtime dependency
 * in both `play` and `foss` flavors.
 */
internal class EnMtTranslationService(
    context: Context,
    val preferences: EnMtPreferences = EnMtPreferences(context),
    private val stores: Map<EnMtPair, MoxhiModelStore> = defaultStores(context),
) : TranslationService {
    override val id = ID
    override val label = R.string.myenmt_label
    override val summary = R.string.myenmt_summary
    override val icon = Icons.Outlined.Translate
    override val detectsLanguage = false

    private val appContext = context.applicationContext
    private val diskTick = MutableStateFlow(0)
    internal val diskRevision: StateFlow<Int> get() = diskTick.asStateFlow()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _downloadState = MutableStateFlow<EnMtDownloadState>(EnMtDownloadState.Idle)
    val downloadState: StateFlow<EnMtDownloadState> get() = _downloadState.asStateFlow()

    @Volatile
    private var downloadJob: Job? = null

    @Volatile
    private var cleanupJob: Job? = null

    @Volatile
    private var downloadCancelledByUser = false

    private val _benchmarkState = MutableStateFlow<EnMtBenchmarkState>(EnMtBenchmarkState.Idle)
    val benchmarkState: StateFlow<EnMtBenchmarkState> get() = _benchmarkState.asStateFlow()
    private var benchmarkJob: Job? = null

    val bilingual: StateFlow<Boolean> get() = preferences.bilingual
    val italicDialogue: StateFlow<Boolean> get() = preferences.italicDialogue

    override val configured: Flow<Boolean> =
        diskTick.map { EnMtPair.entries.any { stores.getValue(it).isDownloaded() } }
            .flowOn(Dispatchers.IO)
            .distinctUntilChanged()

    fun storeFor(pair: EnMtPair): MoxhiModelStore = stores.getValue(pair)

    fun downloadedPairs(): List<EnMtPair> = EnMtPair.entries.filter { stores.getValue(it).isDownloaded() }

    @Volatile
    private var cachedEncoderShas: Map<EnMtPair, String?>? = null

    private fun readEncoderShas(): Map<EnMtPair, String?> = EnMtPair.entries.associateWith { pair ->
        val store = stores.getValue(pair)
        if (store.isDownloaded()) store.storedVersion(EnMtModelFiles.encoderOf(pair))?.sha256?.take(12) else null
    }

    override suspend fun refresh() {
        cachedEncoderShas = withContext(Dispatchers.IO) { readEncoderShas() }
        diskTick.update { it + 1 }
    }

    override fun destination(s: AppSettings): String? = null

    override fun owner(s: AppSettings): String? = null

    override fun model(s: AppSettings): String? {
        val shas = cachedEncoderShas ?: readEncoderShas().also { cachedEncoderShas = it }
        val parts = EnMtPair.entries.mapNotNull { pair ->
            val sha = shas[pair]
            sha?.let { "${pair.sourceLang}:$it-beam${pair.beamWidth}" + if (pair.gen > 1) "-g${pair.gen}" else "" }
        }
        if (parts.isEmpty()) return null
        val window = if (preferences.contextWindow.value) "-ctx1" else ""
        val split = if (preferences.splitLongChinese.value) "-sp1" else ""
        val revision = preferences.termsRevision.value
        val terms = if (revision > 0) "-gl$revision" else ""
        return parts.joinToString("+") + window + split + terms
    }

    override fun usesContext(s: AppSettings) = preferences.contextWindow.value

    override suspend fun sources(): Set<String> = EnMtPair.entries.map { it.sourceLang }.toSet()

    override suspend fun targets(source: String?): Map<String, PairState>? = withContext(Dispatchers.IO) {
        if (source == null) {
            val ready = EnMtPair.entries.any { stores.getValue(it).isDownloaded() }
            return@withContext mapOf(EnMtModelFiles.TARGET to if (ready) PairState.Ready else PairState.NeedsDownload)
        }
        val pair = pairForSource(source) ?: return@withContext emptyMap()
        val state = if (stores.getValue(pair).isDownloaded()) PairState.Ready else PairState.NeedsDownload
        mapOf(EnMtModelFiles.TARGET to state)
    }

    override suspend fun translate(
        passage: String,
        source: String?,
        target: String,
        context: String?,
        book: String?,
    ): String {
        if (!TranslationLanguages.same(target, EnMtModelFiles.TARGET)) {
            throw TranslationError.Unsupported()
        }
        val resolvedPair = if (source != null) {
            pairForSource(source) ?: throw TranslationError.Unsupported()
        } else {
            val available = withContext(Dispatchers.IO) { downloadedPairs().toSet() }
            EnMtModelFiles.inferPairForText(passage, available)
                ?: throw TranslationError.NotDownloaded()
        }
        val downloaded = withContext(Dispatchers.IO) { stores.getValue(resolvedPair).isDownloaded() }
        if (!downloaded) throw TranslationError.NotDownloaded()
        if (!SourceScriptGuard.matchesSourceScript(resolvedPair.sourceLang, passage)) return passage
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
                    if (!stores.getValue(resolvedPair).isDownloaded()) {
                        throw TranslationError.NotDownloaded()
                    }
                    preparedPassage = prepareInput(resolvedPair, passage)
                    terms = normalizedTerms(resolvedPair)
                    val clausePlan = if (resolvedPair == EnMtPair.ZH_EN && preferences.splitLongChinese.value) {
                        ChineseClauseSplitter.split(preparedPassage)
                    } else {
                        null
                    }
                    if (clausePlan != null) {
                        val session = translatorFor(resolvedPair)
                        val translatedClauses = clausePlan.clauses.map { clause ->
                            currentCoroutineContext().ensureActive()
                            val raw = session.translate(
                                text = clause,
                                context = null,
                                isCancelled = cancelledFlag::get,
                            )
                            MoxhiPolish.repair(clause, raw)
                        }
                        ChineseClauseSplitter.join(clausePlan, translatedClauses)
                    } else {
                        val preparedContext = context.takeIf { preferences.contextWindow.value }
                            ?.let { prepareInput(resolvedPair, it) }
                        translatorFor(resolvedPair).translate(
                            text = preparedPassage,
                            context = preparedContext,
                            isCancelled = cancelledFlag::get,
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw enMtFailure(error)
        } finally {
            cancelHandle?.dispose()
        }
        return postProcess(preparedPassage, output, terms)
    }

    suspend fun learnTerm(source: String, wanted: String): Boolean {
        val word = source.trim()
        val form = wanted.trim()
        if (word.isEmpty() || form.isEmpty()) return false
        val pair = withContext(Dispatchers.IO) {
            EnMtModelFiles.inferPairForText(word, downloadedPairs().toSet())
        } ?: return false
        val found = try {
            withModelSession(pair, applyGlossary = false) { runTranslate -> runTranslate(word, null) }.trim()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        currentCoroutineContext().ensureActive()
        val canonicalWord = withContext(Dispatchers.IO) { prepareInput(pair, word) }
        preferences.addTerm(MoxhiTerm(canonicalWord, found, form))
        return true
    }

    suspend fun <T> withModelSession(
        pair: EnMtPair,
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
                    if (!stores.getValue(pair).isDownloaded()) throw TranslationError.NotDownloaded()
                    val session = try {
                        translatorFor(pair)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        throw enMtFailure(error)
                    }
                    block { passage, context ->
                        currentCoroutineContext().ensureActive()
                        val prepared = prepareInput(pair, passage)
                        val raw = try {
                            session.translate(
                                prepared,
                                context?.let { prepareInput(pair, it) },
                                isCancelled = cancelledFlag::get,
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Throwable) {
                            throw enMtFailure(error)
                        }
                        postProcess(
                            prepared,
                            raw,
                            if (applyGlossary) normalizedTerms(pair) else emptyList(),
                            applyGlossary,
                        )
                    }
                }
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private val traditionalToSimplified: MoxhiTextConverter? by lazy {
        runCatching {
            val text = appContext.assets.open(TRAD_SIMP_ASSET).bufferedReader().use { it.readText() }
            MoxhiTextConverter(MoxhiTextConverter.parseMap(text))
        }.getOrNull()
    }

    private fun prepareInput(pair: EnMtPair, text: String): String =
        if (pair == EnMtPair.ZH_EN) traditionalToSimplified?.convertText(text) ?: text else text

    // Simplify stored term sources for ZH_EN so Traditional terms saved earlier match simplified passages.
    private fun normalizedTerms(pair: EnMtPair): List<MoxhiTerm> =
        normalizeTermsForPair(pair, preferences.terms.value) { prepareInput(pair, it) }

    private fun postProcess(
        passage: String,
        output: String,
        terms: List<MoxhiTerm>,
        applyGlossary: Boolean = true,
    ): String {
        val polished = MoxhiPolish.repair(passage, output)
        val kept = if (applyGlossary) MoxhiGlossary.apply(passage, polished, terms) else polished
        return kept.ifEmpty { throw TranslationError.Empty() }
    }

    override suspend fun hasDownloads(): Boolean = true

    fun startDownload(pair: EnMtPair) {
        if (downloadJob?.isActive == true) return
        val store = stores.getValue(pair)
        val estimatedTotal = EnMtModelFiles.filesFor(pair).sumOf { it.size }
        downloadCancelledByUser = false
        _downloadState.value = EnMtDownloadState.Running(pair, 0L, estimatedTotal)
        EnMtDownloadService.start(appContext)
        val launched = serviceScope.launch(start = CoroutineStart.LAZY) {
            val myJob = currentCoroutineContext()[Job]
            try {
                cleanupJob?.join()
                store.downloadMissing { _, downloaded, total ->
                    if (downloadJob === myJob) {
                        _downloadState.value = EnMtDownloadState.Running(pair, downloaded, total)
                    }
                }
                if (downloadJob === myJob) {
                    refresh()
                    _downloadState.value = EnMtDownloadState.Idle
                }
            } catch (cancelled: CancellationException) {
                if (downloadJob === myJob || downloadCancelledByUser) {
                    store.clearStaging()
                    if (downloadJob === myJob) {
                        _downloadState.value = EnMtDownloadState.Idle
                    }
                }
                throw cancelled
            } catch (_: MoxhiChecksumMismatch) {
                if (downloadJob === myJob) {
                    _downloadState.value = EnMtDownloadState.Failed(pair, integrity = true)
                }
            } catch (_: Exception) {
                if (downloadJob === myJob) {
                    _downloadState.value = EnMtDownloadState.Failed(pair, integrity = false)
                }
            }
        }
        downloadJob = launched
        launched.start()
    }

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
        _downloadState.value = EnMtDownloadState.Idle
    }

    suspend fun updateAvailable(pair: EnMtPair): Boolean? = stores.getValue(pair).repoDrift()

    suspend fun deleteModel(pair: EnMtPair) {
        val running = _downloadState.value
        if (running is EnMtDownloadState.Running && running.pair == pair) {
            cancelDownload(clearStaging = true)
        }
        cleanupJob?.join()
        inference.withLock {
            withContext(Dispatchers.IO) {
                if (heldPair == pair) closeHeld()
                stores.getValue(pair).deleteAll()
                cachedEncoderShas = readEncoderShas()
            }
        }
        diskTick.update { it + 1 }
    }

    fun deleteModelAsync(pair: EnMtPair) {
        serviceScope.launch { deleteModel(pair) }
    }

    fun startBenchmark() {
        if (benchmarkJob?.isActive == true || _benchmarkState.value is EnMtBenchmarkState.Done) return
        _benchmarkState.value = EnMtBenchmarkState.Running(0, 0)
        benchmarkJob = serviceScope.launch {
            try {
                val results = runEnMtBenchmark(this@EnMtTranslationService) { done, total ->
                    _benchmarkState.value = EnMtBenchmarkState.Running(done, total)
                }
                _benchmarkState.value = EnMtBenchmarkState.Done(results)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _benchmarkState.value = EnMtBenchmarkState.Failed
            }
        }
    }

    fun stopBenchmark() {
        benchmarkJob?.cancel()
        benchmarkJob = null
        _benchmarkState.value = EnMtBenchmarkState.Idle
    }

    @Composable
    override fun SettingsRows(onManageServices: () -> Unit, onOpenPage: () -> Unit) {
        EnMtSettingsRows(this)
    }

    @Composable
    override fun Downloads(source: String?, target: String, onReady: () -> Unit, onDismiss: () -> Unit) {
        EnMtDownloadDialog(this, source, onReady, onDismiss)
    }

    private val inference = Mutex()
    private var heldTranslator: MoxhiOnnxTranslator? = null
    private var heldPair: EnMtPair? = null
    private var heldVersion: String? = null

    /** Keeps at most one ONNX session open in memory at a time. Call holding [inference]. */
    @Synchronized
    private fun translatorFor(pair: EnMtPair): MoxhiOnnxTranslator {
        val version = "${pair.name}:" + stores.getValue(pair).storedVersion(EnMtModelFiles.encoderOf(pair))?.sha256
        heldTranslator?.takeIf { heldPair == pair && heldVersion == version }?.let { return it }
        closeHeld()
        val created = openTranslator(pair)
        heldTranslator = created
        heldPair = pair
        heldVersion = version
        return created
    }

    @Synchronized
    private fun closeHeld() {
        heldTranslator?.close()
        heldTranslator = null
        heldPair = null
        heldVersion = null
    }

    private fun openTranslator(pair: EnMtPair): MoxhiOnnxTranslator {
        val store = stores.getValue(pair)
        val tokenizer = UnigramTokenizer.fromTokenizerJson(store.file(EnMtModelFiles.tokenizerOf(pair)).readText())
        val config = MoxhiConfig.fromJson(store.file(EnMtModelFiles.configOf(pair)).readText())
        // OPUS-MT marks `<pad>` as a bad word so the decoder never emits it.
        val bannedIds = if (config.padId != config.eosId) intArrayOf(config.padId) else intArrayOf()
        return MoxhiOnnxTranslator.open(
            encoderFile = store.file(EnMtModelFiles.encoderOf(pair)),
            decoderFile = store.file(EnMtModelFiles.decoderOf(pair)),
            tokenizer = tokenizer,
            config = config,
            beamWidth = pair.beamWidth,
            setLabel = pair.name,
            bannedIds = bannedIds,
            lengthPenalty = pair.lengthPenalty,
        )
    }

    companion object {
        const val ID = "myenmt"
        private const val TRAD_SIMP_ASSET = "mymoxhimt/trad_simp.txt"

        internal fun normalizeTermsForPair(
            pair: EnMtPair,
            terms: List<MoxhiTerm>,
            simplify: (String) -> String,
        ): List<MoxhiTerm> = if (pair == EnMtPair.ZH_EN) {
            terms.map { term -> term.copy(source = simplify(term.source)) }
        } else {
            terms
        }

        internal fun pairForSource(source: String): EnMtPair? =
            EnMtPair.entries.firstOrNull { TranslationLanguages.same(source, it.sourceLang) }

        private fun defaultStores(context: Context): Map<EnMtPair, MoxhiModelStore> {
            val base = File(context.applicationContext.noBackupFilesDir, "myenmt")
            return EnMtPair.entries.associateWith { pair ->
                MoxhiModelStore(
                    root = File(base, pair.folder),
                    repo = pair.repo,
                    files = EnMtModelFiles.filesFor(pair),
                )
            }
        }
    }
}

internal sealed interface EnMtDownloadState {
    data object Idle : EnMtDownloadState
    data class Running(val pair: EnMtPair, val downloadedBytes: Long, val totalBytes: Long) : EnMtDownloadState
    data class Failed(val pair: EnMtPair, val integrity: Boolean) : EnMtDownloadState
}

internal fun enMtFailure(error: Throwable): TranslationError = when (error) {
    is TranslationError -> error
    else -> TranslationError.Failed("myenmt ${error.javaClass.simpleName}")
}
