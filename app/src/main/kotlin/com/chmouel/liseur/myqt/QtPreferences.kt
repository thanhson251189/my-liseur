package com.chmouel.liseur.myqt

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fork-isolated preferences for QT Translator, kept out of upstream DataStore
 * so backup/sync stays untouched. Every instance shares live [StateFlow]s.
 */
internal class QtPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modeState = sharedMode(prefs)
    private val styleState = sharedStyle(prefs)
    private val useExtendedNamesState = sharedBool(prefs, KEY_USE_EXTENDED_NAMES, true)
    private val dropParticlesState = sharedBool(prefs, KEY_DROP_PARTICLES, true)
    private val bilingualState = sharedBool(prefs, KEY_BILINGUAL, false)
    private val italicDialogueState = sharedBool(prefs, KEY_ITALIC_DIALOGUE, false)
    private val overrideRevisionState = sharedInt(prefs, KEY_OVERRIDE_REVISION, 0)
    private val settingsRevisionState = sharedInt(prefs, KEY_SETTINGS_REVISION, 0)

    val mode: StateFlow<QtMode> get() = modeState.asStateFlow()
    val style: StateFlow<QtStyle> get() = styleState.asStateFlow()
    val useExtendedNames: StateFlow<Boolean> get() = useExtendedNamesState.asStateFlow()
    val dropParticles: StateFlow<Boolean> get() = dropParticlesState.asStateFlow()
    val bilingual: StateFlow<Boolean> get() = bilingualState.asStateFlow()
    val italicDialogue: StateFlow<Boolean> get() = italicDialogueState.asStateFlow()
    val overrideRevision: StateFlow<Int> get() = overrideRevisionState.asStateFlow()
    val settingsRevision: StateFlow<Int> get() = settingsRevisionState.asStateFlow()

    fun options(): QtOptions = QtOptions(
        mode = modeState.value,
        style = styleState.value,
        useExtendedNames = useExtendedNamesState.value,
        dropParticles = dropParticlesState.value,
    )

    fun setMode(value: QtMode) {
        prefs.edit().putString(KEY_MODE, value.name).apply()
        modeState.value = value
        bumpSettingsRevision()
    }

    fun setStyle(value: QtStyle) {
        prefs.edit().putString(KEY_STYLE, value.name).apply()
        styleState.value = value
        bumpSettingsRevision()
    }

    fun setUseExtendedNames(value: Boolean) {
        writeBool(useExtendedNamesState, KEY_USE_EXTENDED_NAMES, value)
        bumpSettingsRevision()
    }

    fun setDropParticles(value: Boolean) {
        writeBool(dropParticlesState, KEY_DROP_PARTICLES, value)
        bumpSettingsRevision()
    }

    fun setBilingual(value: Boolean) {
        writeBool(bilingualState, KEY_BILINGUAL, value)
        bumpSettingsRevision()
    }

    fun setItalicDialogue(value: Boolean) {
        writeBool(italicDialogueState, KEY_ITALIC_DIALOGUE, value)
        bumpSettingsRevision()
    }

    @Synchronized
    fun bumpOverrideRevision() {
        val nextOv = overrideRevisionState.value + 1
        val nextSet = settingsRevisionState.value + 1
        prefs.edit()
            .putInt(KEY_OVERRIDE_REVISION, nextOv)
            .putInt(KEY_SETTINGS_REVISION, nextSet)
            .apply()
        overrideRevisionState.value = nextOv
        settingsRevisionState.value = nextSet
    }

    @Synchronized
    private fun bumpSettingsRevision() {
        val next = settingsRevisionState.value + 1
        prefs.edit().putInt(KEY_SETTINGS_REVISION, next).apply()
        settingsRevisionState.value = next
    }

    private fun writeBool(state: MutableStateFlow<Boolean>, key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
        state.value = value
    }

    private companion object {
        const val PREFS_NAME = "myqt"
        const val KEY_MODE = "mode"
        const val KEY_STYLE = "style"
        const val KEY_USE_EXTENDED_NAMES = "use_extended_names"
        const val KEY_DROP_PARTICLES = "drop_particles"
        const val KEY_BILINGUAL = "bilingual"
        const val KEY_ITALIC_DIALOGUE = "italic_dialogue"
        const val KEY_OVERRIDE_REVISION = "override_revision"
        const val KEY_SETTINGS_REVISION = "settings_revision"

        private var sharedModeState: MutableStateFlow<QtMode>? = null
        private var sharedStyleState: MutableStateFlow<QtStyle>? = null
        private val boolStates = HashMap<String, MutableStateFlow<Boolean>>()
        private val intStates = HashMap<String, MutableStateFlow<Int>>()

        @Synchronized
        private fun sharedMode(prefs: SharedPreferences): MutableStateFlow<QtMode> =
            sharedModeState ?: MutableStateFlow(
                runCatching { QtMode.valueOf(prefs.getString(KEY_MODE, null) ?: "") }
                    .getOrDefault(QtMode.VIETPHRASE),
            ).also { sharedModeState = it }

        @Synchronized
        private fun sharedStyle(prefs: SharedPreferences): MutableStateFlow<QtStyle> =
            sharedStyleState ?: MutableStateFlow(
                runCatching { QtStyle.valueOf(prefs.getString(KEY_STYLE, null) ?: "") }
                    .getOrDefault(QtStyle.CLASSIC),
            ).also { sharedStyleState = it }

        @Synchronized
        private fun sharedBool(prefs: SharedPreferences, key: String, default: Boolean): MutableStateFlow<Boolean> =
            boolStates.getOrPut(key) { MutableStateFlow(prefs.getBoolean(key, default)) }

        @Synchronized
        private fun sharedInt(prefs: SharedPreferences, key: String, default: Int): MutableStateFlow<Int> =
            intStates.getOrPut(key) { MutableStateFlow(prefs.getInt(key, default)) }
    }
}
