package com.chmouel.liseur.mymoxhimt

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * This fork's own switches, kept out of the upstream settings store so a
 * backup or sync from the original app never has to know them.
 *
 * Every instance shares one flow per switch: the settings screen, the
 * translation sheet and the reader each make their own instance, and a
 * toggle written through one must be seen by the others at once.
 */
internal class MoxhiPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mymoxhimt", Context.MODE_PRIVATE)
    private val bilingualState = sharedBilingual(prefs)
    private val simplifyReadingState = sharedSimplifyReading(prefs)
    private val italicDialogueState = sharedItalicDialogue(prefs)
    private val modelChoiceState = sharedModelChoice(prefs)

    /** Whether the translation sheet shows the original sentence above the translation. */
    val bilingual: StateFlow<Boolean> get() = bilingualState.asStateFlow()

    fun setBilingual(value: Boolean) {
        prefs.edit().putBoolean(KEY_BILINGUAL, value).apply()
        bilingualState.value = value
    }

    /** Whether traditional Chinese books open in simplified characters. On by default. */
    val simplifyReading: StateFlow<Boolean> get() = simplifyReadingState.asStateFlow()

    fun setSimplifyReading(value: Boolean) {
        prefs.edit().putBoolean(KEY_SIMPLIFY_READING, value).apply()
        simplifyReadingState.value = value
    }

    /** Whether quoted dialogue is wrapped in real italics on translated pages. Off by default. */
    val italicDialogue: StateFlow<Boolean> get() = italicDialogueState.asStateFlow()

    fun setItalicDialogue(value: Boolean) {
        prefs.edit().putBoolean(KEY_ITALIC_DIALOGUE, value).apply()
        italicDialogueState.value = value
    }

    /** Which downloadable model set translates and is shown in settings. NEW (MoxhiMT-60) by default. */
    val modelChoice: StateFlow<MoxhiModelSet> get() = modelChoiceState.asStateFlow()

    fun setModelChoice(value: MoxhiModelSet) {
        prefs.edit().putString(KEY_MODEL_CHOICE, value.name).apply()
        modelChoiceState.value = value
    }

    private companion object {
        const val KEY_BILINGUAL = "bilingual"
        const val KEY_SIMPLIFY_READING = "simplify_reading"
        const val KEY_ITALIC_DIALOGUE = "italic_dialogue"
        const val KEY_MODEL_CHOICE = "model_set"

        private var sharedBilingualState: MutableStateFlow<Boolean>? = null
        private var sharedSimplifyState: MutableStateFlow<Boolean>? = null
        private var sharedItalicState: MutableStateFlow<Boolean>? = null
        private var sharedModelState: MutableStateFlow<MoxhiModelSet>? = null

        @Synchronized
        private fun sharedBilingual(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedBilingualState ?: MutableStateFlow(prefs.getBoolean(KEY_BILINGUAL, true))
                .also { sharedBilingualState = it }

        @Synchronized
        private fun sharedSimplifyReading(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedSimplifyState ?: MutableStateFlow(prefs.getBoolean(KEY_SIMPLIFY_READING, true))
                .also { sharedSimplifyState = it }

        @Synchronized
        private fun sharedItalicDialogue(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedItalicState ?: MutableStateFlow(prefs.getBoolean(KEY_ITALIC_DIALOGUE, false))
                .also { sharedItalicState = it }

        @Synchronized
        private fun sharedModelChoice(prefs: SharedPreferences): MutableStateFlow<MoxhiModelSet> =
            sharedModelState ?: MutableStateFlow(
                runCatching { MoxhiModelSet.valueOf(prefs.getString(KEY_MODEL_CHOICE, null) ?: "") }
                    .getOrDefault(MoxhiModelSet.MOXHI60),
            ).also { sharedModelState = it }
    }
}
