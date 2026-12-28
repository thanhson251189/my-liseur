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
        var hasVietnameseMark = false
        var hasHan = false
        var asciiWords = 0
        var inAsciiWord = false
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            val script = Character.UnicodeScript.of(cp)
            when {
                script == Character.UnicodeScript.HAN -> hasHan = true
                script == Character.UnicodeScript.LATIN -> {
                    hasLatin = true
                    if (isVietnameseSpecific(cp)) hasVietnameseMark = true
                    if (cp < 0x80) {
                        if (!inAsciiWord) {
                            asciiWords++
                            inAsciiWord = true
                        }
                    } else {
                        inAsciiWord = false
                    }
                }
                else -> inAsciiWord = false
            }
            index += Character.charCount(cp)
        }
        if (hasHan || !hasLatin) return false
        if (hasVietnameseMark) return true
        return asciiWords < MIN_ASCII_WORDS_FOR_NON_VIETNAMESE
    }

    private fun isVietnameseSpecific(cp: Int): Boolean =
        cp == 0x0110 || cp == 0x0111 ||
            cp == 0x0102 || cp == 0x0103 ||
            cp == 0x01A0 || cp == 0x01A1 ||
            cp == 0x01AF || cp == 0x01B0 ||
            cp in 0x1EA0..0x1EF9
}
