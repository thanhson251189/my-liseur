package com.chmouel.liseur.mytextfix

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * This fork's own switches for word fixing and junk cleaning, kept out of
 * the upstream settings store so a backup or sync from the original app
 * never has to know them.
 *
 * Every instance shares one flow per switch: the reader, the manager
 * screen and the opening container each make their own instance, and a
 * toggle written through one must be seen by the others at once.
 */
internal class TextFixPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mytextfix", Context.MODE_PRIVATE)
    private val fixReadingState = sharedFixReading(prefs)
    private val fixTranslationState = sharedFixTranslation(prefs)
    private val cleanJunkState = sharedCleanJunk(prefs)
    private val skipCopiesState = sharedSkipCopies(prefs)

    /** Whether word rules rewrite the book's own text at open. */
    val fixReading: StateFlow<Boolean> get() = fixReadingState.asStateFlow()

    fun setFixReading(value: Boolean) = write(fixReadingState, KEY_FIX_READING, value)

    /** Whether word rules rewrite translations as they are shown and spoken. */
    val fixTranslation: StateFlow<Boolean> get() = fixTranslationState.asStateFlow()

    fun setFixTranslation(value: Boolean) = write(fixTranslationState, KEY_FIX_TRANSLATION, value)

    /** Whether repeated paragraphs and copy chapters are cleaned away. */
    val cleanJunk: StateFlow<Boolean> get() = cleanJunkState.asStateFlow()

    fun setCleanJunk(value: Boolean) = write(cleanJunkState, KEY_CLEAN_JUNK, value)

    /** Whether copy chapters are skipped while reading, not just hidden from the contents. */
    val skipCopies: StateFlow<Boolean> get() = skipCopiesState.asStateFlow()

    fun setSkipCopies(value: Boolean) = write(skipCopiesState, KEY_SKIP_COPIES, value)

    private fun write(state: MutableStateFlow<Boolean>, key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
        state.value = value
    }

    private companion object {
        const val KEY_FIX_READING = "fix_reading"
        const val KEY_FIX_TRANSLATION = "fix_translation"
        const val KEY_CLEAN_JUNK = "clean_junk"
        const val KEY_SKIP_COPIES = "skip_copies"

        private var sharedFixReadingState: MutableStateFlow<Boolean>? = null
        private var sharedFixTranslationState: MutableStateFlow<Boolean>? = null
        private var sharedCleanJunkState: MutableStateFlow<Boolean>? = null
        private var sharedSkipCopiesState: MutableStateFlow<Boolean>? = null

        @Synchronized
        private fun sharedFixReading(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedFixReadingState ?: MutableStateFlow(prefs.getBoolean(KEY_FIX_READING, true))
                .also { sharedFixReadingState = it }

        @Synchronized
        private fun sharedFixTranslation(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedFixTranslationState ?: MutableStateFlow(prefs.getBoolean(KEY_FIX_TRANSLATION, true))
                .also { sharedFixTranslationState = it }

        @Synchronized
        private fun sharedCleanJunk(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedCleanJunkState ?: MutableStateFlow(prefs.getBoolean(KEY_CLEAN_JUNK, true))
                .also { sharedCleanJunkState = it }

        @Synchronized
        private fun sharedSkipCopies(prefs: SharedPreferences): MutableStateFlow<Boolean> =
            sharedSkipCopiesState ?: MutableStateFlow(prefs.getBoolean(KEY_SKIP_COPIES, true))
                .also { sharedSkipCopiesState = it }
    }
}
