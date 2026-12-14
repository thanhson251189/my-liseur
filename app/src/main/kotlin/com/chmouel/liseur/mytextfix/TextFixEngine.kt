package com.chmouel.liseur.mytextfix

import java.text.Normalizer

/**
 * Normalizes a rule's find input: strips zero-width / soft-hyphen chars,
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

/** Normalizes a replacement string without trimming intentional leading/trailing spaces. */
internal fun normalizeReplaceInput(text: String): String = normalizeNfc(text)

private fun normalizeNfc(text: String): String {
    if (text.isEmpty() || Normalizer.isNormalized(text, Normalizer.Form.NFC)) return text
    return Normalizer.normalize(text, Normalizer.Form.NFC)
}

private fun isInvisibleNoise(c: Char): Boolean = c == '\u200B' || c == '\u00AD' || c == '\uFEFF'

private fun isNormalizedSpace(c: Char): Boolean = c == '\u00A0' || c == '\u2003' || c == '\u3000'

private fun needsSlowNormalization(text: String): Boolean {
    for (i in text.indices) {
        val c = text[i]
        if (isInvisibleNoise(c) || isNormalizedSpace(c)) return true
    }
    return !Normalizer.isNormalized(text, Normalizer.Form.NFC)
}

private class NormalizedSource(
    val normalized: String,
    val origStarts: IntArray,
    val origEnds: IntArray,
)

private fun normalizeWithOffsets(text: String): NormalizedSource {
    val norm = StringBuilder(text.length)
    val starts = ArrayList<Int>(text.length)
    val ends = ArrayList<Int>(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (isInvisibleNoise(c)) {
            i++
            continue
        }
        val clusterStart = i
        val cp = Character.codePointAt(text, i)
        i += Character.charCount(cp)
        while (i < text.length) {
            val next = text[i]
            if (isInvisibleNoise(next)) {
                i++
                continue
            }
            val nextCp = Character.codePointAt(text, i)
            val type = Character.getType(nextCp)
            if (type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt()
            ) {
                i += Character.charCount(nextCp)
            } else {
                break
            }
        }
        val clusterEnd = i
        val rawCluster = buildString(clusterEnd - clusterStart) {
            for (k in clusterStart until clusterEnd) {
                val ch = text[k]
                if (!isInvisibleNoise(ch)) {
                    append(if (isNormalizedSpace(ch)) ' ' else ch)
                }
            }
        }
        val nfcCluster = normalizeNfc(rawCluster)
        for (k in nfcCluster.indices) {
            norm.append(nfcCluster[k])
            starts.add(clusterStart)
            ends.add(clusterEnd)
        }
    }
    return NormalizedSource(norm.toString(), starts.toIntArray(), ends.toIntArray())
}

internal data class TextFixMatch(val start: Int, val end: Int, val replace: String)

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

    /** Finds non-overlapping rule matches in [text] with half-open indices in [text]. */
    internal fun findMatches(text: String): List<TextFixMatch> {
        if (rules.isEmpty() || text.isEmpty()) return emptyList()
        val matches = mutableListOf<TextFixMatch>()
        if (!needsSlowNormalization(text)) {
            var at = 0
            while (at < text.length) {
                val hit = rules.firstOrNull { rule ->
                    text.regionMatches(at, rule.find, 0, rule.find.length, ignoreCase = true)
                }
                if (hit == null) {
                    at++
                } else {
                    matches += TextFixMatch(at, at + hit.find.length, hit.replace)
                    at += hit.find.length
                }
            }
            return matches
        }
        val mapped = normalizeWithOffsets(text)
        val source = mapped.normalized
        var at = 0
        while (at < source.length) {
            val hit = rules.firstOrNull { rule ->
                source.regionMatches(at, rule.find, 0, rule.find.length, ignoreCase = true)
            }
            if (hit == null) {
                at++
            } else {
                val start = mapped.origStarts[at]
                val end = mapped.origEnds[at + hit.find.length - 1]
                matches += TextFixMatch(start, end, hit.replace)
                at += hit.find.length
            }
        }
        return matches
    }

    /** [text] with every rule applied, in one left-to-right pass. */
    fun apply(text: String, formatReplacement: (String) -> String = { it }): String {
        if (rules.isEmpty() || text.isEmpty()) return text
        if (!needsSlowNormalization(text)) {
            val out = StringBuilder(text.length)
            var at = 0
            var changed = false
            while (at < text.length) {
                val hit = rules.firstOrNull { rule ->
                    text.regionMatches(at, rule.find, 0, rule.find.length, ignoreCase = true)
                }
                if (hit == null) {
                    out.append(text[at])
                    at++
                } else {
                    changed = true
                    out.append(formatReplacement(hit.replace))
                    at += hit.find.length
                }
            }
            return if (changed) out.toString() else text
        }
        val mapped = normalizeWithOffsets(text)
        val source = mapped.normalized
        val out = StringBuilder(text.length)
        var at = 0
        var emittedUpTo = 0
        var changed = false
        while (at < source.length) {
            val hit = rules.firstOrNull { rule ->
                source.regionMatches(at, rule.find, 0, rule.find.length, ignoreCase = true)
            }
            if (hit == null) {
                val end = mapped.origEnds[at]
                if (end > emittedUpTo) {
                    out.append(text, emittedUpTo, end)
                    emittedUpTo = end
                }
                at++
            } else {
                changed = true
                val matchOrigStart = mapped.origStarts[at]
                if (matchOrigStart > emittedUpTo) {
                    out.append(text, emittedUpTo, matchOrigStart)
                }
                out.append(formatReplacement(hit.replace))
                emittedUpTo = mapped.origEnds[at + hit.find.length - 1]
                at += hit.find.length
            }
        }
        if (!changed) return text
        if (emittedUpTo < text.length) {
            out.append(text, emittedUpTo, text.length)
        }
        return out.toString()
    }

    /** Whether applying [apply] could change anything of [text]. */
    fun touches(text: String): Boolean {
        if (rules.isEmpty() || text.isEmpty()) return false
        val source = if (needsSlowNormalization(text)) normalizeWithOffsets(text).normalized else text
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
                val cleanReplace = normalizeReplaceInput(rule.replace)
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
