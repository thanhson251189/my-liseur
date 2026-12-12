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
     * [italicFamily] should be a family carrying a genuinely slanted face:
     * the theme's own serif italic is near-upright and misses a Vietnamese
     * letter, so relying on the ambient style can draw plain text.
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
 * The bundled face for MoxhiMT dialogue italics. Inter-Italic is the one
 * shipped font that both slants for real (-9.4 degrees) and covers every
 * Vietnamese letter; the app's serif italics fail one of the two.
 */
@Composable
fun moxhiDialogueItalicFamily(): FontFamily {
    val assets = LocalContext.current.resources.assets
    return remember(assets) {
        FontFamily(Font("fonts/Inter-Italic.ttf", assets, style = FontStyle.Italic))
    }
}
