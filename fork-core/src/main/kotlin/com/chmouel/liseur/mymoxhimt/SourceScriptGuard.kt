package com.chmouel.liseur.mymoxhimt

/**
 * Pure check telling whether [text] matches the expected writing system for
 * a manually chosen [sourceLang]. When a reader picks the wrong language
 * (e.g. English text sent to a Chinese or Vietnamese model), the translator
 * leaves the sentence verbatim instead of hallucinating.
 */
object SourceScriptGuard {
    private const val MIN_ASCII_WORDS_FOR_NON_VIETNAMESE = 4

    fun matchesSourceScript(sourceLang: String, text: String): Boolean {
        val primary = sourceLang.substringBefore('-').substringBefore('_').lowercase()
        return when (primary) {
            "zh" -> hasHan(text)
            "vi" -> matchesVietnamese(text)
            else -> true
        }
    }

    private fun hasHan(text: String): Boolean =
        text.codePoints().anyMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }

    private fun matchesVietnamese(text: String): Boolean {
        var hasLatin = false
        var hasNonAsciiLatin = false
        var asciiWords = 0
        var inAsciiWord = false
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            val script = Character.UnicodeScript.of(cp)
            if (script == Character.UnicodeScript.LATIN) {
                hasLatin = true
                if (cp > 0x7F) {
                    hasNonAsciiLatin = true
                    inAsciiWord = false
                } else {
                    if (!inAsciiWord) {
                        asciiWords++
                        inAsciiWord = true
                    }
                }
            } else {
                inAsciiWord = false
            }
            index += Character.charCount(cp)
        }
        if (!hasLatin) return false
        if (hasNonAsciiLatin) return true
        return asciiWords < MIN_ASCII_WORDS_FOR_NON_VIETNAMESE
    }
}
