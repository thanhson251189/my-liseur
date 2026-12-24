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
    private val contextWindowState = sharedContextWindow(prefs)
    private val termsState = sharedTerms(prefs)
    private val termsRevisionState = sharedTermsRevision(prefs)

    /** Whether the page translation shows the original sentence above the translation (the translation sheet always shows both). */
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

    /**
     * Whether the sentences before a passage go into the model with it, so a
     * dropped Chinese subject gets read right. Off: the model is trained on
     * single sentence pairs, and a joint source costs a second decode whenever
     * it refuses to split back apart.
     */
    val contextWindow: StateFlow<Boolean> get() = contextWindowState.asStateFlow()

    fun setContextWindow(value: Boolean) {
        prefs.edit().putBoolean(KEY_CONTEXT_WINDOW, value).apply()
        contextWindowState.value = value
    }

    /** The reader's terms, in the order they were added. See [MoxhiGlossary]. */
    val terms: StateFlow<List<MoxhiTerm>> get() = termsState.asStateFlow()

    /**
     * Bumped whenever the term list changes, and mixed into the cache identity:
     * sentences saved before a term was added answered without it, so they have to
     * be translated again rather than shown beside the new ones.
     */
    val termsRevision: StateFlow<Int> get() = termsRevisionState.asStateFlow()

    @Synchronized
    fun addTerm(term: MoxhiTerm) =
        saveTerms(termsState.value.filterNot { it.source == term.source } + term)

    @Synchronized
    fun removeTerm(term: MoxhiTerm) = saveTerms(termsState.value - term)

    @Synchronized
    private fun saveTerms(list: List<MoxhiTerm>) {
        val revision = termsRevisionState.value + 1
        prefs.edit().putString(KEY_TERMS, MoxhiGlossary.encode(list)).putInt(KEY_TERMS_REVISION, revision).apply()
        termsState.value = list
        termsRevisionState.value = revision
    }

    private companion object {
        const val KEY_BILINGUAL = "bilingual"
        const val KEY_SIMPLIFY_READING = "simplify_reading"
        const val KEY_ITALIC_DIALOGUE = "italic_dialogue"
        const val KEY_MODEL_CHOICE = "model_set"
        const val KEY_CONTEXT_WINDOW = "context_window"
        const val KEY_TERMS = "terms"
        const val KEY_TERMS_REVISION = "terms_revision"

        private var sharedBilingualState: MutableStateFlow<Boolean>? = null
        private var sharedSimplifyState: MutableStateFlow<Boolean>? = null
        private var sharedItalicState: MutableStateFlow<Boolean>? = null
        private var sharedModelState: MutableStateFlow<MoxhiModelSet>? = null
        private var sharedContextWindowState: MutableStateFlow<Boolean>? = null
        private var sharedTermsListState: MutableStateFlow<List<MoxhiTerm>>? = null
        private var sharedTermsRevisionValue: MutableStateFlow<Int>? = null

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

        @Synchronized
        private fun sharedContextWindow(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedContextWindowState ?: MutableStateFlow(prefs.getBoolean(KEY_CONTEXT_WINDOW, false))
                .also { sharedContextWindowState = it }

        @Synchronized
        private fun sharedTerms(prefs: SharedPreferences): MutableStateFlow<List<MoxhiTerm>> =
            sharedTermsListState ?: MutableStateFlow(MoxhiGlossary.decode(prefs.getString(KEY_TERMS, "[]") ?: "[]"))
                .also { sharedTermsListState = it }

        @Synchronized
        private fun sharedTermsRevision(prefs: SharedPreferences): MutableStateFlow<Int> =
            sharedTermsRevisionValue ?: MutableStateFlow(prefs.getInt(KEY_TERMS_REVISION, 0))
                .also { sharedTermsRevisionValue = it }
    }
}
