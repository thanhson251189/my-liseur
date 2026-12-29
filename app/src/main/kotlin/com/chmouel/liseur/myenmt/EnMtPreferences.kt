package com.chmouel.liseur.myenmt

import android.content.Context
import android.content.SharedPreferences
import com.chmouel.liseur.mymoxhimt.MoxhiGlossary
import com.chmouel.liseur.mymoxhimt.MoxhiTerm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * OPUS-MT (zh/vi → en) switches, kept in their own `SharedPreferences` file
 * so upstream backups and settings sync never see them.
 *
 * Every instance shares one flow per switch so settings, reader hooks, and
 * translation sheets observe updates immediately.
 */
internal class EnMtPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val bilingualState = sharedBilingual(prefs)
    private val italicDialogueState = sharedItalicDialogue(prefs)
    private val contextWindowState = sharedContextWindow(prefs)
    private val splitLongChineseState = sharedSplitLongChinese(prefs)
    private val termsState = sharedTerms(prefs)
    private val termsRevisionState = sharedTermsRevision(prefs)
    private val displayRevisionState = sharedDisplayRevision()
    private val modelRevisionState = sharedModelRevision()

    val bilingual: StateFlow<Boolean> get() = bilingualState.asStateFlow()

    fun setBilingual(value: Boolean) {
        prefs.edit().putBoolean(KEY_BILINGUAL, value).apply()
        bilingualState.value = value
        bumpDisplay()
    }

    val italicDialogue: StateFlow<Boolean> get() = italicDialogueState.asStateFlow()

    fun setItalicDialogue(value: Boolean) {
        prefs.edit().putBoolean(KEY_ITALIC_DIALOGUE, value).apply()
        italicDialogueState.value = value
        bumpDisplay()
    }

    val contextWindow: StateFlow<Boolean> get() = contextWindowState.asStateFlow()

    fun setContextWindow(value: Boolean) {
        prefs.edit().putBoolean(KEY_CONTEXT_WINDOW, value).apply()
        contextWindowState.value = value
        bumpModel()
        bumpDisplay()
    }

    val splitLongChinese: StateFlow<Boolean> get() = splitLongChineseState.asStateFlow()

    fun setSplitLongChinese(value: Boolean) {
        prefs.edit().putBoolean(KEY_SPLIT_LONG_ZH, value).apply()
        splitLongChineseState.value = value
        bumpModel()
        bumpDisplay()
    }

    val terms: StateFlow<List<MoxhiTerm>> get() = termsState.asStateFlow()

    val termsRevision: StateFlow<Int> get() = termsRevisionState.asStateFlow()

    /** Bumped on any switch change that affects page display or translated text. */
    val displayRevision: StateFlow<Int> get() = displayRevisionState.asStateFlow()

    /** Bumped only when raw translation output changes (used by PreTranslate identity). */
    val modelRevision: StateFlow<Int> get() = modelRevisionState.asStateFlow()

    @Synchronized
    fun addTerm(term: MoxhiTerm) =
        saveTerms(termsState.value.filterNot { it.source == term.source } + term)

    @Synchronized
    fun removeTerm(term: MoxhiTerm) = saveTerms(termsState.value - term)

    @Synchronized
    private fun saveTerms(list: List<MoxhiTerm>) {
        val revision = termsRevisionState.value + 1
        prefs.edit()
            .putString(KEY_TERMS, MoxhiGlossary.encode(list))
            .putInt(KEY_TERMS_REVISION, revision)
            .apply()
        termsState.value = list
        termsRevisionState.value = revision
        bumpModel()
        bumpDisplay()
    }

    private fun bumpDisplay() {
        displayRevisionState.value += 1
    }

    private fun bumpModel() {
        modelRevisionState.value += 1
    }

    private companion object {
        const val PREFS_NAME = "myenmt"
        const val KEY_BILINGUAL = "bilingual"
        const val KEY_ITALIC_DIALOGUE = "italic_dialogue"
        const val KEY_CONTEXT_WINDOW = "context_window"
        const val KEY_SPLIT_LONG_ZH = "split_long_zh"
        const val KEY_TERMS = "terms"
        const val KEY_TERMS_REVISION = "terms_revision"

        private var sharedBilingualState: MutableStateFlow<Boolean>? = null
        private var sharedItalicState: MutableStateFlow<Boolean>? = null
        private var sharedContextWindowState: MutableStateFlow<Boolean>? = null
        private var sharedSplitLongChineseState: MutableStateFlow<Boolean>? = null
        private var sharedTermsListState: MutableStateFlow<List<MoxhiTerm>>? = null
        private var sharedTermsRevisionValue: MutableStateFlow<Int>? = null
        private var sharedDisplayRevisionValue: MutableStateFlow<Int>? = null
        private var sharedModelRevisionValue: MutableStateFlow<Int>? = null

        @Synchronized
        private fun sharedBilingual(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedBilingualState ?: MutableStateFlow(prefs.getBoolean(KEY_BILINGUAL, true))
                .also { sharedBilingualState = it }

        @Synchronized
        private fun sharedItalicDialogue(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedItalicState ?: MutableStateFlow(prefs.getBoolean(KEY_ITALIC_DIALOGUE, false))
                .also { sharedItalicState = it }

        @Synchronized
        private fun sharedContextWindow(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedContextWindowState ?: MutableStateFlow(prefs.getBoolean(KEY_CONTEXT_WINDOW, false))
                .also { sharedContextWindowState = it }

        @Synchronized
        private fun sharedSplitLongChinese(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedSplitLongChineseState ?: MutableStateFlow(prefs.getBoolean(KEY_SPLIT_LONG_ZH, false))
                .also { sharedSplitLongChineseState = it }

        @Synchronized
        private fun sharedTerms(prefs: SharedPreferences): MutableStateFlow<List<MoxhiTerm>> =
            sharedTermsListState ?: MutableStateFlow(MoxhiGlossary.decode(prefs.getString(KEY_TERMS, "[]") ?: "[]"))
                .also { sharedTermsListState = it }

        @Synchronized
        private fun sharedTermsRevision(prefs: SharedPreferences): MutableStateFlow<Int> =
            sharedTermsRevisionValue ?: MutableStateFlow(prefs.getInt(KEY_TERMS_REVISION, 0))
                .also { sharedTermsRevisionValue = it }

        @Synchronized
        private fun sharedDisplayRevision(): MutableStateFlow<Int> =
            sharedDisplayRevisionValue ?: MutableStateFlow(0).also { sharedDisplayRevisionValue = it }

        @Synchronized
        private fun sharedModelRevision(): MutableStateFlow<Int> =
            sharedModelRevisionValue ?: MutableStateFlow(0).also { sharedModelRevisionValue = it }
    }
}
