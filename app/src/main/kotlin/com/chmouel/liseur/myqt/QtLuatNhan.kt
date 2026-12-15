package com.chmouel.liseur.myqt

/**
 * Pure Kotlin matcher for Quick Translator `LuatNhan` (`{0}`) grammar rules.
 * Supports both suffix rules (`{0}的妻子=vợ của {0}`) and infix/prefix rules
 * (`一边{0}一边=vừa {0} vừa`, `我的{0}={0} của ta`).
 */
internal class QtLuatNhan(
    baseRules: List<Pair<String, String>>,
    userRules: List<Pair<String, String>> = emptyList(),
) {
    private data class SuffixRule(
        val suffix: String,
        val template: String,
    )

    private data class InfixRule(
        val prefix: String,
        val suffix: String,
        val template: String,
    )

    private val suffixBuckets: Map<Char, List<SuffixRule>>
    private val infixBuckets: Map<Char, List<InfixRule>>

    init {
        val seenPatterns = HashSet<String>()
        val suffixes = ArrayList<SuffixRule>()
        val infixes = ArrayList<InfixRule>()

        // User rules go first so they win exact pattern ties over built-in rules.
        for ((pattern, template) in userRules + baseRules) {
            if (pattern.isEmpty() || template.isEmpty() || !seenPatterns.add(pattern)) continue
            val idx = pattern.indexOf(PLACEHOLDER)
            if (idx < 0) continue

            val prefix = pattern.substring(0, idx)
            val suffix = pattern.substring(idx + PLACEHOLDER.length)
            if (prefix.isEmpty() && suffix.isNotEmpty()) {
                suffixes.add(SuffixRule(suffix, template))
            } else if (prefix.isNotEmpty()) {
                infixes.add(InfixRule(prefix, suffix, template))
            }
        }

        suffixBuckets = suffixes
            .groupBy { it.suffix[0] }
            .mapValues { (_, list) -> list.sortedByDescending { it.suffix.length } }

        infixBuckets = infixes
            .groupBy { it.prefix[0] }
            .mapValues { (_, list) ->
                list.sortedByDescending { it.prefix.length + it.suffix.length }
            }
    }

    fun matchSuffix(
        text: String,
        afterSubjectPos: Int,
        subjectTranslated: String,
    ): QtMatch? {
        if (afterSubjectPos >= text.length || subjectTranslated.isEmpty()) return null
        val candidates = suffixBuckets[text[afterSubjectPos]] ?: return null
        for (rule in candidates) {
            if (text.startsWith(rule.suffix, afterSubjectPos)) {
                return QtMatch(
                    charLength = rule.suffix.length,
                    value = rule.template.replace(PLACEHOLDER, subjectTranslated),
                )
            }
        }
        return null
    }

    fun matchInfix(
        text: String,
        startPos: Int,
        translateInner: (String) -> String,
        matchSubjectAt: (Int) -> QtMatch?,
    ): QtMatch? {
        if (startPos >= text.length) return null
        val candidates = infixBuckets[text[startPos]] ?: return null
        for (rule in candidates) {
            if (!text.startsWith(rule.prefix, startPos)) continue
            val innerStart = startPos + rule.prefix.length
            if (innerStart >= text.length) continue

            if (rule.suffix.isEmpty()) {
                val subject = matchSubjectAt(innerStart) ?: continue
                return QtMatch(
                    charLength = rule.prefix.length + subject.charLength,
                    value = rule.template.replace(PLACEHOLDER, subject.value),
                )
            }

            val suffixPos = findSuffixWithinClause(text, innerStart, rule.suffix) ?: continue
            val innerRaw = text.substring(innerStart, suffixPos)
            val innerTranslated = translateInner(innerRaw).trim()
            if (innerTranslated.isEmpty()) continue
            return QtMatch(
                charLength = (suffixPos + rule.suffix.length) - startPos,
                value = rule.template.replace(PLACEHOLDER, innerTranslated),
            )
        }
        return null
    }

    fun findSuffixWithinClause(
        text: String,
        innerStart: Int,
        suffix: String,
    ): Int? {
        val maxSearchEnd = minOf(text.length - suffix.length, innerStart + MAX_INFIX_SPAN)
        var scan = innerStart
        while (scan <= maxSearchEnd) {
            val ch = text[scan]
            if (ch in CLAUSE_BREAKERS) return null
            if (scan > innerStart && text.startsWith(suffix, scan)) {
                return scan
            }
            scan++
        }
        return null
    }

    companion object {
        val EMPTY = QtLuatNhan(emptyList())
        private const val PLACEHOLDER = "{0}"
        private const val MAX_INFIX_SPAN = 18
        private val CLAUSE_BREAKERS = setOf('\n', '\r', '，', '。', '！', '？', '；', '：', '“', '”', '「', '」')
    }
}
