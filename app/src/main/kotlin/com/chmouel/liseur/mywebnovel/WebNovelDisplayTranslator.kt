package com.chmouel.liseur.mywebnovel

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.chmouel.liseur.container
import com.chmouel.liseur.data.settings.ServerSettings
import com.chmouel.liseur.mymoxhimt.MoxhiPreferences
import com.chmouel.liseur.mymoxhimt.MoxhiTextConverter
import com.chmouel.liseur.mymoxhimt.MoxhiTranslationService
import com.chmouel.liseur.mytextfix.TextFix
import com.chmouel.liseur.translate.PairState
import com.chmouel.liseur.translate.ServiceTranslate
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.translate.TranslationService
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal val DISPLAY_TARGET_LANGUAGES = listOf(
    "vi",
    "en",
    "zh-Hans",
    "zh-Hant",
    "ja",
    "ko",
    "fr",
    "es",
    "de",
    "ru",
    "pt-BR",
)

internal data class DisplayServiceOption(
    val id: String,
    @param:StringRes val labelRes: Int,
)

internal sealed interface DisplayServiceStatus {
    data class Ready(val serviceLabelRes: Int, val targetTag: String) : DisplayServiceStatus
    data class NeedsDownload(val serviceLabelRes: Int) : DisplayServiceStatus
    data object Unavailable : DisplayServiceStatus
}

/** Pure check deciding whether [text] needs translation from [sourceLang] into [targetTag]. */
internal fun needsDisplayTranslation(
    text: String,
    sourceLang: SourceLanguage,
    targetTag: String,
): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return false
    if (TranslationLanguages.same(sourceLang.bcp47, targetTag)) return false
    return trimmed.any { it.isLetter() }
}

/**
 * Pure priority order of service IDs for translating display text of a source in [sourceLang]
 * into [targetTag], honoring separate user choices for Chinese vs. English/other sources.
 */
internal fun selectDisplayServiceIds(
    sourceLang: SourceLanguage,
    targetTag: String,
    chosenZhProvider: String,
    chosenOtherProvider: String,
    appDefaultProvider: String?,
    availableIds: List<String>,
): List<String> {
    val explicit = if (sourceLang == SourceLanguage.ZH) chosenZhProvider else chosenOtherProvider
    if (explicit.isNotBlank()) {
        return if (explicit in availableIds) listOf(explicit) else emptyList()
    }

    val isZhToVi = sourceLang == SourceLanguage.ZH && TranslationLanguages.same(targetTag, "vi")
    val candidates = availableIds.filter { id ->
        if (id == MoxhiTranslationService.ID) isZhToVi else true
    }
    if (candidates.isEmpty()) return emptyList()

    val ordered = LinkedHashSet<String>(candidates.size)
    if (isZhToVi && MoxhiTranslationService.ID in candidates) {
        ordered += MoxhiTranslationService.ID
    }
    if (!appDefaultProvider.isNullOrBlank() && appDefaultProvider in candidates) {
        ordered += appDefaultProvider
    }
    for (preferred in listOf(
        "mlkit",
        ServerSettings.DEVICE_TRANSLATION_PROVIDER,
        "gemini",
        ServerSettings.SERVER_PROVIDER,
    )) {
        if (preferred in candidates) ordered += preferred
    }
    ordered.addAll(candidates)
    return ordered.toList()
}

internal fun translationCacheKey(
    engineIdentity: String,
    sourceLang: String,
    targetLang: String,
    text: String,
): String {
    val payload = "$engineIdentity\u0000$sourceLang\u0000$targetLang\u0000${text.trim()}"
    val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

/**
 * Pure session-cache key for Compose display translation items: mixes every
 * setting that changes which engine or model translates [text], so switching
 * MoxhiMT models, glossary terms, context window, or app translation settings
 * forces a fresh translation instead of serving a stale session hit.
 */
internal fun displaySessionKey(
    sourceLang: SourceLanguage,
    targetPref: String,
    zhProvider: String,
    otherProvider: String,
    appProvider: String?,
    appTarget: String?,
    moxhiModel: String,
    moxhiContext: Boolean,
    moxhiTermsRevision: Int,
    cacheEpoch: Int,
    multiline: Boolean,
    text: String,
): String =
    "${sourceLang.name}|$targetPref|$zhProvider|$otherProvider|${appProvider.orEmpty()}|${appTarget.orEmpty()}|$moxhiModel|$moxhiContext|$moxhiTermsRevision|$cacheEpoch|$multiline|${text.trim()}"

internal fun splitDescriptionForTranslation(raw: String, maxChars: Int = 1200): List<String> {
    val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return emptyList()
    val out = ArrayList<String>(lines.size)
    var total = 0
    for (line in lines) {
        val remaining = maxChars - total
        if (remaining <= 0) break
        if (line.length <= remaining) {
            out += line
            total += line.length
        } else {
            out += line.take(remaining).trimEnd() + "…"
            break
        }
    }
    return out
}

/**
 * Lazy, DB-cached translator for web novel UI metadata (titles, descriptions, chapter titles).
 * Calls only `ServiceTranslate` / `TranslationService` interfaces in `main` so both `play` and
 * `foss` builds compile cleanly.
 */
class WebNovelDisplayTranslator internal constructor(
    private val webNovel: WebNovel,
) {
    private val resolvedCache = ConcurrentHashMap<String, String>()
    private val sessionCache = ConcurrentHashMap<String, SessionCacheEntry>()
    private val inFlight = ConcurrentHashMap<String, Deferred<String?>>()
    private val concurrencyGate = Semaphore(permits = 2)
    private val _cacheEpoch = MutableStateFlow(0)
    private val dbInsertCounter = AtomicInteger(0)
    private val moxhiPrefs: MoxhiPreferences by lazy { MoxhiPreferences(webNovel.appContext) }
    val cacheEpoch: StateFlow<Int> get() = _cacheEpoch.asStateFlow()

    private val t2sConverter: MoxhiTextConverter? by lazy {
        runCatching {
            val mapText = webNovel.appContext.assets.open(TRAD_SIMP_ASSET).bufferedReader().use { it.readText() }
            MoxhiTextConverter(MoxhiTextConverter.parseMap(mapText))
        }.getOrNull()
    }

    internal fun availableZhServices(context: Context): List<DisplayServiceOption> {
        val feature = context.container.translate as? ServiceTranslate ?: return emptyList()
        return feature.services.map { DisplayServiceOption(id = it.id, labelRes = it.label) }
    }

    internal fun availableOtherServices(context: Context): List<DisplayServiceOption> {
        val feature = context.container.translate as? ServiceTranslate ?: return emptyList()
        return feature.services
            .filter { it.id != MoxhiTranslationService.ID }
            .map { DisplayServiceOption(id = it.id, labelRes = it.label) }
    }

    internal suspend fun effectiveTargetTag(context: Context): String {
        val stored = webNovel.prefs.displayTargetLang.value.trim()
        if (stored.isNotEmpty()) return TranslationLanguages.of(stored) ?: stored
        val appTarget = context.container.appSettings.settings.first().translationTarget
        return TranslationLanguages.target(appTarget, Locale.getDefault())
    }

    internal suspend fun inspectStatus(
        context: Context,
        sourceLang: SourceLanguage,
    ): DisplayServiceStatus {
        val feature = context.container.translate as? ServiceTranslate
            ?: return DisplayServiceStatus.Unavailable
        val targetTag = effectiveTargetTag(context)
        if (TranslationLanguages.same(sourceLang.bcp47, targetTag)) {
            return DisplayServiceStatus.Ready(feature.services.firstOrNull()?.label ?: 0, targetTag)
        }
        val appSettings = context.container.appSettings.settings.first()
        val orderedIds = selectDisplayServiceIds(
            sourceLang = sourceLang,
            targetTag = targetTag,
            chosenZhProvider = webNovel.prefs.zhDisplayProvider.value,
            chosenOtherProvider = webNovel.prefs.otherDisplayProvider.value,
            appDefaultProvider = appSettings.translationProvider,
            availableIds = feature.services.map { it.id },
        )
        val byId = feature.services.associateBy { it.id }
        var needsDownloadLabel: Int? = null
        for (id in orderedIds) {
            val service = byId[id] ?: continue
            val ready = runCatching { service.configured.first() }.getOrDefault(false)
            val state = pairStateFor(service, sourceLang.bcp47, targetTag)
            if (ready && state == PairState.Ready) {
                return DisplayServiceStatus.Ready(service.label, targetTag)
            }
            if ((state == PairState.NeedsDownload || (!ready && state == PairState.Ready)) &&
                needsDownloadLabel == null
            ) {
                needsDownloadLabel = service.label
            }
        }
        return if (needsDownloadLabel != null) {
            DisplayServiceStatus.NeedsDownload(needsDownloadLabel)
        } else {
            DisplayServiceStatus.Unavailable
        }
    }

    internal fun peekSession(sessionKey: String): String? = sessionCache[sessionKey]?.translated

    fun clearMemoryCache() {
        resolvedCache.clear()
        sessionCache.clear()
        _cacheEpoch.value = _cacheEpoch.value + 1
    }

    internal suspend fun translate(
        context: Context,
        text: String,
        sourceLang: SourceLanguage,
        multiline: Boolean = false,
        sessionKey: String? = null,
    ): String? {
        val targetTag = effectiveTargetTag(context)
        if (!needsDisplayTranslation(text, sourceLang, targetTag)) return null

        val feature = context.container.translate as? ServiceTranslate ?: return null
        val appSettings = context.container.appSettings.settings.first()
        val orderedIds = selectDisplayServiceIds(
            sourceLang = sourceLang,
            targetTag = targetTag,
            chosenZhProvider = webNovel.prefs.zhDisplayProvider.value,
            chosenOtherProvider = webNovel.prefs.otherDisplayProvider.value,
            appDefaultProvider = appSettings.translationProvider,
            availableIds = feature.services.map { it.id },
        )
        val byId = feature.services.associateBy { it.id }
        val service = orderedIds.firstNotNullOfOrNull { id ->
            val candidate = byId[id] ?: return@firstNotNullOfOrNull null
            val ready = runCatching { candidate.configured.first() }.getOrDefault(false)
            if (ready && pairStateFor(candidate, sourceLang.bcp47, targetTag) == PairState.Ready) {
                candidate
            } else {
                null
            }
        } ?: return null

        val moxhiSuffix = if (service.id == MoxhiTranslationService.ID) {
            ":ctx=${moxhiPrefs.contextWindow.value}:terms=${moxhiPrefs.termsRevision.value}"
        } else {
            ""
        }
        val engineIdentity = "${service.id}:${service.model(appSettings).orEmpty()}$moxhiSuffix"
        val cacheKey = translationCacheKey(engineIdentity, sourceLang.bcp47, targetTag, text)

        resolvedCache[cacheKey]?.let { hit ->
            if (sessionKey != null) sessionCache[sessionKey] = SessionCacheEntry(engineIdentity, hit)
            return hit
        }

        val dbHit = withContext(Dispatchers.IO) { webNovel.dao.getTranslation(cacheKey) }
        if (!dbHit.isNullOrBlank()) {
            putMemory(cacheKey, dbHit, sessionKey, engineIdentity)
            return dbHit
        }

        val existingFlight = inFlight[cacheKey]
        if (existingFlight != null) {
            val res = existingFlight.await()
            if (res != null && sessionKey != null) {
                sessionCache[sessionKey] = SessionCacheEntry(engineIdentity, res)
            }
            return res
        }

        lateinit var deferred: Deferred<String?>
        deferred = webNovel.scope.async(start = CoroutineStart.LAZY) {
            try {
                val result = concurrencyGate.withPermit {
                    // Re-check DB in case an identical concurrent request just wrote it.
                    resolvedCache[cacheKey]?.let { return@withPermit it }
                    withContext(Dispatchers.IO) {
                        webNovel.dao.getTranslation(cacheKey)?.takeIf { it.isNotBlank() }
                    }?.let { return@withPermit it }

                    withTimeout(TRANSLATE_TIMEOUT_MS) {
                        if (multiline) {
                            val parts = splitDescriptionForTranslation(text)
                            if (parts.isEmpty()) {
                                null
                            } else {
                                val translatedParts = parts.map { part ->
                                    val prepared = withContext(Dispatchers.IO) {
                                        prepareInput(part, sourceLang, service)
                                    }
                                    val raw = feature.translate(
                                        service = service,
                                        passage = prepared,
                                        source = sourceLang.bcp47,
                                        target = targetTag,
                                    )
                                    cleanOutput(prepared, raw)
                                }
                                translatedParts.filter { it.isNotEmpty() }.joinToString("\n").ifBlank { null }
                            }
                        } else {
                            val prepared = withContext(Dispatchers.IO) {
                                prepareInput(text.trim(), sourceLang, service)
                            }
                            val raw = feature.translate(
                                service = service,
                                passage = prepared,
                                source = sourceLang.bcp47,
                                target = targetTag,
                            )
                            cleanOutput(prepared, raw).ifBlank { null }
                        }
                    }
                }
                if (result != null) {
                    withContext(Dispatchers.IO) {
                        webNovel.dao.upsertTranslation(
                            WebTranslationEntity(
                                cacheKey = cacheKey,
                                translatedText = result,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                        if (dbInsertCounter.incrementAndGet() % DB_PRUNE_INTERVAL == 0) {
                            webNovel.dao.pruneTranslations(MAX_DB_TRANSLATIONS)
                        }
                    }
                    putMemory(cacheKey, result, sessionKey, engineIdentity)
                }
                result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                inFlight.remove(cacheKey, deferred)
            }
        }
        val winner = inFlight.putIfAbsent(cacheKey, deferred)
        return if (winner != null) {
            deferred.cancel()
            val res = winner.await()
            if (res != null && sessionKey != null) {
                sessionCache[sessionKey] = SessionCacheEntry(engineIdentity, res)
            }
            res
        } else {
            deferred.start()
            deferred.await()
        }
    }

    private fun prepareInput(
        input: String,
        sourceLang: SourceLanguage,
        service: TranslationService,
    ): String {
        if (sourceLang == SourceLanguage.ZH && service.id == MoxhiTranslationService.ID) {
            return t2sConverter?.convertText(input) ?: input
        }
        return input
    }

    private fun cleanOutput(source: String, raw: String): String {
        var out = raw.trim()
        if (out.isEmpty()) return ""
        val srcTrimmed = source.trim()
        for ((open, close) in QUOTE_PAIRS) {
            if (out.length >= 2 &&
                out.first() == open &&
                out.last() == close &&
                !(srcTrimmed.startsWith(open) && srcTrimmed.endsWith(close))
            ) {
                out = out.substring(1, out.length - 1).trim()
            }
        }
        return out
    }

    private fun putMemory(
        cacheKey: String,
        value: String,
        sessionKey: String?,
        engineIdentity: String,
    ) {
        if (resolvedCache.size >= MAX_MEM_ENTRIES) {
            resolvedCache.clear()
        }
        resolvedCache[cacheKey] = value
        if (sessionKey != null) {
            if (sessionCache.size >= MAX_MEM_ENTRIES) {
                sessionCache.clear()
            }
            sessionCache[sessionKey] = SessionCacheEntry(engineIdentity, value)
        }
    }

    private suspend fun pairStateFor(
        service: TranslationService,
        sourceTag: String,
        targetTag: String,
    ): PairState {
        val map = runCatching { service.targets(sourceTag) }.getOrNull()
            ?: runCatching { service.targets(sourceTag.substringBefore('-')) }.getOrNull()
            ?: return PairState.Ready
        map.entries.firstOrNull { (k, _) -> TranslationLanguages.same(k, targetTag) }?.let {
            return it.value
        }
        return PairState.Unsupported
    }

    private data class SessionCacheEntry(
        val engineIdentity: String,
        val translated: String,
    )

    companion object {
        private const val TRAD_SIMP_ASSET = "mymoxhimt/trad_simp.txt"
        private const val TRANSLATE_TIMEOUT_MS = 12_000L
        private const val MAX_MEM_ENTRIES = 2_000
        private const val MAX_DB_TRANSLATIONS = 5_000
        private const val DB_PRUNE_INTERVAL = 100
        private val QUOTE_PAIRS = listOf(
            '"' to '"',
            '“' to '”',
            '《' to '》',
            '「' to '」',
        )
    }
}

internal data class DisplayTranslateSnapshot(
    val targetPref: String,
    val zhProvider: String,
    val otherProvider: String,
    val appProvider: String?,
    val appTarget: String?,
    val appSettingsLoaded: Boolean,
    val moxhiModel: String,
    val moxhiContext: Boolean,
    val moxhiTermsRevision: Int,
    val cacheEpoch: Int,
    val textFixRevision: Int,
) {
    fun sessionKey(text: String, sourceLang: SourceLanguage, multiline: Boolean): String =
        displaySessionKey(
            sourceLang = sourceLang,
            targetPref = targetPref,
            zhProvider = zhProvider,
            otherProvider = otherProvider,
            appProvider = appProvider,
            appTarget = appTarget,
            moxhiModel = moxhiModel,
            moxhiContext = moxhiContext,
            moxhiTermsRevision = moxhiTermsRevision,
            cacheEpoch = cacheEpoch,
            multiline = multiline,
            text = text,
        )
}

internal val LocalDisplayTranslateSnapshot = staticCompositionLocalOf<DisplayTranslateSnapshot?> { null }

@Composable
internal fun rememberDisplayTranslateSnapshot(webNovel: WebNovel): DisplayTranslateSnapshot {
    val context = LocalContext.current
    val targetPref by webNovel.prefs.displayTargetLang.collectAsState()
    val zhProvider by webNovel.prefs.zhDisplayProvider.collectAsState()
    val otherProvider by webNovel.prefs.otherDisplayProvider.collectAsState()
    val appSettings by context.container.appSettings.settings.collectAsState(initial = null)
    val moxhiPrefs = remember(context) { MoxhiPreferences(context.applicationContext) }
    val moxhiModel by moxhiPrefs.modelChoice.collectAsState()
    val moxhiContext by moxhiPrefs.contextWindow.collectAsState()
    val moxhiTermsRevision by moxhiPrefs.termsRevision.collectAsState()
    val cacheEpoch by webNovel.displayTranslator.cacheEpoch.collectAsState()
    val textFixStore = remember(context) { TextFix.get(context.applicationContext) }
    val textFixRevision by textFixStore.revision.collectAsState()

    return remember(
        targetPref,
        zhProvider,
        otherProvider,
        appSettings,
        moxhiModel,
        moxhiContext,
        moxhiTermsRevision,
        cacheEpoch,
        textFixRevision,
    ) {
        DisplayTranslateSnapshot(
            targetPref = targetPref,
            zhProvider = zhProvider,
            otherProvider = otherProvider,
            appProvider = appSettings?.translationProvider,
            appTarget = appSettings?.translationTarget,
            appSettingsLoaded = appSettings != null,
            moxhiModel = moxhiModel.name,
            moxhiContext = moxhiContext,
            moxhiTermsRevision = moxhiTermsRevision,
            cacheEpoch = cacheEpoch,
            textFixRevision = textFixRevision,
        )
    }
}

@Composable
internal fun rememberTranslatedText(
    webNovel: WebNovel,
    text: String,
    sourceLang: SourceLanguage,
    enabled: Boolean,
    multiline: Boolean = false,
): String? {
    if (!enabled || text.isBlank()) return null
    val context = LocalContext.current
    val snapshot = LocalDisplayTranslateSnapshot.current ?: rememberDisplayTranslateSnapshot(webNovel)
    val textFixStore = remember(context) { TextFix.get(context.applicationContext) }

    val sessionKey = remember(text, sourceLang, multiline, snapshot) {
        snapshot.sessionKey(text, sourceLang, multiline)
    }
    var translated by remember(sessionKey) {
        mutableStateOf(webNovel.displayTranslator.peekSession(sessionKey))
    }

    LaunchedEffect(sessionKey, snapshot.appSettingsLoaded) {
        if (!snapshot.appSettingsLoaded) return@LaunchedEffect
        translated = webNovel.displayTranslator.translate(
            context = context,
            text = text,
            sourceLang = sourceLang,
            multiline = multiline,
            sessionKey = sessionKey,
        )
    }

    return remember(translated, snapshot.textFixRevision) {
        translated?.let { textFixStore.correctTranslation(it, null) }
    }
}
