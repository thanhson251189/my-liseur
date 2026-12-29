package com.chmouel.liseur.mywebnovel

import android.content.Context
import android.util.Log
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
import com.chmouel.liseur.myenmt.EnMtPreferences
import com.chmouel.liseur.mymlkit.MlKitForkPreferences
import com.chmouel.liseur.mymoxhimt.MoxhiPreferences
import com.chmouel.liseur.mymoxhimt.MoxhiTextConverter
import com.chmouel.liseur.mymoxhimt.MoxhiTranslationService
import com.chmouel.liseur.myqt.QtPreferences
import com.chmouel.liseur.myqt.QtTranslationService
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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
    sourceTagOverride: String? = null,
): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return false
    val sourceTag = sourceTagOverride ?: sourceLang.bcp47
    if (TranslationLanguages.same(sourceTag, targetTag)) return false
    return trimmed.any { it.isLetter() }
}

internal val ZH_TO_VI_ONLY_DISPLAY_PROVIDERS = setOf(
    QtTranslationService.ID,
    MoxhiTranslationService.ID,
)

private val ZH_VI_AUTO_DISPLAY_ORDER = listOf(
    QtTranslationService.ID,
    MoxhiTranslationService.ID,
    "mlkit",
    ServerSettings.DEVICE_TRANSLATION_PROVIDER,
)

private val OTHER_AUTO_DISPLAY_ORDER = listOf(
    "mlkit",
    ServerSettings.DEVICE_TRANSLATION_PROVIDER,
)

/**
 * Pure priority order of service IDs for translating display text of a source in [sourceLang]
 * into [targetTag], decoupled from the reader's `translationProvider` so browsing never silently
 * calls cloud/API translators.
 */
internal fun selectDisplayServiceIds(
    sourceLang: SourceLanguage,
    targetTag: String,
    chosenZhProvider: String,
    chosenOtherProvider: String,
    availableIds: List<String>,
): List<String> {
    val explicit = if (sourceLang == SourceLanguage.ZH) chosenZhProvider else chosenOtherProvider
    if (explicit.isNotBlank()) {
        return if (explicit in availableIds) listOf(explicit) else emptyList()
    }

    val isZhToVi = sourceLang == SourceLanguage.ZH && TranslationLanguages.same(targetTag, "vi")
    val preferredOrder = if (isZhToVi) ZH_VI_AUTO_DISPLAY_ORDER else OTHER_AUTO_DISPLAY_ORDER
    return preferredOrder.filter { it in availableIds }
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
    appTarget: String?,
    moxhiModel: String,
    moxhiContext: Boolean,
    moxhiTermsRevision: Int,
    cacheEpoch: Int,
    multiline: Boolean,
    text: String,
    qtRevision: Int = 0,
    enMtModelRevision: Int = 0,
    mlKitModelRevision: Int = 0,
    appModelFingerprint: String = "",
    sourceTagOverride: String? = null,
): String {
    val sourceKey = if (sourceTagOverride != null && sourceTagOverride != sourceLang.bcp47) {
        "${sourceLang.name}:$sourceTagOverride"
    } else {
        sourceLang.name
    }
    return "$sourceKey|$targetPref|$zhProvider|$otherProvider|${appTarget.orEmpty()}|$moxhiModel|$moxhiContext|$moxhiTermsRevision|$qtRevision|$enMtModelRevision|$mlKitModelRevision|$appModelFingerprint|$cacheEpoch|$multiline|${text.trim()}"
}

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

internal data class MultilineTranslationOutcome(
    val text: String?,
    val complete: Boolean,
)

/**
 * Translates synopsis paragraphs independently so one failed or timed-out line
 * (or a punctuation-only divider such as `"……"`) never discards the rest.
 */
internal suspend fun translateDescriptionParts(
    parts: List<String>,
    sourceLang: SourceLanguage,
    targetTag: String,
    translatePart: suspend (String) -> String?,
): MultilineTranslationOutcome {
    if (parts.isEmpty()) return MultilineTranslationOutcome(text = null, complete = false)
    val out = ArrayList<String>(parts.size)
    var anyTranslated = false
    var allSucceeded = true
    for (part in parts) {
        if (!needsDisplayTranslation(part, sourceLang, targetTag)) {
            out += part
            continue
        }
        val translated = try {
            translatePart(part)
        } catch (_: TimeoutCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val clean = translated?.trim().orEmpty()
        if (clean.isNotEmpty()) {
            out += clean
            anyTranslated = true
        } else {
            out += part
            allSucceeded = false
        }
    }
    if (!anyTranslated) return MultilineTranslationOutcome(text = null, complete = false)
    return MultilineTranslationOutcome(
        text = out.joinToString("\n\n").ifBlank { null },
        complete = allSucceeded,
    )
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
    private val inFlight = ConcurrentHashMap<String, Flight>()
    private val concurrencyGate = Semaphore(permits = 2)
    private val _cacheEpoch = MutableStateFlow(0)
    private val _translationRevision = MutableStateFlow(0)
    private val dbInsertCounter = AtomicInteger(0)
    private val moxhiPrefs: MoxhiPreferences by lazy { MoxhiPreferences(webNovel.appContext) }
    val cacheEpoch: StateFlow<Int> get() = _cacheEpoch.asStateFlow()
    /** Bumped when a session translation becomes available so derived UI can refresh. */
    val translationRevision: StateFlow<Int> get() = _translationRevision.asStateFlow()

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
            .filter { it.id !in ZH_TO_VI_ONLY_DISPLAY_PROVIDERS }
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
        val orderedIds = selectDisplayServiceIds(
            sourceLang = sourceLang,
            targetTag = targetTag,
            chosenZhProvider = webNovel.prefs.zhDisplayProvider.value,
            chosenOtherProvider = webNovel.prefs.otherDisplayProvider.value,
            availableIds = feature.services.map { it.id },
        )
        val byId = feature.services.associateBy { it.id }
        var needsDownloadLabel: Int? = null
        for (id in orderedIds) {
            val service = byId[id] ?: continue
            val ready = serviceReady(service)
            val state = resolvePairState(service, sourceLang.bcp47, targetTag)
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

    internal suspend fun effectiveService(
        context: Context,
        sourceLang: SourceLanguage,
        sourceTagOverride: String? = null,
    ): TranslationService? = selectedService(context, effectiveTargetTag(context), sourceLang, sourceTagOverride)

    private suspend fun selectedService(
        context: Context,
        targetTag: String,
        sourceLang: SourceLanguage,
        sourceTagOverride: String? = null,
    ): TranslationService? {
        val sourceTag = sourceTagOverride ?: sourceLang.bcp47
        if (TranslationLanguages.same(sourceTag, targetTag)) return null
        val feature = context.container.translate as? ServiceTranslate ?: return null
        val orderedIds = selectDisplayServiceIds(
            sourceLang = sourceLang,
            targetTag = targetTag,
            chosenZhProvider = webNovel.prefs.zhDisplayProvider.value,
            chosenOtherProvider = webNovel.prefs.otherDisplayProvider.value,
            availableIds = feature.services.map { it.id },
        )
        val byId = feature.services.associateBy { it.id }
        return orderedIds.firstNotNullOfOrNull { id ->
            val candidate = byId[id] ?: return@firstNotNullOfOrNull null
            val ready = serviceReady(candidate)
            if (ready && resolvePairState(candidate, sourceTag, targetTag) == PairState.Ready) {
                candidate
            } else {
                null
            }
        }
    }

    internal suspend fun translate(
        context: Context,
        text: String,
        sourceLang: SourceLanguage,
        multiline: Boolean = false,
        sessionKey: String? = null,
        sourceTagOverride: String? = null,
    ): String? {
        val targetTag = effectiveTargetTag(context)
        val sourceTag = sourceTagOverride ?: sourceLang.bcp47
        if (!needsDisplayTranslation(text, sourceLang, targetTag, sourceTagOverride)) return null

        val feature = context.container.translate as? ServiceTranslate ?: return null
        val service = selectedService(context, targetTag, sourceLang, sourceTagOverride) ?: return null
        val appSettings = context.container.appSettings.settings.first()
        val moxhiSuffix = if (service.id == MoxhiTranslationService.ID) {
            ":ctx=${moxhiPrefs.contextWindow.value}:terms=${moxhiPrefs.termsRevision.value}"
        } else {
            ""
        }
        val engineIdentity = "${service.id}:${service.model(appSettings).orEmpty()}$moxhiSuffix"
        val cacheKey = translationCacheKey(engineIdentity, sourceTag, targetTag, text)

        resolvedCache[cacheKey]?.let { hit ->
            if (sessionKey != null) {
                sessionCache[sessionKey] = SessionCacheEntry(engineIdentity, hit)
                bumpTranslationRevision()
            }
            return hit
        }

        val dbHit = withContext(Dispatchers.IO) { webNovel.dao.getTranslation(cacheKey) }
        if (!dbHit.isNullOrBlank()) {
            putMemory(cacheKey, dbHit, sessionKey, engineIdentity)
            return dbHit
        }

        // One shared flight per cache key, alive only while someone waits for it: scrolling
        // cancels the callers, and an unowned flight would otherwise stay queued on the gate
        // and keep spending API quota.
        while (true) {
            resolvedCache[cacheKey]?.let { hit ->
                rememberSession(sessionKey, engineIdentity, cacheKey, hit)
                return hit
            }
            val existing = inFlight[cacheKey]
            if (existing != null) {
                if (!joinFlight(existing)) {
                    inFlight.remove(cacheKey, existing)
                    continue
                }
                return try {
                    val res = existing.deferred.await()
                    rememberSession(sessionKey, engineIdentity, cacheKey, res)
                    res
                } finally {
                    leaveFlight(cacheKey, existing)
                }
            }

            lateinit var flight: Flight
            val deferred = webNovel.scope.async(start = CoroutineStart.LAZY) {
                try {
                    val runUncached: suspend () -> Pair<String?, Boolean> = {
                        // Re-check DB in case an identical concurrent request just wrote it.
                        resolvedCache[cacheKey]?.let { it to true }
                            ?: withContext(Dispatchers.IO) {
                                webNovel.dao.getTranslation(cacheKey)?.takeIf { it.isNotBlank() }
                            }?.let { it to true }
                            ?: if (multiline) {
                                val parts = splitDescriptionForTranslation(text)
                                val outcome = translateDescriptionParts(parts, sourceLang, targetTag) { part ->
                                    withTimeout(TRANSLATE_TIMEOUT_MS) {
                                        val prepared = withContext(Dispatchers.IO) {
                                            prepareInput(part, sourceLang, service)
                                        }
                                        val raw = feature.translate(
                                            service = service,
                                            passage = prepared,
                                            source = sourceTag,
                                            target = targetTag,
                                        )
                                        cleanOutput(prepared, raw).ifBlank { null }
                                    }
                                }
                                outcome.text to outcome.complete
                            } else {
                                val single = try {
                                    withTimeout(TRANSLATE_TIMEOUT_MS) {
                                        val prepared = withContext(Dispatchers.IO) {
                                            prepareInput(text.trim(), sourceLang, service)
                                        }
                                        val raw = feature.translate(
                                            service = service,
                                            passage = prepared,
                                            source = sourceTag,
                                            target = targetTag,
                                        )
                                        cleanOutput(prepared, raw).ifBlank { null }
                                    }
                                } catch (_: TimeoutCancellationException) {
                                    // A single slow line leaves the item untranslated instead of
                                    // cancelling the caller's composition coroutine.
                                    null
                                }
                                single to (single != null)
                            }
                    }
                    val (result, shouldCache) = if (service.id == QtTranslationService.ID) {
                        runUncached()
                    } else {
                        concurrencyGate.withPermit { runUncached() }
                    }
                    if (result != null && shouldCache) {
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
                } catch (e: Exception) {
                    Log.w(TAG, "Display translation failed; showing the original", e)
                    null
                } finally {
                    inFlight.remove(cacheKey, flight)
                }
            }
            flight = Flight(deferred, waiters = 1)
            if (inFlight.putIfAbsent(cacheKey, flight) != null) {
                deferred.cancel()
                continue
            }
            deferred.start()
            return try {
                val res = deferred.await()
                rememberSession(sessionKey, engineIdentity, cacheKey, res)
                res
            } finally {
                leaveFlight(cacheKey, flight)
            }
        }
    }

    private suspend fun serviceReady(service: TranslationService): Boolean = try {
        service.configured.first()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private class Flight(val deferred: Deferred<String?>, waiters: Int = 0) {
        var waiters = waiters
        var abandoned = false
    }

    private fun joinFlight(flight: Flight): Boolean = synchronized(flight) {
        if (flight.abandoned || flight.deferred.isCompleted) {
            false
        } else {
            flight.waiters++
            true
        }
    }

    private fun leaveFlight(cacheKey: String, flight: Flight) {
        val cancel = synchronized(flight) {
            flight.waiters = (flight.waiters - 1).coerceAtLeast(0)
            if (flight.waiters == 0 && !flight.deferred.isCompleted) {
                flight.abandoned = true
                true
            } else {
                false
            }
        }
        if (cancel) {
            // A cancelled LAZY flight never runs its body, so its finally cannot clean the map.
            inFlight.remove(cacheKey, flight)
            flight.deferred.cancel()
        }
    }

    private fun rememberSession(sessionKey: String?, engineIdentity: String, cacheKey: String, result: String?) {
        if (result != null && sessionKey != null && resolvedCache.containsKey(cacheKey)) {
            sessionCache[sessionKey] = SessionCacheEntry(engineIdentity, result)
            bumpTranslationRevision()
        }
    }

    private fun prepareInput(
        input: String,
        sourceLang: SourceLanguage,
        service: TranslationService,
    ): String {
        if (sourceLang == SourceLanguage.ZH && service.id in ZH_TO_VI_ONLY_DISPLAY_PROVIDERS) {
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
            bumpTranslationRevision()
        }
    }

    private fun bumpTranslationRevision() {
        _translationRevision.update { it + 1 }
    }

    private data class SessionCacheEntry(
        val engineIdentity: String,
        val translated: String,
    )

    companion object {
        private const val TAG = "WebNovelDisplay"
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
    val appTarget: String?,
    val appSettingsLoaded: Boolean,
    val moxhiModel: String,
    val moxhiContext: Boolean,
    val moxhiTermsRevision: Int,
    val qtRevision: Int,
    val cacheEpoch: Int,
    val textFixRevision: Int,
    val enMtModelRevision: Int = 0,
    val mlKitModelRevision: Int = 0,
    val appModelFingerprint: String = "",
) {
    fun sessionKey(
        text: String,
        sourceLang: SourceLanguage,
        multiline: Boolean,
        sourceTagOverride: String? = null,
    ): String =
        displaySessionKey(
            sourceLang = sourceLang,
            targetPref = targetPref,
            zhProvider = zhProvider,
            otherProvider = otherProvider,
            appTarget = appTarget,
            moxhiModel = moxhiModel,
            moxhiContext = moxhiContext,
            moxhiTermsRevision = moxhiTermsRevision,
            cacheEpoch = cacheEpoch,
            multiline = multiline,
            text = text,
            qtRevision = qtRevision,
            enMtModelRevision = enMtModelRevision,
            mlKitModelRevision = mlKitModelRevision,
            appModelFingerprint = appModelFingerprint,
            sourceTagOverride = sourceTagOverride,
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
    val qtPrefs = remember(context) { QtPreferences(context.applicationContext) }
    val qtRevision by qtPrefs.settingsRevision.collectAsState()
    val enMtPrefs = remember(context) { EnMtPreferences(context.applicationContext) }
    val enMtModelRevision by enMtPrefs.modelRevision.collectAsState()
    val mlKitPrefs = remember(context) { MlKitForkPreferences(context.applicationContext) }
    val mlKitModelRevision by mlKitPrefs.modelRevision.collectAsState()
    val cacheEpoch by webNovel.displayTranslator.cacheEpoch.collectAsState()
    val textFixStore = remember(context) { TextFix.get(context.applicationContext) }
    val textFixRevision by textFixStore.revision.collectAsState()
    val appModelFingerprint = remember(appSettings) {
        val s = appSettings ?: return@remember ""
        val serverModels = s.translationStates.entries
            .sortedBy { it.key }
            .joinToString(",") { (id, state) -> "$id=${state.model.orEmpty()}" }
        "${s.translationGeminiModel.orEmpty()}|${s.translationServer.orEmpty()}|$serverModels"
    }

    return remember(
        targetPref,
        zhProvider,
        otherProvider,
        appSettings,
        moxhiModel,
        moxhiContext,
        moxhiTermsRevision,
        qtRevision,
        enMtModelRevision,
        mlKitModelRevision,
        appModelFingerprint,
        cacheEpoch,
        textFixRevision,
    ) {
        DisplayTranslateSnapshot(
            targetPref = targetPref,
            zhProvider = zhProvider,
            otherProvider = otherProvider,
            appTarget = appSettings?.translationTarget,
            appSettingsLoaded = appSettings != null,
            moxhiModel = moxhiModel.name,
            moxhiContext = moxhiContext,
            moxhiTermsRevision = moxhiTermsRevision,
            qtRevision = qtRevision,
            cacheEpoch = cacheEpoch,
            textFixRevision = textFixRevision,
            enMtModelRevision = enMtModelRevision,
            mlKitModelRevision = mlKitModelRevision,
            appModelFingerprint = appModelFingerprint,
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

internal suspend fun resolvePairState(
    service: TranslationService,
    sourceTag: String,
    targetTag: String,
): PairState {
    suspend fun targetsOrNull(tag: String): Map<String, PairState>? = try {
        service.targets(tag)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    val map = targetsOrNull(sourceTag) ?: targetsOrNull(sourceTag.substringBefore('-')) ?: return PairState.Ready
    map.entries.firstOrNull { (k, _) -> TranslationLanguages.same(k, targetTag) }?.let {
        return it.value
    }
    return PairState.Unsupported
}
