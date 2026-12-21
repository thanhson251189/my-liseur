package com.chmouel.liseur.mymoxhimt

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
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

    /**
     * [text] with every quoted span in italics, for the translation sheet.
     * [italicFamily] should carry only a normal face of the font already in
     * use: the platform then synthesises the slant from that very face,
     * instead of swapping to another family whose italic is more visible.
     */
    fun annotated(text: String, italicFamily: FontFamily? = null): AnnotatedString = buildAnnotatedString {
        append(text)
        val style = SpanStyle(fontStyle = FontStyle.Italic, fontFamily = italicFamily)
        for (range in quotedRanges(text)) {
            addStyle(style, range.first, range.last + 1)
        }
    }
}

/**
 * The normal-only Literata face for dialogue italics in the translation
 * sheet: the theme draws in Literata, whose own italic tilts only -2 degrees
 * and misses a Vietnamese letter. Keeping the normal file and leaving the
 * slant to the platform keeps the reading font without swapping to Inter.
 */
@Composable
fun moxhiDialogueItalicFamily(): FontFamily {
    val assets = LocalContext.current.resources.assets
    return remember(assets) {
        FontFamily(Font("fonts/Literata.ttf", assets))
    }
}
