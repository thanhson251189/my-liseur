package com.chmouel.liseur.mytextfix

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
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            val hit = rules.firstOrNull { rule ->
                text.regionMatches(at, rule.find, 0, rule.find.length, ignoreCase = true)
            }
            if (hit == null) {
                out.append(text[at])
                at++
            } else {
                out.append(formatReplacement(hit.replace))
                at += hit.find.length
            }
        }
        return out.toString()
    }

    /** Whether applying [apply] could change anything of [text]. */
    fun touches(text: String): Boolean = rules.any { rule ->
        text.contains(rule.find, ignoreCase = true)
    }

    companion object {
        val EMPTY = TextFixEngine(emptyList())

        /**
         * An engine for the rules of one book: [rules] enabled, global
         * ones and [bookUrl]'s own, longest [TextFixRule.find] first.
         */
        fun of(rules: List<TextFixRule>, bookUrl: String?): TextFixEngine {
            val usable = rules.filter { rule ->
                rule.enabled &&
                    rule.find.isNotEmpty() &&
                    rule.find != rule.replace &&
                    (rule.bookUrl == null || bookUrl != null && rule.bookUrl == bookUrl)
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
