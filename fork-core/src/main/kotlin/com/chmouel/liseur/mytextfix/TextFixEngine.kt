package com.chmouel.liseur.mytextfix

import java.text.Normalizer
import java.util.regex.Pattern

/**
 * Normalizes a rule's find input: strips zero-width / soft-hyphen chars,
 * converts bilingual em-spaces (`\u2003`), ideographic spaces (`\u3000`), and NBSP
 * (`\u00A0`) to ASCII spaces before trimming, and converts to Unicode NFC.
 */
fun normalizeRuleInput(text: String): String {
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
fun normalizeReplaceInput(text: String): String = normalizeNfc(text)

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

/**
 * Regex rules are case-insensitive like plain rules, the way the reader
 * already matches words; `(?-i)` in the pattern turns that off.
 */
fun compileRuleRegex(find: String): Pattern =
    Pattern.compile(find, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)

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

data class TextFixMatch(val start: Int, val end: Int, val replace: String)

/** The text after the rules ran, and how many replacements were made. */
data class TextFixPreview(val text: String, val matches: Int)

/**
 * Applies the reader's word rules to plain text: every [TextFixRule.find]
 * that appears (ignoring letter case) becomes its replacement, empty for
 * a removal. The longest rule wins where rules overlap, so a two-word fix
 * is not carved up by a one-word one.
 *
 * A rule marked [TextFixRule.regex] is a Java regular expression; its
 * replacement may name groups as `$1` or `${name}`, and `\$` stands for a
 * literal dollar.
 *
 * Pure and allocation-light so it can run over page text nodes and over
 * every translation the page walk answers with.
 */
class TextFixEngine private constructor(
    private val rules: List<TextFixRule>,
    private val regexRules: List<RegexRule> = emptyList(),
) {
    private class RegexRule(val rule: TextFixRule, val pattern: Pattern)

    private data class Hit(
        val start: Int,
        val end: Int,
        val replace: String,
        val book: Boolean,
        val at: Long,
        val id: Long,
    ) {
        val length: Int get() = end - start

        fun betterThan(other: Hit): Boolean {
            if (length != other.length) return length > other.length
            if (book != other.book) return book
            if (at != other.at) return at > other.at
            return id > other.id
        }
    }

    /** Whether there is nothing to apply. */
    val empty: Boolean get() = rules.isEmpty() && regexRules.isEmpty()

    /** Finds non-overlapping rule matches in [text] with half-open indices in [text]. */
    fun findMatches(text: String): List<TextFixMatch> {
        if (empty || text.isEmpty()) return emptyList()
        if (regexRules.isEmpty() && !needsSlowNormalization(text)) {
            val matches = mutableListOf<TextFixMatch>()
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
        val mapped = if (needsSlowNormalization(text)) normalizeWithOffsets(text) else null
        val source = mapped?.normalized ?: text
        val candidates = regexCandidates(source)
        val matches = mutableListOf<TextFixMatch>()
        var at = 0
        while (at < source.length) {
            val hit = bestAt(source, at, candidates)
            if (hit == null) {
                at++
                continue
            }
            val start = if (mapped != null) mapped.origStarts[hit.start] else hit.start
            val end = if (mapped != null) mapped.origEnds[hit.end - 1] else hit.end
            matches += TextFixMatch(start, end, hit.replace)
            at = hit.end
        }
        return matches
    }

    /** [text] with every rule applied, in one left-to-right pass. */
    fun apply(text: String, formatReplacement: (String) -> String = { it }): String =
        applyPreview(text, formatReplacement).text

    /**
     * [apply] together with how many replacements it made, in one pass: the
     * rule dialog's sample preview needs both and matching twice per keystroke
     * doubled the regex work.
     */
    fun applyPreview(text: String, formatReplacement: (String) -> String = { it }): TextFixPreview {
        if (empty || text.isEmpty()) return TextFixPreview(text, 0)
        if (regexRules.isEmpty() && !needsSlowNormalization(text)) {
            val out = StringBuilder(text.length)
            var at = 0
            var changed = false
            var matches = 0
            while (at < text.length) {
                val hit = rules.firstOrNull { rule ->
                    text.regionMatches(at, rule.find, 0, rule.find.length, ignoreCase = true)
                }
                if (hit == null) {
                    out.append(text[at])
                    at++
                } else {
                    changed = true
                    matches++
                    out.append(formatReplacement(hit.replace))
                    at += hit.find.length
                }
            }
            return TextFixPreview(if (changed) out.toString() else text, matches)
        }
        return applyGeneralPreview(text, formatReplacement)
    }

    private fun applyGeneralPreview(text: String, formatReplacement: (String) -> String): TextFixPreview {
        val mapped = if (needsSlowNormalization(text)) normalizeWithOffsets(text) else null
        val source = mapped?.normalized ?: text
        val candidates = regexCandidates(source)
        val out = StringBuilder(text.length)
        var at = 0
        var emittedUpTo = 0
        var changed = false
        var matches = 0
        while (at < source.length) {
            val hit = bestAt(source, at, candidates)
            if (hit == null) {
                val end = if (mapped != null) mapped.origEnds[at] else at + 1
                if (end > emittedUpTo) {
                    out.append(text, emittedUpTo, end)
                    emittedUpTo = end
                }
                at++
            } else {
                changed = true
                matches++
                val start = if (mapped != null) mapped.origStarts[hit.start] else hit.start
                if (start > emittedUpTo) {
                    out.append(text, emittedUpTo, start)
                }
                out.append(formatReplacement(hit.replace))
                emittedUpTo = if (mapped != null) mapped.origEnds[hit.end - 1] else hit.end
                at = hit.end
            }
        }
        if (!changed) return TextFixPreview(text, 0)
        if (emittedUpTo < text.length) {
            out.append(text, emittedUpTo, text.length)
        }
        return TextFixPreview(out.toString(), matches)
    }

    /** The best rule match starting at [at]: the longest, then a book rule over a global one, then the newer. */
    private fun bestAt(source: String, at: Int, regex: Map<Int, Hit>): Hit? {
        var literal: Hit? = null
        for (rule in rules) {
            if (source.regionMatches(at, rule.find, 0, rule.find.length, ignoreCase = true)) {
                literal = Hit(at, at + rule.find.length, rule.replace, rule.bookUrl != null, rule.updatedAt, rule.id)
                break
            }
        }
        val regexHit = regex[at]
        if (literal == null) return regexHit
        if (regexHit == null) return literal
        return if (literal.betterThan(regexHit)) literal else regexHit
    }

    /**
     * Regex matches by start position, one best hit per position. Capped so a
     * pattern matching every character cannot exhaust memory; a pattern that
     * backtracks catastrophically inside one match is the reader's own doing.
     */
    private fun regexCandidates(source: String): Map<Int, Hit> {
        if (regexRules.isEmpty()) return emptyMap()
        val candidates = HashMap<Int, Hit>()
        var budget = MAX_REGEX_CANDIDATES
        for (regexRule in regexRules) {
            if (budget <= 0) break
            val matcher = regexRule.pattern.matcher(source)
            var matches = 0
            while (matches < MAX_REGEX_MATCHES_PER_RULE && budget > 0 && matcher.find()) {
                if (matcher.end() <= matcher.start()) continue
                matches++
                budget--
                val hit = Hit(
                    start = matcher.start(),
                    end = matcher.end(),
                    replace = expandRegexReplacement(regexRule.rule.replace, matcher),
                    book = regexRule.rule.bookUrl != null,
                    at = regexRule.rule.updatedAt,
                    id = regexRule.rule.id,
                )
                val old = candidates[hit.start]
                if (old == null || hit.betterThan(old)) candidates[hit.start] = hit
            }
        }
        return candidates
    }

    /** Whether applying [apply] could change anything of [text]. */
    fun touches(text: String): Boolean {
        if (empty || text.isEmpty()) return false
        val source = if (needsSlowNormalization(text)) normalizeWithOffsets(text).normalized else text
        if (rules.any { rule -> source.contains(rule.find, ignoreCase = true) }) return true
        return regexRules.any { regex -> regex.pattern.matcher(source).find() }
    }

    companion object {
        val EMPTY = TextFixEngine(emptyList())

        private const val MAX_REGEX_MATCHES_PER_RULE = 20_000
        private const val MAX_REGEX_CANDIDATES = 50_000

        /**
         * An engine for the rules of one book: [rules] enabled, global
         * ones and [bookUrl]'s own, longest [TextFixRule.find] first.
         * Regex rules that do not compile are left out; the manager still
         * shows them so the reader can correct the pattern.
         */
        fun of(rules: List<TextFixRule>, bookUrl: String?): TextFixEngine {
            val usable = mutableListOf<TextFixRule>()
            val regexRules = mutableListOf<RegexRule>()
            for (rule in rules) {
                if (!rule.enabled) continue
                if (rule.bookUrl != null && (bookUrl == null || rule.bookUrl != bookUrl)) continue
                if (rule.regex) {
                    val find = rule.find.trim()
                    val replace = normalizeReplaceInput(rule.replace)
                    if (find.isEmpty()) continue
                    val pattern = runCatching { compileRuleRegex(find) }.getOrNull() ?: continue
                    regexRules += RegexRule(rule.copy(find = find, replace = replace), pattern)
                    continue
                }
                val cleanFind = normalizeRuleInput(rule.find)
                val cleanReplace = normalizeReplaceInput(rule.replace)
                if (cleanFind.isEmpty() || cleanFind == cleanReplace) continue
                usable += rule.copy(find = cleanFind, replace = cleanReplace)
            }
            usable.sortWith(
                compareByDescending<TextFixRule> { it.find.length }
                    .thenByDescending { it.bookUrl != null }
                    .thenByDescending { it.updatedAt }
                    .thenByDescending { it.id },
            )
            regexRules.sortWith(
                compareByDescending<RegexRule> { it.rule.bookUrl != null }
                    .thenByDescending { it.rule.updatedAt }
                    .thenByDescending { it.rule.id },
            )
            return when {
                usable.isEmpty() && regexRules.isEmpty() -> EMPTY
                else -> TextFixEngine(usable, regexRules)
            }
        }
    }
}

/**
 * Expands `$1`, `${name}` and `\$` in a regex rule's replacement, leaving
 * other characters alone. Unknown groups expand to nothing.
 */
fun expandRegexReplacement(template: String, matcher: java.util.regex.Matcher): String {
    if ('$' !in template && '\\' !in template) return template
    val out = StringBuilder(template.length)
    var i = 0
    while (i < template.length) {
        val c = template[i]
        when {
            c == '\\' && i + 1 < template.length -> {
                val next = template[i + 1]
                if (next == '$' || next == '\\') {
                    out.append(next)
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            c == '$' && i + 1 < template.length && template[i + 1] == '{' -> {
                val close = template.indexOf('}', i + 2)
                if (close < 0) {
                    out.append(c)
                    i++
                } else {
                    val name = template.substring(i + 2, close)
                    val group = runCatching { matcher.group(name) }.getOrNull()
                    if (group != null) out.append(group)
                    i = close + 1
                }
            }
            c == '$' && i + 1 < template.length && template[i + 1].isDigit() -> {
                // Like Java: take the longest group number that exists, so
                // "$12" with two groups is group 1 followed by "2".
                var j = i + 1
                var value = 0
                var best = -1
                var bestEnd = j
                while (j < template.length && template[j].isDigit()) {
                    value = value * 10 + (template[j] - '0')
                    if (value > matcher.groupCount()) break
                    best = value
                    bestEnd = j + 1
                    j++
                }
                if (best >= 0) {
                    out.append(matcher.group(best) ?: "")
                    i = bestEnd
                } else {
                    out.append(c)
                    i++
                }
            }
            else -> {
                out.append(c)
                i++
            }
        }
    }
    return out.toString()
}
