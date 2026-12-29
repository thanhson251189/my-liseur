package com.chmouel.liseur.myenmt

/**
 * Splits long Chinese sentences on clause punctuation so OPUS-MT (`opus-mt-zh-en`),
 * trained mainly on short subtitles, does not drop trailing clauses.
 */
data class ChineseClausePlan(
    val leadingQuote: String,
    val trailingQuote: String,
    val clauses: List<String>,
)

object ChineseClauseSplitter {
    const val DEFAULT_MAX_CHARS = 24

    private val QUOTE_PAIRS = listOf(
        '「' to '」',
        '『' to '』',
        '“' to '”',
        '"' to '"',
    )
    private val CLAUSE_DELIMS = setOf('，', '；', ',', ';')

    /**
     * Returns a multi-clause plan when [text] exceeds [maxChars] and contains
     * splittable clause boundaries, or `null` when it should be translated whole.
     */
    fun split(text: String, maxChars: Int = DEFAULT_MAX_CHARS): ChineseClausePlan? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null

        val (leadingQuote, trailingQuote, body) = unwrapOuterQuote(trimmed)
        if (body.length <= maxChars) return null

        val rawParts = splitClauses(body)
        if (rawParts.size <= 1) return null

        val packed = packParts(rawParts, maxChars)
        if (packed.size <= 1) return null

        val clauses = packed.mapIndexed { index, chunk ->
            val piece = chunk.trim()
            if (index < packed.lastIndex && piece.isNotEmpty() && piece.last() in CLAUSE_DELIMS) {
                piece.dropLast(1) + '。'
            } else {
                piece
            }
        }
        return ChineseClausePlan(leadingQuote, trailingQuote, clauses)
    }

    /** Joins translated clauses back with spaces and restores any unwrapped quote pair. */
    fun join(plan: ChineseClausePlan, translatedClauses: List<String>): String {
        val body = translatedClauses.map(String::trim).filter(String::isNotEmpty).joinToString(" ")
        if (body.isEmpty()) return ""
        return plan.leadingQuote + body + plan.trailingQuote
    }

    private fun unwrapOuterQuote(text: String): Triple<String, String, String> {
        if (text.length < 2) return Triple("", "", text)
        for ((open, close) in QUOTE_PAIRS) {
            if (text.first() != open || text.last() != close) continue
            val inner = text.substring(1, text.lastIndex)
            val balanced = if (open == close) {
                open !in inner
            } else {
                open !in inner && close !in inner
            }
            if (balanced) return Triple("“", "”", inner)
        }
        return Triple("", "", text)
    }

    private fun splitClauses(body: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        for (i in body.indices) {
            val ch = body[i]
            current.append(ch)
            val isNumericComma = ch == ',' &&
                i > 0 && i < body.lastIndex &&
                body[i - 1].isDigit() && body[i + 1].isDigit()
            if (ch in CLAUSE_DELIMS && !isNumericComma) {
                val part = current.toString().trim()
                if (part.isNotEmpty()) parts.add(part)
                current.setLength(0)
            }
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) parts.add(tail)
        return parts
    }

    private fun packParts(parts: List<String>, maxChars: Int): List<String> {
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        for (part in parts) {
            if (current.isNotEmpty() && current.length + part.length > maxChars) {
                chunks.add(current.toString())
                current.setLength(0)
            }
            current.append(part)
        }
        if (current.isNotEmpty()) chunks.add(current.toString())
        return chunks
    }
}
