package com.chmouel.liseur.mymoxhimt

/**
 * What a Marian model can be given besides the sentence to translate.
 *
 * The graphs are trained on one Chinese sentence in, one Vietnamese sentence
 * out, and they see at most [MoxhiConfig.maxPositionEmbeddings] positions, so
 * the earlier text helps only when it is SHORT and stays out of the way of the
 * sentence being asked about. Splitting is deliberately simple: the window
 * upstream joins sentences with a space or a line break, and both the Chinese
 * and the Vietnamese answers end with a terminator, so a terminator scan is
 * enough to get the parts back apart. Pure for the JVM tests.
 */
internal object MoxhiContext {
    /**
     * Positions left unused by a joint source. The answer needs none of them
     * (they are output-side), but a source that lands exactly on the cap has
     * been seen to shift attention off the last real token.
     */
    const val RESERVE = 8

    private const val MAX_PARTS = 64

    /**
     * [text] as its sentences: split after a terminator (`。！？…` and
     * `.!?…`), with a closing quote or bracket taken along with the sentence
     * it ends. Blanks are dropped, and a text with no terminator is one part.
     */
    fun sentences(text: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var index = 0
        while (index < text.length) {
            val char = text[index]
            val prev = if (index > 0) text[index - 1] else null
            index++
            if (char.isWhitespace() && current.isEmpty()) continue
            current.append(char)
            val isDecimalDot = char == '.' && prev?.isDigit() == true && text.getOrNull(index)?.isDigit() == true
            if (char in TERMINATORS && !isDecimalDot) {
                while (index < text.length && text[index] in TERMINATORS) {
                    current.append(text[index])
                    index++
                }
                while (index < text.length && text[index] in CLOSERS) {
                    current.append(text[index])
                    index++
                }
                add(parts, current.toString())
                current.setLength(0)
                if (parts.size == MAX_PARTS) break
            }
        }
        add(parts, current.toString())
        return parts
    }

    /**
     * The translation of [passage] inside a [reply] that covers
     * [parts] sentences: the last part, or null when the reply did not
     * split into that many parts, which is the model refusing the joint
     * input and the caller's cue to ask for the sentence alone. A tail is
     * accepted only when it stands as a sentence of its own: letters or digits
     * in it, and a terminator at its end. Measured on a phone (12/2026), a
     * joint answer often runs two sentences together and stops mid-quote, and
     * showing that half sentence is worse than showing no context at all.
     */
    fun tail(reply: String, parts: Int): String? {
        val split = sentences(reply)
        if (split.size != parts) return null
        val last = split.last().trim()
        if (last.any { it.isLetterOrDigit() }.not()) return null
        if (!endsSentence(last)) return null
        return last
    }

    /** Whether [text] ends on a terminator, past any quote or bracket that closes it. */
    private fun endsSentence(text: String): Boolean {
        val end = text.trimEnd().trimEnd(*CLOSERS.toCharArray())
        return end.isNotEmpty() && end.last() in TERMINATORS
    }

    private fun add(parts: MutableList<String>, part: String) {
        val trimmed = part.trim()
        if (trimmed.isNotEmpty()) parts.add(trimmed)
    }

    private const val TERMINATORS = "。！？.!?…"
    private const val CLOSERS = "”\"’)）»」』"
}
