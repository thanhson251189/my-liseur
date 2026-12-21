package com.chmouel.liseur.myimport

import com.google.re2j.Pattern
import kotlinx.coroutines.CancellationException

/**
 * Splits the text of a picked file into chapters, without touching the disk.
 *
 * Chapter headings are recognised by the shapes novels use: `第一章 …`,
 * `序章`, `Chapter 12`, Markdown `#` headings, or the reader's own regular
 * expression. A file with fewer than two headings (a plain dump, a short
 * story) is cut into parts of a bounded size instead, so one chapter never
 * grows into a multi-megabyte XHTML page Readium would have to lay out at
 * once.
 */
object ImportChapterSplitter {
    const val MAX_CHAPTERS = 10_000
    const val MAX_TITLE = 200
    const val DEFAULT_PART_CHARS = 20_000

    private val AUTO_HEADINGS = listOf(
        Regex("""^\s*第[0-9０-９零〇一二三四五六七八九十百千万两]+[章节節回卷集部篇幕][^\n]{0,40}\s*$"""),
        Regex("""^\s*(?:序章|楔子|引子|前言|序言|后记|後記|尾声|尾聲|终章|終章|番外)[^\n]{0,40}\s*$"""),
        Regex("""^\s*(?:Chapter|CHAPTER|Ch\.)\s*[0-9IVXLCivxlc]+[^\n]{0,60}\s*$"""),
        Regex("""^\s*(?:Prologue|Epilogue|Introduction|Foreword|Afterword)\b[^\n]{0,60}\s*$""", RegexOption.IGNORE_CASE),
    )

    private val MD_HEADING = Regex("""^\s{0,3}(#{1,3})\s+(\S.*)$""")

    data class Metadata(val title: String?, val author: String?)

    private val META_TITLE = Regex("""^\s*(?:书名|書名|Title)\s*[:：]\s*(.+?)\s*$""", RegexOption.IGNORE_CASE)
    private val META_AUTHOR = Regex("""^\s*(?:作者|Author)\s*[:：]\s*(.+?)\s*$""", RegexOption.IGNORE_CASE)

    /** Reads a `书名：…` / `作者：…` line near the top, the way downloaded novels carry them. */
    fun detectMetadata(text: String): Metadata {
        var title: String? = null
        var author: String? = null
        var seen = 0
        for (line in text.lineSequence()) {
            if (seen++ > 80) break
            if (title == null) META_TITLE.find(line)?.let { title = it.groupValues[1].take(MAX_TITLE) }
            if (author == null) META_AUTHOR.find(line)?.let { author = it.groupValues[1].take(MAX_TITLE) }
            if (title != null && author != null) break
        }
        return Metadata(title, author)
    }

    /** [text] without the title/author lines [detectMetadata] read, so they do not become a chapter. */
    fun stripMetadata(text: String, cancelled: () -> Boolean = { false }): String =
        stripMetadataLines(text, cancelled).joinToString("\n")

    /**
     * [text] as normalized lines with the title/author lines [detectMetadata] read
     * removed. The import splits these lines directly, so a big file is not copied
     * twice whole (once as stripped text, again as its line list).
     */
    fun stripMetadataLines(text: String, cancelled: () -> Boolean = { false }): List<String> {
        val lines = normalizeLines(text)
        val kept = ArrayList<String>(lines.size)
        var seen = 0
        var droppedTitle = false
        var droppedAuthor = false
        for (line in lines) {
            if (cancelled()) throw CancellationException()
            if (seen++ <= 80) {
                if (!droppedTitle && META_TITLE.matches(line)) {
                    droppedTitle = true
                    continue
                }
                if (!droppedAuthor && META_AUTHOR.matches(line)) {
                    droppedAuthor = true
                    continue
                }
            }
            kept += line
        }
        return kept
    }

    private fun normalizeLines(text: String): List<String> =
        text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

    fun split(
        text: String,
        custom: String? = null,
        markdown: Boolean = false,
        maxPartChars: Int = DEFAULT_PART_CHARS,
        preambleLabel: String = "Introduction",
        partLabel: (Int) -> String = { "Part ${it + 1}" },
        cancelled: () -> Boolean = { false },
    ): List<SplitChapter> = splitLines(
        lines = normalizeLines(text),
        custom = custom,
        markdown = markdown,
        maxPartChars = maxPartChars,
        preambleLabel = preambleLabel,
        partLabel = partLabel,
        cancelled = cancelled,
    )

    fun splitLines(
        lines: List<String>,
        custom: String? = null,
        markdown: Boolean = false,
        maxPartChars: Int = DEFAULT_PART_CHARS,
        preambleLabel: String = "Introduction",
        partLabel: (Int) -> String = { "Part ${it + 1}" },
        cancelled: () -> Boolean = { false },
    ): List<SplitChapter> {
        val customPattern = custom?.let(::compileChapterPattern)
        val headings = ArrayList<Pair<Int, String>>()
        for ((index, line) in lines.withIndex()) {
            if (cancelled()) throw CancellationException()
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val title = when {
                // The reader's own pattern takes precedence over every built-in shape,
                // Markdown `#` headings included (a .md/.html import can override them).
                customPattern != null ->
                    if (trimmed.length <= 120 && customPattern.matcher(trimmed).lookingAt()) trimmed else null
                markdown && MD_HEADING.matches(trimmed) ->
                    MD_HEADING.find(trimmed)!!.groupValues[2].trim()
                trimmed.length <= 80 && AUTO_HEADINGS.any { it.matches(trimmed) } -> trimmed
                else -> null
            }
            if (!title.isNullOrBlank()) headings += index to title.take(MAX_TITLE)
        }

        val raw = ArrayList<SplitChapter>()
        val firstHeading = headings.firstOrNull()?.first ?: lines.size
        val preamble = lines.subList(0, firstHeading).joinToString("\n").trim()
        if (preamble.isNotEmpty() && headings.isNotEmpty()) raw += SplitChapter(preambleLabel, preamble)
        if (headings.isEmpty()) {
            raw += SplitChapter("", lines.joinToString("\n").trim())
        } else {
            for ((position, heading) in headings.withIndex()) {
                if (cancelled()) throw CancellationException()
                val start = heading.first + 1
                val end = headings.getOrNull(position + 1)?.first ?: lines.size
                val body = lines.subList(start, end).joinToString("\n").trim()
                raw += SplitChapter(heading.second, body)
            }
        }

        val chapters = ArrayList<SplitChapter>()
        for (chapter in raw) {
            if (cancelled()) throw CancellationException()
            if (chapter.text.isBlank()) {
                // A heading with nothing under it is a page break, not a chapter.
                continue
            }
            if (chapter.text.length <= maxPartChars) {
                chapters += chapter
            } else {
                chapters += splitLong(chapter, maxPartChars, partLabel, cancelled)
            }
            if (chapters.size > MAX_CHAPTERS) {
                throw ImportException(ImportError.TOO_MANY_CHAPTERS, MAX_CHAPTERS.toString())
            }
        }
        if (chapters.isEmpty()) throw ImportException(ImportError.NO_TEXT)
        return if (chapters.size == 1 && chapters[0].title.isBlank()) {
            listOf(chapters[0].copy(title = partLabel(0)))
        } else {
            chapters
        }
    }

    /** Null when [pattern] is a valid chapter pattern for the linear-time engine, else its error. */
    fun chapterPatternError(pattern: String): String? = try {
        compileChapterPattern(pattern)
        null
    } catch (e: ImportException) {
        e.detail ?: e.message ?: "invalid"
    }

    /**
     * Compiles the reader's chapter pattern with RE2J, which matches in linear time and
     * never backtracks: `(a+)+$` cannot wedge the import thread on Android, where ICU
     * regex backtracks inside native code and ignores any deadline on the input.
     * Lookaround, backreferences and other RE2-unsupported syntax are refused as BAD_PATTERN.
     */
    private fun compileChapterPattern(pattern: String): Pattern = try {
        Pattern.compile(pattern)
    } catch (e: com.google.re2j.PatternSyntaxException) {
        throw ImportException(ImportError.BAD_PATTERN, e.message ?: pattern)
    }


    private fun splitLong(
        chapter: SplitChapter,
        maxPartChars: Int,
        partLabel: (Int) -> String,
        cancelled: () -> Boolean,
    ): List<SplitChapter> {
        val paragraphs = paragraphsOf(chapter.text, cancelled)
        val parts = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotBlank()) parts += current.toString().trim()
            current.setLength(0)
        }
        for (paragraph in paragraphs) {
            if (cancelled()) throw CancellationException()
            if (paragraph.length > maxPartChars) {
                flush()
                var at = 0
                while (at < paragraph.length) {
                    val end = (at + maxPartChars).coerceAtMost(paragraph.length)
                    parts += paragraph.substring(at, end)
                    at = end
                }
                continue
            }
            if (current.isNotEmpty() && current.length + paragraph.length + 1 > maxPartChars) flush()
            if (current.isNotEmpty()) current.append('\n')
            current.append(paragraph)
        }
        flush()
        if (parts.size <= 1) return listOf(chapter)
        val base = chapter.title.ifBlank { partLabel(0) }
        return parts.mapIndexed { index, part ->
            SplitChapter("$base (${index + 1}/${parts.size})", part)
        }
    }

    /**
     * Paragraphs of a chapter body: a blank line always ends one, a line that
     * ends a sentence ends one too, and otherwise the next line continues it
     * with a space between Latin words (and none beside CJK, where the
     * newline was only a hard wrap).
     */
    fun paragraphsOf(text: String, cancelled: () -> Boolean = { false }): List<String> {
        val paragraphs = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            val paragraph = current.toString().trim()
            if (paragraph.isNotEmpty()) paragraphs += paragraph
            current.setLength(0)
        }
        for (raw in text.split('\n')) {
            if (cancelled()) throw CancellationException()
            val line = raw.trim()
            if (line.isEmpty()) {
                flush()
                continue
            }
            if (current.isNotEmpty()) {
                val last = current.last()
                val first = line.first()
                if (needsSpaceBetween(last, first)) current.append(' ')
            }
            current.append(line)
            if (endsSentence(line)) flush()
        }
        flush()
        return paragraphs
    }

    private fun needsSpaceBetween(last: Char, first: Char): Boolean {
        if (isCjk(last) || isCjk(first)) return false
        return (last.isLetterOrDigit() || last == ',' || last == '.') && (first.isLetterOrDigit() || first == '"' || first == '\'')
    }

    private fun isCjk(c: Char): Boolean {
        val block = Character.UnicodeBlock.of(c) ?: return false
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
            block == Character.UnicodeBlock.HIRAGANA ||
            block == Character.UnicodeBlock.KATAKANA ||
            block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
            block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
    }

    private fun endsSentence(line: String): Boolean {
        val last = line.lastOrNull() ?: return false
        return last in SENTENCE_END
    }

    private const val SENTENCE_END = "。！？…”.!?;:」』》】）)\"'"
}
