package com.chmouel.liseur.mypretranslate

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fork-only switches for chapter pre-translation, stored separately from
 * upstream settings so backup/sync never sees them. Every instance shares one
 * live `StateFlow` per preference across settings and reader screens.
 */
internal class PreTranslatePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modeState = sharedMode(prefs)
    private val aheadState = sharedAhead(prefs)
    private val onDeviceOnlyState = sharedOnDeviceOnly(prefs)

    val mode: StateFlow<PreTranslateMode> get() = modeState.asStateFlow()
    val aheadChapters: StateFlow<Int> get() = aheadState.asStateFlow()
    val onDeviceOnly: StateFlow<Boolean> get() = onDeviceOnlyState.asStateFlow()

    fun setMode(value: PreTranslateMode) {
        prefs.edit().putString(KEY_MODE, value.name).apply()
        modeState.value = value
    }

    fun setAheadChapters(value: Int) {
        val clamped = value.coerceIn(MIN_AHEAD_CHAPTERS, MAX_AHEAD_CHAPTERS)
        prefs.edit().putInt(KEY_AHEAD_CHAPTERS, clamped).apply()
        aheadState.value = clamped
    }

    fun setOnDeviceOnly(value: Boolean) {
        prefs.edit().putBoolean(KEY_ON_DEVICE_ONLY, value).apply()
        onDeviceOnlyState.value = value
    }

    companion object {
        private const val PREFS_NAME = "mypretranslate"
        private const val KEY_MODE = "mode"
        private const val KEY_AHEAD_CHAPTERS = "ahead_chapters"
        private const val KEY_ON_DEVICE_ONLY = "on_device_only"

        const val DEFAULT_AHEAD_CHAPTERS = 5
        const val MIN_AHEAD_CHAPTERS = 1
        const val MAX_AHEAD_CHAPTERS = 20

        private var sharedModeState: MutableStateFlow<PreTranslateMode>? = null
        private var sharedAheadState: MutableStateFlow<Int>? = null
        private var sharedOnDeviceOnlyState: MutableStateFlow<Boolean>? = null

        @Synchronized
        private fun sharedMode(prefs: SharedPreferences): MutableStateFlow<PreTranslateMode> =
            sharedModeState ?: MutableStateFlow(
                runCatching {
                    PreTranslateMode.valueOf(prefs.getString(KEY_MODE, null) ?: "")
                }.getOrDefault(PreTranslateMode.AHEAD_CHAPTERS),
            ).also { sharedModeState = it }

        @Synchronized
        private fun sharedAhead(prefs: SharedPreferences): MutableStateFlow<Int> =
            sharedAheadState ?: MutableStateFlow(
                prefs.getInt(KEY_AHEAD_CHAPTERS, DEFAULT_AHEAD_CHAPTERS)
                    .coerceIn(MIN_AHEAD_CHAPTERS, MAX_AHEAD_CHAPTERS),
            ).also { sharedAheadState = it }

        @Synchronized
        private fun sharedOnDeviceOnly(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedOnDeviceOnlyState ?: MutableStateFlow(
                prefs.getBoolean(KEY_ON_DEVICE_ONLY, true),
            ).also { sharedOnDeviceOnlyState = it }
    }
}
