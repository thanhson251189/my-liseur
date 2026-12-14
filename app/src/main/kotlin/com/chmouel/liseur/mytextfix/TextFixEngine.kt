package com.chmouel.liseur.mytextfix

import java.text.Normalizer

/**
 * Normalizes a rule's find/replace input: strips zero-width / soft-hyphen chars,
 * converts bilingual em-spaces (`\u2003`), ideographic spaces (`\u3000`), and NBSP
 * (`\u00A0`) to ASCII spaces before trimming, and converts to Unicode NFC.
 */
internal fun normalizeRuleInput(text: String): String {
    if (text.isEmpty()) return ""
    val cleaned = text
        .replace("\u200B", "")
        .replace("\u00AD", "")
        .replace("\uFEFF", "")
        .replace('\u00A0', ' ')
        .replace('\u2003', ' ')
        .replace('\u3000', ' ')
        .trim()
    return normalizeNfc(cleaned)
}

private fun normalizeNfc(text: String): String {
    if (text.isEmpty() || Normalizer.isNormalized(text, Normalizer.Form.NFC)) return text
    return Normalizer.normalize(text, Normalizer.Form.NFC)
}

/**
 * Applies the reader's word rules to plain text: every [TextFixRule.find]
 * that appears (ignoring letter case) becomes its replacement, empty for
 * a removal. The longest rule wins where rules overlap, so a two-word fix
 * is not carved up by a one-word one.
 *
 * Pure and allocation-light so it can run over page text nodes and over
 * every translation the page walk answers with.
 */
internal class TextFixEngine private constructor(
    private val rules: List<TextFixRule>,
) {
    /** Whether there is nothing to apply. */
    val empty: Boolean get() = rules.isEmpty()

    /** [text] with every rule applied, in one left-to-right pass. */
    fun apply(text: String, formatReplacement: (String) -> String = { it }): String {
        if (rules.isEmpty() || text.isEmpty()) return text
        val source = normalizeNfc(text)
        val out = StringBuilder(source.length)
        var at = 0
        while (at < source.length) {
            val hit = rules.firstOrNull { rule ->
                source.regionMatches(at, rule.find, 0, rule.find.length, ignoreCase = true)
            }
            if (hit == null) {
                out.append(source[at])
                at++
            } else {
                out.append(formatReplacement(hit.replace))
                at += hit.find.length
            }
        }
        return out.toString()
    }

    /** Whether applying [apply] could change anything of [text]. */
    fun touches(text: String): Boolean {
        if (rules.isEmpty() || text.isEmpty()) return false
        val source = normalizeNfc(text)
        return rules.any { rule -> source.contains(rule.find, ignoreCase = true) }
    }

    companion object {
        val EMPTY = TextFixEngine(emptyList())

        /**
         * An engine for the rules of one book: [rules] enabled, global
         * ones and [bookUrl]'s own, longest [TextFixRule.find] first.
         */
        fun of(rules: List<TextFixRule>, bookUrl: String?): TextFixEngine {
            val usable = rules.mapNotNull { rule ->
                if (!rule.enabled) return@mapNotNull null
                if (rule.bookUrl != null && (bookUrl == null || rule.bookUrl != bookUrl)) {
                    return@mapNotNull null
                }
                val cleanFind = normalizeRuleInput(rule.find)
                val cleanReplace = normalizeNfc(rule.replace)
                if (cleanFind.isEmpty() || cleanFind == cleanReplace) return@mapNotNull null
                rule.copy(find = cleanFind, replace = cleanReplace)
            }.sortedWith(
                compareByDescending<TextFixRule> { it.find.length }
                    .thenByDescending { it.bookUrl != null }
                    .thenByDescending { it.updatedAt }
                    .thenByDescending { it.id },
            )
            return if (usable.isEmpty()) EMPTY else TextFixEngine(usable)
        }
    }
}
