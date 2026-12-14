package com.chmouel.liseur.mytextfix

import kotlin.math.ceil

/**
 * Finding the junk a scraped book repeats: the advertisement paragraph
 * every chapter carries, and the chapter file that is a copy of one
 * already kept under the same name.
 *
 * Pure string work over chapter HTML so it is JVM-testable; the feature
 * calls feed it samples and use what comes back at open time.
 */
internal object JunkDetect {
    /** A paragraph shorter than this is never a junk signature: chapter names and "Chương 5" are safe. */
    const val MIN_SIGNATURE_CHARS = 12

    /** The fewest chapters a paragraph must repeat in to count as junk. */
    const val MIN_SIGNATURE_FILES = 3

    /** Of the sampled chapters, the share a paragraph must appear in, so a line common to two of ten passes for prose. */
    private const val MIN_SIGNATURE_RATIO = 0.5

    /** Whitespace-collapsed, trimmed text, so the same ad written across files with different padding is one signature. */
    fun normalize(text: String): String {
        val out = StringBuilder(text.length)
        var space = false
        for (char in text) {
            if (char.isWhitespace()) {
                space = out.isNotEmpty()
            } else {
                if (space) out.append(' ')
                space = false
                out.append(char)
            }
        }
        return out.toString()
    }

    /** A chapter title judged equal when the same words sit in it, however spaced or cased. */
    fun sameTitle(a: String, b: String): Boolean =
        normalize(a).equals(normalize(b), ignoreCase = true)

    /** The normalized text of every paragraph long enough to be a junk candidate. */
    fun paragraphTexts(html: String): List<String> =
        BLOCK.findAll(html)
            .map { block -> decodeEntities(STRIP_TAGS.replace(block.groupValues[1], " ")) }
            .map(::normalize)
            .filter { it.length >= MIN_SIGNATURE_CHARS }
            .toList()

    /**
     * Paragraph texts repeated across [samples], one list per sampled
     * chapter: what shows up in [MIN_SIGNATURE_FILES] chapters at least
     * and half the sample is furniture of every page, not the story.
     */
    fun signatures(samples: List<List<String>>): Set<String> {
        if (samples.size < MIN_SIGNATURE_FILES) return emptySet()
        val files = HashMap<String, Int>()
        for (chapter in samples) {
            for (paragraph in chapter.distinct()) files.merge(paragraph, 1, Int::plus)
        }
        val floor = maxOf(MIN_SIGNATURE_FILES, ceil(samples.size * MIN_SIGNATURE_RATIO).toInt())
        return files.filterKeys { it.length >= MIN_SIGNATURE_CHARS }.filterValues { it >= floor }.keys
    }

    /** [html] with whole paragraphs whose text is in [junk] removed. */
    fun stripBlocks(html: String, junk: Set<String>): String {
        if (junk.isEmpty()) return html
        val out = StringBuilder(html.length)
        var at = 0
        for (block in BLOCK.findAll(html)) {
            val text = normalize(decodeEntities(STRIP_TAGS.replace(block.groupValues[1], " ")))
            if (text in junk) {
                out.append(html, at, block.range.first)
                at = block.range.last + 1
            }
        }
        out.append(html, at, html.length)
        return out.toString()
    }

    /**
     * Repairs the nested-paragraph tag soup web converters write —
     * `<p><p style=…>text</p></p>` — which makes the WebView's XHTML parser
     * fail and print its "This page contains the following errors" box
     * over the chapter. Dropping the wrapper's opening tag and collapsing
     * its doubled closing tag leaves the inner paragraph, which is what
     * the converter meant. Only adjacent closings collapse, so two real
     * sibling paragraphs never merge.
     */
    fun repairParagraphs(html: String): String {
        var current = html
        while (NESTED_OPEN.containsMatchIn(current)) {
            val next = NESTED_CLOSE.replace(NESTED_OPEN.replace(current, ""), "</p>")
            if (next == current) break
            current = next
        }
        return current
    }

    /**
     * [html] with chapter-title echoes dropped: web-novel files repeat the
     * title line two or three times under the real heading, and scrapers
     * paste the same line twice in a row. Only the opening blocks check
     * against the title, and short lines stay untouched so brief repeated
     * dialogue or scene breaks survive.
     */
    fun stripRepeats(html: String): String {
        val out = StringBuilder(html.length)
        var at = 0
        var title: String? = null
        var previous: String? = null
        var nonEmptyBlocks = 0
        for (block in BLOCKS.findAll(html)) {
            val text = normalize(decodeEntities(STRIP_TAGS.replace(block.value, " ")))
            out.append(html, at, block.range.first)
            val keep = if (text.isEmpty()) {
                true
            } else {
                nonEmptyBlocks++
                if (nonEmptyBlocks == 1) {
                    if (text.any { it.isLetterOrDigit() }) title = text
                    previous = text
                    true
                } else {
                    val titleEcho = nonEmptyBlocks <= MAX_TITLE_ECHO_BLOCKS &&
                        title != null &&
                        text.equals(title, ignoreCase = true)
                    val adjacentDuplicate = text.length >= MIN_REPEAT_CHARS &&
                        previous != null &&
                        text.equals(previous, ignoreCase = true)
                    if (titleEcho || adjacentDuplicate) {
                        false
                    } else {
                        previous = text
                        true
                    }
                }
            }
            if (keep) out.append(block.value)
            at = block.range.last + 1
        }
        out.append(html, at, html.length)
        return out.toString()
    }

    /**
     * Whether [chapter] reads identical to one kept before it of the same
     * name: its whole normalized text, compared by the caller from digests.
     */
    fun digest(text: String): String = normalize(decodeEntities(text))

    /** The basic named entities a scraped paragraph hides behind, numeric ones included. */
    fun decodeEntities(text: String): String {
        if (!text.contains('&')) return text
        var out = text
            .replace("&nbsp;", " ").replace("&#160;", " ")
            .replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&apos;", "'").replace("&#39;", "'")
        // Other numeric references are rare; decode them one pass rather than not at all.
        out = NUMERIC.replace(out) { match ->
            val code = match.groupValues[1].toIntOrNull() ?: return@replace match.value
            code.takeIf { it in 32..0x10FFFF }?.let { String(Character.toChars(it)) } ?: match.value
        }
        return out
    }

    private const val MIN_REPEAT_CHARS = 8
    private const val MAX_TITLE_ECHO_BLOCKS = 4
    private val BLOCK = Regex("<p\\b[^>]*>(.*?)</p>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val BLOCKS = Regex("(?is)<(p|h[1-6])\\b[^>]*>.*?</\\1>")
    private val NESTED_OPEN = Regex("(?is)<p\\b[^>]*>(?=\\s*<p\\b)")
    private val NESTED_CLOSE = Regex("(?is)</p>(?:\\s*</p>)+")
    private val STRIP_TAGS = Regex("<[^>]+>")
    private val NUMERIC = Regex("&#(\\d{1,6});")
}

/**
 * What to hide of a book's chapters whose names repeat. Within one name,
 * a chapter identical to one kept is a copy: [copies] leaves the contents
 * list and the reading order. One with its own text was split by the
 * scraper, not duplicated: [continuations] only leave the contents list,
 * so every word stays readable.
 */
internal data class ChapterDuplicates(
    val copies: Set<String>,
    val continuations: Set<String>,
) {
    val hiddenFromContents: Set<String> get() = copies + continuations
}

/**
 * Groups [chapters] by name and says which later ones repeat an earlier
 * chapter. [digestOf] reads a chapter's text, and may return null when it
 * cannot or will not read it — unknown is treated as different, never as
 * a copy.
 */
internal fun duplicateChapters(chapters: List<Pair<String, String>>, digestOf: (String) -> String?): ChapterDuplicates {
    val copies = mutableSetOf<String>()
    val continuations = mutableSetOf<String>()
    chapters.groupBy { JunkDetect.normalize(it.first).lowercase() }
        .filter { (_, group) -> group.size > 1 }
        .forEach { (_, group) ->
            val kept = mutableSetOf<String>()
            group.forEachIndexed { index, (_, key) ->
                if (index == 0) {
                    kept += digestOf(key)?.takeIf { it.isNotEmpty() } ?: UNIQUE_NOT_READ
                } else {
                    val digest = digestOf(key)
                    if (digest != null && digest.isNotEmpty() && digest in kept) {
                        copies += key
                    } else {
                        continuations += key
                        if (digest != null && digest.isNotEmpty()) kept += digest
                    }
                }
            }
        }
    return ChapterDuplicates(copies, continuations)
}

/** A first chapter whose text could not be read never marks later ones as its copy. */
private val UNIQUE_NOT_READ = "\u0000unread"
