package com.chmouel.liseur.mymoxhimt

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle

/**
 * Dialogue spans in a translation: the text inside paired quotes, marks
 * included. Chinese novels quote speech with “...” or 「...」; the model
 * may also emit straight "...". An unmatched opener is left plain.
 */
internal object MoxhiDialogueText {
    private val CLOSERS = mapOf(
        '"' to '"',
        '“' to '”',
        '「' to '」',
        '『' to '』',
    )

    fun quotedRanges(text: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var at = 0
        while (at < text.length) {
            val closer = CLOSERS[text[at]]
            if (closer == null) {
                at++
                continue
            }
            val end = text.indexOf(closer, at + 1)
            if (end < 0) {
                at++
                continue
            }
            ranges.add(at..end)
            at = end + 1
        }
        return ranges
    }

    /** [text] with every quoted span in italics, for the translation sheet. */
    fun annotated(text: String): AnnotatedString = buildAnnotatedString {
        append(text)
        for (range in quotedRanges(text)) {
            addStyle(SpanStyle(fontStyle = FontStyle.Italic), range.first, range.last + 1)
        }
    }
}
