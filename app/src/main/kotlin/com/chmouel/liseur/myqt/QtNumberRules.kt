package com.chmouel.liseur.myqt

/**
 * Pure Kotlin compiler and indexed matcher for vBook numeric/date/unit rules
 * (`Rules_Number.txt`: `<n:a-b>`, `<y:a-b>`, `<L>`, `(a|b)`, `(x)?`).
 */
internal class QtNumberRules(rawRules: List<Pair<String, String>>) {
    private enum class GroupKind {
        NUMBER,
        DECIMAL_DIGITS,
        CLASSIFIER,
    }

    private data class CompiledRule(
        val regex: Regex,
        val groups: List<GroupKind>,
        val template: String,
        val specificity: Int,
    )

    private val charBuckets: Map<Char, List<CompiledRule>>
    private val digitStartRules: List<CompiledRule>

    init {
        val compiled = rawRules.mapNotNull(::compileRule)
            .sortedByDescending { it.specificity }

        val buckets = HashMap<Char, MutableList<CompiledRule>>()
        val digitStarts = ArrayList<CompiledRule>()

        for (rule in compiled) {
            val firstLiteral = rule.firstLiteralChar
            if (firstLiteral == null) {
                digitStarts.add(rule.compiled)
            } else {
                for (ch in firstLiteral) {
                    buckets.getOrPut(ch) { ArrayList() }.add(rule.compiled)
                }
            }
        }
        charBuckets = buckets
        digitStartRules = digitStarts
    }

    fun matchAt(text: String, startPos: Int): QtMatch? {
        if (startPos >= text.length) return null
        val ch = text[startPos]

        charBuckets[ch]?.let { list ->
            tryMatchList(list, text, startPos)?.let { return it }
        }
        if (isNumericChar(ch)) {
            tryMatchList(digitStartRules, text, startPos)?.let { return it }
        }
        return null
    }

    private fun tryMatchList(
        rules: List<CompiledRule>,
        text: String,
        startPos: Int,
    ): QtMatch? {
        for (rule in rules) {
            val match = rule.regex.matchAt(text, startPos) ?: continue
            val consumed = match.range.last - match.range.first + 1
            if (consumed <= 0) continue

            var rendered = rule.template
            for (idx in rule.groups.indices) {
                val rawGroup = match.groupValues.getOrElse(idx + 1) { "" }
                val formatted = when (rule.groups[idx]) {
                    GroupKind.NUMBER -> formatNumberToken(rawGroup)
                    GroupKind.DECIMAL_DIGITS -> formatDecimalDigits(rawGroup)
                    GroupKind.CLASSIFIER -> CLASSIFIER_MAP[rawGroup] ?: rawGroup
                }
                rendered = rendered.replace("{$idx}", formatted)
            }
            return QtMatch(consumed, rendered)
        }
        return null
    }

    private data class PendingRule(
        val compiled: CompiledRule,
        val firstLiteralChar: Set<Char>?,
        val specificity: Int,
    )

    private fun compileRule(entry: Pair<String, String>): PendingRule? {
        val (pattern, template) = entry
        if (pattern.isEmpty() || template.isEmpty()) return null

        val regexBody = StringBuilder()
        val groups = ArrayList<GroupKind>()
        var i = 0
        var literalCount = 0

        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '<') {
                val close = pattern.indexOf('>', i + 1)
                if (close < 0) return null
                val tag = pattern.substring(i + 1, close)
                when {
                    tag.startsWith("n:") -> {
                        val (minLen, maxLen) = parseRange(tag.removePrefix("n:")) ?: return null
                        val hanMax = if (maxLen <= 2) maxLen + 1 else maxOf(maxLen, 8)
                        regexBody.append("([0-9]{$minLen,$maxLen}|[$HAN_DIGITS]{$minLen,$hanMax})")
                        groups.add(GroupKind.NUMBER)
                    }
                    tag.startsWith("y:") -> {
                        val (minLen, maxLen) = parseRange(tag.removePrefix("y:")) ?: return null
                        regexBody.append("([0-9$HAN_SIMPLE_DIGITS]{$minLen,$maxLen})")
                        groups.add(GroupKind.DECIMAL_DIGITS)
                    }
                    tag == "L" -> {
                        regexBody.append("([$CLASSIFIER_CHARS])")
                        groups.add(GroupKind.CLASSIFIER)
                    }
                    else -> return null
                }
                i = close + 1
            } else if (ch == '(') {
                regexBody.append("(?:")
                i++
            } else if (ch == ')' || ch == '|' || ch == '?') {
                regexBody.append(ch)
                i++
            } else if (ch in REGEX_META_CHARS) {
                regexBody.append('\\').append(ch)
                literalCount++
                i++
            } else {
                regexBody.append(ch)
                literalCount++
                i++
            }
        }

        val compiledRegex = runCatching { Regex(regexBody.toString()) }.getOrNull() ?: return null
        val triggerChars = extractTriggerChars(pattern)
        val specificity = literalCount * 10 + pattern.length
        return PendingRule(
            compiled = CompiledRule(compiledRegex, groups, template, specificity),
            firstLiteralChar = triggerChars,
            specificity = specificity,
        )
    }

    private fun extractTriggerChars(pattern: String): Set<Char>? {
        if (pattern.startsWith("<n:") || pattern.startsWith("<y:")) return null
        if (pattern.startsWith("(")) {
            val close = pattern.indexOf(')')
            if (close > 1) {
                val inner = pattern.substring(1, close)
                val optional = close + 1 < pattern.length && pattern[close + 1] == '?'
                val out = LinkedHashSet<Char>()
                for (alt in inner.split('|')) {
                    if (alt.isNotEmpty() && alt[0] != '<') {
                        out.add(alt[0])
                    }
                }
                if (optional) {
                    val rest = pattern.substring(close + 2)
                    val restTriggers = extractTriggerChars(rest) ?: return null
                    out.addAll(restTriggers)
                }
                return out.ifEmpty { null }
            }
        }
        return setOf(pattern[0])
    }

    private fun parseRange(raw: String): Pair<Int, Int>? {
        val parts = raw.split('-')
        if (parts.size != 2) return null
        val a = parts[0].toIntOrNull() ?: return null
        val b = parts[1].toIntOrNull() ?: return null
        return a to b
    }

    companion object {
        val EMPTY = QtNumberRules(emptyList())

        private const val HAN_DIGITS = "零〇一二两三四五六七八九十百千万亿"
        private const val HAN_SIMPLE_DIGITS = "零〇一二三四五六七八九"
        private const val CLASSIFIER_CHARS = "章卷集话节篇部回层级阶重品代季期轮次个条项名位"
        private val REGEX_META_CHARS = setOf('.', '+', '*', '^', '$', '[', ']', '{', '}', '\\')

        private val HAN_DIGIT_VALUE = mapOf(
            '零' to 0L,
            '〇' to 0L,
            '一' to 1L,
            '二' to 2L,
            '两' to 2L,
            '三' to 3L,
            '四' to 4L,
            '五' to 5L,
            '六' to 6L,
            '七' to 7L,
            '八' to 8L,
            '九' to 9L,
        )

        private val CLASSIFIER_MAP = mapOf(
            "章" to "Chương",
            "卷" to "Quyển",
            "集" to "Tập",
            "话" to "Hồi",
            "节" to "Tiết",
            "篇" to "Thiên",
            "部" to "Bộ",
            "回" to "Hồi",
            "层" to "Tầng",
            "级" to "Cấp",
            "阶" to "Giai",
            "重" to "Trọng",
            "品" to "Phẩm",
            "代" to "Đời",
            "季" to "Mùa",
            "期" to "Kỳ",
            "轮" to "Vòng",
            "次" to "Lần",
            "个" to "Cái",
            "条" to "Điều",
            "项" to "Mục",
            "名" to "Hạng",
            "位" to "Vị",
        )

        private fun isNumericChar(ch: Char): Boolean = ch in '0'..'9' || ch in HAN_DIGITS

        internal fun formatNumberToken(raw: String): String {
            if (raw.isEmpty()) return raw
            if (raw.all { it in '0'..'9' }) return raw
            return parseChineseNumber(raw)?.toString() ?: raw
        }

        internal fun formatDecimalDigits(raw: String): String {
            if (raw.isEmpty()) return raw
            val out = StringBuilder(raw.length)
            for (ch in raw) {
                val digit = HAN_DIGIT_VALUE[ch]
                if (digit != null) {
                    out.append(digit)
                } else {
                    out.append(ch)
                }
            }
            return out.toString()
        }

        internal fun parseChineseNumber(raw: String): Long? {
            if (raw.isEmpty()) return null
            // Pure positional sequence like 二〇二六 -> 2026
            if (raw.length >= 2 && raw.none { it in "十百千万亿" } && raw.all { it in HAN_DIGIT_VALUE }) {
                var acc = 0L
                for (ch in raw) {
                    acc = acc * 10L + (HAN_DIGIT_VALUE[ch] ?: return null)
                }
                return acc
            }

            var total = 0L
            var section = 0L
            var current = 0L
            var hasCurrent = false

            for (ch in raw) {
                val d = HAN_DIGIT_VALUE[ch]
                if (d != null) {
                    current = d
                    hasCurrent = true
                    continue
                }
                when (ch) {
                    '十' -> {
                        section += (if (hasCurrent) current else 1L) * 10L
                        current = 0L
                        hasCurrent = false
                    }
                    '百' -> {
                        section += (if (hasCurrent) current else 1L) * 100L
                        current = 0L
                        hasCurrent = false
                    }
                    '千' -> {
                        section += (if (hasCurrent) current else 1L) * 1000L
                        current = 0L
                        hasCurrent = false
                    }
                    '万' -> {
                        section += if (hasCurrent) current else 0L
                        total += (if (section == 0L) 1L else section) * 10_000L
                        section = 0L
                        current = 0L
                        hasCurrent = false
                    }
                    '亿' -> {
                        section += if (hasCurrent) current else 0L
                        total += (if (section == 0L) 1L else section) * 100_000_000L
                        section = 0L
                        current = 0L
                        hasCurrent = false
                    }
                    else -> return null
                }
            }
            if (hasCurrent) section += current
            return total + section
        }
    }
}
