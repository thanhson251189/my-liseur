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
        var latinChars = 0
        var hanChars = 0
        var latinWords = 0
        var latin1DiacriticWords = 0
        var hasVietnameseSpecific = false
        var inLatinWord = false
        var wordHasLatin1Diacritic = false
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            val script = Character.UnicodeScript.of(cp)
            val type = Character.getType(cp)
            when {
                script == Character.UnicodeScript.HAN -> {
                    hanChars++
                    if (inLatinWord && wordHasLatin1Diacritic) latin1DiacriticWords++
                    inLatinWord = false
                    wordHasLatin1Diacritic = false
                }
                script == Character.UnicodeScript.LATIN -> {
                    latinChars++
                    if (!inLatinWord) {
                        latinWords++
                        inLatinWord = true
                        wordHasLatin1Diacritic = false
                    }
                    when {
                        isVietnameseSpecific(cp) -> hasVietnameseSpecific = true
                        isLatin1VietnameseVowel(cp) -> wordHasLatin1Diacritic = true
                    }
                }
                inLatinWord && type == Character.NON_SPACING_MARK.toInt() -> {
                    when {
                        isVietnameseSpecificCombining(cp) -> hasVietnameseSpecific = true
                        isLatin1DiacriticCombining(cp) -> wordHasLatin1Diacritic = true
                    }
                }
                else -> {
                    if (inLatinWord && wordHasLatin1Diacritic) latin1DiacriticWords++
                    inLatinWord = false
                    wordHasLatin1Diacritic = false
                }
            }
            index += Character.charCount(cp)
        }
        if (inLatinWord && wordHasLatin1Diacritic) latin1DiacriticWords++
        if (latinChars == 0) return false
        if (hanChars > 0) {
            return latinChars > hanChars * 2 && (hasVietnameseSpecific || latin1DiacriticWords >= 2)
        }
        if (hasVietnameseSpecific) return true
        if (latinWords < MIN_ASCII_WORDS_FOR_NON_VIETNAMESE) return true
        return latin1DiacriticWords >= 2 && latin1DiacriticWords * 3 >= latinWords
    }

    private fun isVietnameseSpecific(cp: Int): Boolean =
        cp == 0x0110 || cp == 0x0111 ||
            cp == 0x0102 || cp == 0x0103 ||
            cp == 0x01A0 || cp == 0x01A1 ||
            cp == 0x01AF || cp == 0x01B0 ||
            cp in 0x1EA0..0x1EF9

    private fun isLatin1VietnameseVowel(cp: Int): Boolean = when (cp) {
        0x00C0, 0x00C1, 0x00C2, 0x00C3,
        0x00C8, 0x00C9, 0x00CA,
        0x00CC, 0x00CD,
        0x00D2, 0x00D3, 0x00D4, 0x00D5,
        0x00D9, 0x00DA,
        0x00DD,
        0x00E0, 0x00E1, 0x00E2, 0x00E3,
        0x00E8, 0x00E9, 0x00EA,
        0x00EC, 0x00ED,
        0x00F2, 0x00F3, 0x00F4, 0x00F5,
        0x00F9, 0x00FA,
        0x00FD,
        -> true
        else -> false
    }

    private fun isVietnameseSpecificCombining(cp: Int): Boolean =
        cp == 0x0306 || cp == 0x0309 || cp == 0x031B || cp == 0x0323

    private fun isLatin1DiacriticCombining(cp: Int): Boolean =
        cp == 0x0300 || cp == 0x0301 || cp == 0x0302 || cp == 0x0303
}
