package com.chmouel.liseur.bilingualcolors

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Chosen ARGB colors for bilingual text; null means follow the app's light/dark theme. */
internal data class BilingualColors(
    val original: Int? = null,
    val translation: Int? = null,
) {
    val isDefault: Boolean
        get() = original == null && translation == null
}

/**
 * Fork feature (MY_CHANGES.md, docs/fork/bilingual-colors.md): one shared
 * setting for MoxhiMT and QT Translator, read by the translated page and
 * Focus Reading. Instances share one flow, like the other fork preferences.
 */
internal class BilingualColorPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("bilingual_colors", Context.MODE_PRIVATE)
    private val state = sharedColors(prefs)

    val colors: StateFlow<BilingualColors> = state.asStateFlow()

    fun setOriginal(argb: Int?) = update { it.copy(original = argb) }

    fun setTranslation(argb: Int?) = update { it.copy(translation = argb) }

    fun reset() = update { BilingualColors() }

    private fun update(transform: (BilingualColors) -> BilingualColors) {
        val next = transform(state.value)
        val editor = prefs.edit()
        for ((key, value) in listOf(KEY_ORIGINAL to next.original, KEY_TRANSLATION to next.translation)) {
            if (value == null) editor.remove(key) else editor.putInt(key, value)
        }
        editor.apply()
        state.value = next
    }

    private companion object {
        const val KEY_ORIGINAL = "original_color"
        const val KEY_TRANSLATION = "translation_color"

        @Volatile
        private var shared: MutableStateFlow<BilingualColors>? = null

        @Synchronized
        private fun sharedColors(prefs: SharedPreferences): MutableStateFlow<BilingualColors> =
            shared ?: MutableStateFlow(
                BilingualColors(
                    original = prefs.getInt(KEY_ORIGINAL, 0).takeIf { it != 0 },
                    translation = prefs.getInt(KEY_TRANSLATION, 0).takeIf { it != 0 },
                ),
            ).also { shared = it }
    }
}

/** Opaque RGB hex text, such as `#E8E8E8`, for a stored ARGB color. */
internal fun bilingualColorHex(argb: Int): String =
    String.format(Locale.US, "#%06X", argb and 0xFFFFFF)

/** Parses six hex digits (with or without `#`) into an opaque ARGB color, or null when invalid. */
internal fun parseBilingualHex(text: String): Int? {
    val clean = text.trim().removePrefix("#")
    if (clean.length != 6) return null
    val rgb = clean.toIntOrNull(16) ?: return null
    if (clean.any { it !in "0123456789abcdefABCDEF" }) return null
    return (0xFF000000.toInt()) or rgb
}
