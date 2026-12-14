package com.chmouel.liseur.mymoxhimt

/**
 * Repairing what the model does to punctuation, never to its words.
 *
 * Measured on a phone (12/2026) over the speed test's 64 answers, the four sets
 * translated ordinary long web-novel sentences cleanly — no repetition, no drift,
 * Hán Việt terms right — but about one answer in five came back with damaged
 * quotation marks or no ending mark at all:
 *
 * - straight `"` where the book uses `“` `”`, sometimes one of each in the same
 *   sentence, which reads wrong in Vietnamese and leaves the dialogue-italic
 *   matcher with a pair it cannot find;
 * - a sentence that simply stops: "…ngay cả gió cũng không dám thổi nữa";
 * - a quote opened and never filled: "…hắn chậm rãi mở lời: “".
 *
 * All three are mechanical, so they are fixed mechanically. Nothing here may add,
 * remove or change a word: a missing quote is a shape problem, an empty quote is
 * dropped rather than filled with invented text, and a sentence that the model
 * cut short stays cut short — the reader sees the model's own limits, not ours.
 */
internal object MoxhiPolish {
    private const val OPEN = '“'
    private const val CLOSE = '”'

    /** [answer] as the model gave it for [source], with its punctuation repaired. */
    fun repair(source: String, answer: String): String {
        var text = answer.trim().replace(SPACES, " ")
        if (text.isEmpty()) return text
        text = curlyQuotes(text)
        text = dropEmptyQuote(text)
        return ending(source, text)
    }

    /**
     * Straight quotes become typographic ones, alternating open and close, which is
     * what the books (and Vietnamese setting) use. Text inside is untouched.
     */
    private fun curlyQuotes(text: String): String {
        if ('"' !in text) return text
        val out = StringBuilder(text.length)
        var open = true
        for (char in text) {
            when (char) {
                OPEN -> {
                    out.append(char)
                    open = false
                }
                CLOSE -> {
                    out.append(char)
                    open = true
                }
                '"' -> {
                    out.append(if (open) OPEN else CLOSE)
                    open = !open
                }
                else -> out.append(char)
            }
        }
        return out.toString()
    }

    /**
     * A quote opened at the very end and never spoken — "mở lời: “" — is dropped:
     * the mark promises words the model did not give, and leaving it dangling makes
     * the page look broken. What the sentence said up to there is kept as it is.
     */
    private fun dropEmptyQuote(text: String): String {
        val body = text.trimEnd()
        if (body.isEmpty() || body.last() != OPEN) return text
        val without = body.dropLast(1).trimEnd()
        // Only when the quote had nothing in it at all, and there was something to say.
        return if (without.isEmpty() || without.endsWith(OPEN)) text else without
    }

    /**
     * A sentence with no ending mark gets the one its Chinese source ends with,
     * placed inside a closing quote where the sentence ends with one (`…nói: “X.”`).
     * A source that itself has no terminator is left alone: inventing a full stop
     * for a line the book left open would be wrong.
     */
    private fun ending(source: String, text: String): String {
        val sourceEnd = source.trimEnd().trimEnd(*TRAILING_CLOSERS)
        val mark = sourceEnd.lastOrNull()?.takeIf { it in TERMINATORS } ?: return text
        val closer = text.lastOrNull()?.takeIf { it in CLOSING_QUOTES }
        val body = if (closer != null) text.dropLast(1).trimEnd() else text
        if (body.isEmpty()) return text
        val last = body.last()
        // Already ended, or hanging on a colon or an opening quote: a full stop
        // there would be the app's punctuation, not the model's sentence.
        if (last in TERMINATORS || last in OPENERS) return text
        return if (closer != null) "$body${roman(mark)}$closer" else "$body${roman(mark)}"
    }

    /** Chinese marks and their Vietnamese shapes: the book's own halfwidth forms. */
    private fun roman(mark: Char): Char = when (mark) {
        '。' -> '.'
        '！' -> '!'
        '？' -> '?'
        else -> mark
    }

    private val TERMINATORS = charArrayOf('。', '！', '？', '…', '.', '!', '?')
    private val TRAILING_CLOSERS = charArrayOf('”', '"', '’', ')', '）', '»', '」', '』')
    private val CLOSING_QUOTES = charArrayOf(CLOSE, '」', '』')

    /** Marks a sentence may trail off with, where no ending mark belongs. */
    private val OPENERS = charArrayOf(':', ',', ';', '-', '(', OPEN, CLOSE, '「', '『')

    private val SPACES = Regex(" {2,}")
}
