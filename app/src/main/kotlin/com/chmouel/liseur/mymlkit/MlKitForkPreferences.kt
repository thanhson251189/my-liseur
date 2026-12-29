package com.chmouel.liseur.mymlkit

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.chmouel.liseur.mymoxhimt.MoxhiGlossary
import com.chmouel.liseur.mymoxhimt.MoxhiTerm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Flavor-neutral display toggle contract implemented by Play's ML Kit service
 * so shared reader/translation code never imports `MlKitTranslationService`.
 */
internal interface ForkDisplayOptions {
    val bilingual: StateFlow<Boolean>
    val italicDialogue: StateFlow<Boolean>
}

/**
 * Fork options for on-device Google ML Kit translation, stored in their own
 * `SharedPreferences` file so upstream backups and settings sync never see them.
 * Defaults stay off so unmodified behavior matches upstream.
 */
internal class MlKitForkPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val bilingualState = sharedBilingual(prefs)
    private val italicDialogueState = sharedItalicDialogue(prefs)
    private val polishState = sharedPolish(prefs)
    private val scriptGuardState = sharedScriptGuard(prefs)
    private val termsState = sharedTerms(prefs)
    private val termsRevisionState = sharedTermsRevision(prefs)
    private val displayRevisionState = sharedDisplayRevision()
    private val modelRevisionState = sharedModelRevision()

    val bilingual: StateFlow<Boolean> get() = bilingualState.asStateFlow()

    fun setBilingual(value: Boolean) {
        prefs.edit { putBoolean(KEY_BILINGUAL, value) }
        bilingualState.value = value
        bumpDisplay()
    }

    val italicDialogue: StateFlow<Boolean> get() = italicDialogueState.asStateFlow()

    fun setItalicDialogue(value: Boolean) {
        prefs.edit { putBoolean(KEY_ITALIC_DIALOGUE, value) }
        italicDialogueState.value = value
        bumpDisplay()
    }

    val polish: StateFlow<Boolean> get() = polishState.asStateFlow()

    fun setPolish(value: Boolean) {
        prefs.edit { putBoolean(KEY_POLISH, value) }
        polishState.value = value
        bumpModel()
    }

    val scriptGuard: StateFlow<Boolean> get() = scriptGuardState.asStateFlow()

    fun setScriptGuard(value: Boolean) {
        prefs.edit { putBoolean(KEY_SCRIPT_GUARD, value) }
        scriptGuardState.value = value
        bumpModel()
    }

    val terms: StateFlow<List<MoxhiTerm>> get() = termsState.asStateFlow()

    val termsRevision: StateFlow<Int> get() = termsRevisionState.asStateFlow()

    /** Bumped whenever display or glossary options change. */
    val displayRevision: StateFlow<Int> get() = displayRevisionState.asStateFlow()

    /** Bumped only when glossary changes alter translated output (used by PreTranslate identity). */
    val modelRevision: StateFlow<Int> get() = modelRevisionState.asStateFlow()

    @Synchronized
    fun addTerm(term: MoxhiTerm) {
        val next = termsState.value.filterNot { it.source == term.source } + term
        saveTerms(next)
    }

    @Synchronized
    fun removeTerm(term: MoxhiTerm) {
        val next = termsState.value.filterNot { it.source == term.source && it.wanted == term.wanted }
        saveTerms(next)
    }

    @Synchronized
    private fun saveTerms(next: List<MoxhiTerm>) {
        val rev = termsRevisionState.value + 1
        prefs.edit {
            putString(KEY_TERMS, MoxhiGlossary.encode(next))
            putInt(KEY_TERMS_REVISION, rev)
        }
        termsState.value = next
        termsRevisionState.value = rev
        bumpModel()
        bumpDisplay()
    }

    private fun bumpDisplay() {
        displayRevisionState.update { it + 1 }
    }

    private fun bumpModel() {
        modelRevisionState.update { it + 1 }
    }

    companion object {
        private const val PREFS_NAME = "mymlkit_prefs"
        private const val KEY_BILINGUAL = "bilingual"
        private const val KEY_ITALIC_DIALOGUE = "italic_dialogue"
        private const val KEY_POLISH = "polish"
        private const val KEY_SCRIPT_GUARD = "script_guard"
        private const val KEY_TERMS = "terms"
        private const val KEY_TERMS_REVISION = "terms_revision"

        @Volatile private var sharedBilingualState: MutableStateFlow<Boolean>? = null
        @Volatile private var sharedItalicState: MutableStateFlow<Boolean>? = null
        @Volatile private var sharedPolishState: MutableStateFlow<Boolean>? = null
        @Volatile private var sharedScriptGuardState: MutableStateFlow<Boolean>? = null
        @Volatile private var sharedTermsState: MutableStateFlow<List<MoxhiTerm>>? = null
        @Volatile private var sharedTermsRevState: MutableStateFlow<Int>? = null
        @Volatile private var sharedDisplayRevState: MutableStateFlow<Int>? = null
        @Volatile private var sharedModelRevState: MutableStateFlow<Int>? = null

        @Synchronized
        private fun sharedBilingual(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedBilingualState ?: MutableStateFlow(prefs.getBoolean(KEY_BILINGUAL, false))
                .also { sharedBilingualState = it }

        @Synchronized
        private fun sharedItalicDialogue(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedItalicState ?: MutableStateFlow(prefs.getBoolean(KEY_ITALIC_DIALOGUE, false))
                .also { sharedItalicState = it }

        @Synchronized
        private fun sharedPolish(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedPolishState ?: MutableStateFlow(prefs.getBoolean(KEY_POLISH, false))
                .also { sharedPolishState = it }

        @Synchronized
        private fun sharedScriptGuard(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedScriptGuardState ?: MutableStateFlow(prefs.getBoolean(KEY_SCRIPT_GUARD, false))
                .also { sharedScriptGuardState = it }

        @Synchronized
        private fun sharedTerms(prefs: SharedPreferences): MutableStateFlow<List<MoxhiTerm>> =
            sharedTermsState ?: MutableStateFlow(MoxhiGlossary.decode(prefs.getString(KEY_TERMS, "").orEmpty()))
                .also { sharedTermsState = it }

        @Synchronized
        private fun sharedTermsRevision(prefs: SharedPreferences): MutableStateFlow<Int> =
            sharedTermsRevState ?: MutableStateFlow(prefs.getInt(KEY_TERMS_REVISION, 0))
                .also { sharedTermsRevState = it }

        @Synchronized
        private fun sharedDisplayRevision(): MutableStateFlow<Int> =
            sharedDisplayRevState ?: MutableStateFlow(0).also { sharedDisplayRevState = it }

        @Synchronized
        private fun sharedModelRevision(): MutableStateFlow<Int> =
            sharedModelRevState ?: MutableStateFlow(0).also { sharedModelRevState = it }
    }
}
