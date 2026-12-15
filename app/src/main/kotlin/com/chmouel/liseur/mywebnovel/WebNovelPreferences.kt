package com.chmouel.liseur.mywebnovel

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal data class SourceOverrideConfig(
    val enabled: Boolean = true,
    val customBaseUrl: String? = null,
    val defaultUrlWhenEdited: String? = null,
)

internal data class EffectiveUrlResolution(
    val effectiveUrl: String,
    val isCustom: Boolean,
    val overriddenByAppUpdate: Boolean,
)

/**
 * Resolves a source's active base URL and handles automatic override when an
 * app update changes [defaultBaseUrl]. Pure function for JVM unit testing.
 */
internal fun resolveEffectiveBaseUrl(
    defaultBaseUrl: String,
    config: SourceOverrideConfig?,
): EffectiveUrlResolution {
    val custom = config?.customBaseUrl?.takeIf { it.isNotBlank() } ?: return EffectiveUrlResolution(
        effectiveUrl = defaultBaseUrl,
        isCustom = false,
        overriddenByAppUpdate = false,
    )
    val recordedDefault = config.defaultUrlWhenEdited
    if (recordedDefault != null && recordedDefault != defaultBaseUrl) {
        return EffectiveUrlResolution(
            effectiveUrl = defaultBaseUrl,
            isCustom = false,
            overriddenByAppUpdate = true,
        )
    }
    return EffectiveUrlResolution(
        effectiveUrl = custom,
        isCustom = true,
        overriddenByAppUpdate = false,
    )
}

/**
 * Preferences for the web novel module, kept separate from upstream settings
 * so backups and upstream sync never need to know about them.
 */
class WebNovelPreferences internal constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val enabledState = sharedBool(prefs, KEY_ENABLED, true)
    private val hideAdultState = sharedBool(prefs, KEY_HIDE_ADULT, true)
    private val translateQueryState = sharedBool(prefs, KEY_TRANSLATE_QUERY, false)
    private val queryTranslateProviderState = sharedString(prefs, KEY_QUERY_TRANSLATE_PROVIDER, QUERY_PROVIDER_GOOGLE_WEB)
    private val translateDisplayState = sharedBool(prefs, KEY_TRANSLATE_DISPLAY, false)
    private val displayTargetLangState = sharedString(prefs, KEY_DISPLAY_TARGET_LANG, TARGET_LANG_APP_DEFAULT)
    private val zhDisplayProviderState = sharedString(prefs, KEY_ZH_DISPLAY_PROVIDER, PROVIDER_AUTO)
    private val otherDisplayProviderState = sharedString(prefs, KEY_OTHER_DISPLAY_PROVIDER, PROVIDER_AUTO)
    private val prefetchCountState = sharedInt(prefs, KEY_PREFETCH_COUNT, DEFAULT_PREFETCH_COUNT, 0..MAX_PREFETCH_COUNT)
    private val onlineDelayState = sharedInt(prefs, KEY_ONLINE_DELAY_SEC, DEFAULT_ONLINE_DELAY_SEC, 0..MAX_DELAY_SEC)
    private val offlineDelayState = sharedInt(prefs, KEY_OFFLINE_DELAY_SEC, DEFAULT_OFFLINE_DELAY_SEC, 0..MAX_DELAY_SEC)
    private val offlineSmartState = sharedBool(prefs, KEY_OFFLINE_SMART, true)
    private val sourceConfigsState = sharedSourceConfigs(prefs)

    val enabled: StateFlow<Boolean> get() = enabledState.asStateFlow()
    val hideAdultSources: StateFlow<Boolean> get() = hideAdultState.asStateFlow()
    val translateSearchQuery: StateFlow<Boolean> get() = translateQueryState.asStateFlow()
    val queryTranslateProvider: StateFlow<String> get() = queryTranslateProviderState.asStateFlow()
    val translateDisplay: StateFlow<Boolean> get() = translateDisplayState.asStateFlow()
    val displayTargetLang: StateFlow<String> get() = displayTargetLangState.asStateFlow()
    val zhDisplayProvider: StateFlow<String> get() = zhDisplayProviderState.asStateFlow()
    val otherDisplayProvider: StateFlow<String> get() = otherDisplayProviderState.asStateFlow()
    val onlinePrefetchCount: StateFlow<Int> get() = prefetchCountState.asStateFlow()
    val onlineDelaySeconds: StateFlow<Int> get() = onlineDelayState.asStateFlow()
    val offlineDelaySeconds: StateFlow<Int> get() = offlineDelayState.asStateFlow()
    val offlineSmartThrottle: StateFlow<Boolean> get() = offlineSmartState.asStateFlow()
    internal val sourceConfigs: StateFlow<Map<String, SourceOverrideConfig>> get() = sourceConfigsState.asStateFlow()

    fun setEnabled(value: Boolean) = writeBool(enabledState, KEY_ENABLED, value)

    fun setHideAdultSources(value: Boolean) = writeBool(hideAdultState, KEY_HIDE_ADULT, value)

    fun setTranslateSearchQuery(value: Boolean) = writeBool(translateQueryState, KEY_TRANSLATE_QUERY, value)

    fun setQueryTranslateProvider(value: String) = writeString(queryTranslateProviderState, KEY_QUERY_TRANSLATE_PROVIDER, value)

    fun setTranslateDisplay(value: Boolean) = writeBool(translateDisplayState, KEY_TRANSLATE_DISPLAY, value)

    fun setDisplayTargetLang(value: String) = writeString(displayTargetLangState, KEY_DISPLAY_TARGET_LANG, value)

    fun setZhDisplayProvider(value: String) = writeString(zhDisplayProviderState, KEY_ZH_DISPLAY_PROVIDER, value)

    fun setOtherDisplayProvider(value: String) = writeString(otherDisplayProviderState, KEY_OTHER_DISPLAY_PROVIDER, value)

    fun setOnlinePrefetchCount(value: Int) =
        writeInt(prefetchCountState, KEY_PREFETCH_COUNT, value.coerceIn(0, MAX_PREFETCH_COUNT))

    fun setOnlineDelaySeconds(value: Int) =
        writeInt(onlineDelayState, KEY_ONLINE_DELAY_SEC, value.coerceIn(0, MAX_DELAY_SEC))

    fun setOfflineDelaySeconds(value: Int) =
        writeInt(offlineDelayState, KEY_OFFLINE_DELAY_SEC, value.coerceIn(0, MAX_DELAY_SEC))

    fun setOfflineSmartThrottle(value: Boolean) = writeBool(offlineSmartState, KEY_OFFLINE_SMART, value)

    fun isSourceEnabled(sourceId: String): Boolean = sourceConfigsState.value[sourceId]?.enabled ?: true

    fun setSourceEnabled(sourceId: String, enabled: Boolean) {
        updateSourceConfig(sourceId) { existing ->
            (existing ?: SourceOverrideConfig()).copy(enabled = enabled)
        }
    }

    fun effectiveBaseUrl(source: WebNovelSource): String =
        resolveEffectiveBaseUrl(source.defaultBaseUrl, sourceConfigsState.value[source.id]).effectiveUrl

    @Synchronized
    fun migrateOutdatedCustomUrls(sources: List<WebNovelSource>) {
        val current = sourceConfigsState.value
        if (current.isEmpty()) return
        val next = current.toMutableMap()
        var changed = false
        for (src in sources) {
            val cfg = next[src.id] ?: continue
            if (resolveEffectiveBaseUrl(src.defaultBaseUrl, cfg).overriddenByAppUpdate) {
                val cleared = cfg.copy(customBaseUrl = null, defaultUrlWhenEdited = null)
                if (cleared.enabled) {
                    next.remove(src.id)
                } else {
                    next[src.id] = cleared
                }
                changed = true
            }
        }
        if (changed) {
            prefs.edit().putString(KEY_SOURCE_CONFIGS, encodeSourceConfigs(next)).apply()
            sourceConfigsState.value = next
        }
    }

    fun isCustomBaseUrl(source: WebNovelSource): Boolean =
        resolveEffectiveBaseUrl(source.defaultBaseUrl, sourceConfigsState.value[source.id]).isCustom

    fun setCustomBaseUrl(source: WebNovelSource, rawUrl: String): Boolean {
        val normalized = normalizeBaseUrl(rawUrl) ?: return false
        updateSourceConfig(source.id) { existing ->
            if (normalized == source.defaultBaseUrl) {
                (existing ?: SourceOverrideConfig()).copy(customBaseUrl = null, defaultUrlWhenEdited = null)
            } else {
                (existing ?: SourceOverrideConfig()).copy(
                    customBaseUrl = normalized,
                    defaultUrlWhenEdited = source.defaultBaseUrl,
                )
            }
        }
        return true
    }

    fun resetSourceUrl(sourceId: String) {
        updateSourceConfig(sourceId) { existing ->
            existing?.copy(customBaseUrl = null, defaultUrlWhenEdited = null)
        }
    }

    @Synchronized
    fun resetAllSources() {
        prefs.edit().remove(KEY_SOURCE_CONFIGS).apply()
        sourceConfigsState.value = emptyMap()
    }

    internal fun lastMoxhiModel(): String? = prefs.getString(KEY_LAST_MOXHI_MODEL, null)

    internal fun setLastMoxhiModel(modelName: String) {
        prefs.edit().putString(KEY_LAST_MOXHI_MODEL, modelName).apply()
    }

    @Synchronized
    private fun updateSourceConfig(
        sourceId: String,
        transform: (SourceOverrideConfig?) -> SourceOverrideConfig?,
    ) {
        val next = sourceConfigsState.value.toMutableMap()
        val updated = transform(next[sourceId])
        if (updated == null || (updated.enabled && updated.customBaseUrl == null)) {
            next.remove(sourceId)
        } else {
            next[sourceId] = updated
        }
        prefs.edit().putString(KEY_SOURCE_CONFIGS, encodeSourceConfigs(next)).apply()
        sourceConfigsState.value = next
    }

    private fun writeBool(state: MutableStateFlow<Boolean>, key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
        state.value = value
    }

    private fun writeInt(state: MutableStateFlow<Int>, key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
        state.value = value
    }

    private fun writeString(state: MutableStateFlow<String>, key: String, value: String) {
        prefs.edit().putString(key, value).apply()
        state.value = value
    }

    companion object {
        private const val PREFS_NAME = "mywebnovel"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_HIDE_ADULT = "hide_adult_sources"
        private const val KEY_TRANSLATE_QUERY = "translate_search_query"
        private const val KEY_QUERY_TRANSLATE_PROVIDER = "query_translate_provider"
        private const val KEY_TRANSLATE_DISPLAY = "translate_display"
        private const val KEY_DISPLAY_TARGET_LANG = "display_target_lang"
        private const val KEY_ZH_DISPLAY_PROVIDER = "zh_display_provider"
        private const val KEY_OTHER_DISPLAY_PROVIDER = "other_display_provider"
        private const val KEY_PREFETCH_COUNT = "online_prefetch_count"
        private const val KEY_ONLINE_DELAY_SEC = "online_delay_seconds"
        private const val KEY_OFFLINE_DELAY_SEC = "offline_delay_seconds"
        private const val KEY_OFFLINE_SMART = "offline_smart_throttle"
        private const val KEY_SOURCE_CONFIGS = "source_configs"
        private const val KEY_LAST_MOXHI_MODEL = "last_moxhi_model"

        const val TARGET_LANG_APP_DEFAULT = ""
        const val PROVIDER_AUTO = ""
        const val QUERY_PROVIDER_GOOGLE_WEB = "google_web"
        const val QUERY_PROVIDER_AUTO = ""
        const val DEFAULT_PREFETCH_COUNT = 3
        const val MAX_PREFETCH_COUNT = 20
        const val DEFAULT_ONLINE_DELAY_SEC = 8
        const val DEFAULT_OFFLINE_DELAY_SEC = 1
        const val MAX_DELAY_SEC = 30

        private val boolStates = HashMap<String, MutableStateFlow<Boolean>>()
        private val intStates = HashMap<String, MutableStateFlow<Int>>()
        private val stringStates = HashMap<String, MutableStateFlow<String>>()
        private var sharedConfigs: MutableStateFlow<Map<String, SourceOverrideConfig>>? = null

        @Synchronized
        private fun sharedBool(prefs: SharedPreferences, key: String, default: Boolean): MutableStateFlow<Boolean> =
            boolStates.getOrPut(key) { MutableStateFlow(prefs.getBoolean(key, default)) }

        @Synchronized
        private fun sharedInt(
            prefs: SharedPreferences,
            key: String,
            default: Int,
            range: IntRange,
        ): MutableStateFlow<Int> =
            intStates.getOrPut(key) { MutableStateFlow(prefs.getInt(key, default).coerceIn(range)) }

        @Synchronized
        private fun sharedString(prefs: SharedPreferences, key: String, default: String): MutableStateFlow<String> =
            stringStates.getOrPut(key) { MutableStateFlow(prefs.getString(key, default) ?: default) }

        @Synchronized
        private fun sharedSourceConfigs(prefs: SharedPreferences): MutableStateFlow<Map<String, SourceOverrideConfig>> =
            sharedConfigs ?: MutableStateFlow(decodeSourceConfigs(prefs.getString(KEY_SOURCE_CONFIGS, null)))
                .also { sharedConfigs = it }

        internal fun encodeSourceConfigs(map: Map<String, SourceOverrideConfig>): String {
            val root = JSONObject()
            for ((id, cfg) in map) {
                val obj = JSONObject()
                obj.put("enabled", cfg.enabled)
                if (cfg.customBaseUrl != null) obj.put("customBaseUrl", cfg.customBaseUrl)
                if (cfg.defaultUrlWhenEdited != null) obj.put("defaultUrlWhenEdited", cfg.defaultUrlWhenEdited)
                root.put(id, obj)
            }
            return root.toString()
        }

        internal fun decodeSourceConfigs(raw: String?): Map<String, SourceOverrideConfig> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val root = JSONObject(raw)
                val out = LinkedHashMap<String, SourceOverrideConfig>()
                for (key in root.keys()) {
                    val obj = root.optJSONObject(key) ?: continue
                    out[key] = SourceOverrideConfig(
                        enabled = obj.optBoolean("enabled", true),
                        customBaseUrl = obj.optString("customBaseUrl", "").takeIf { it.isNotBlank() },
                        defaultUrlWhenEdited = obj.optString("defaultUrlWhenEdited", "").takeIf { it.isNotBlank() },
                    )
                }
                out
            }.getOrDefault(emptyMap())
        }
    }
}
