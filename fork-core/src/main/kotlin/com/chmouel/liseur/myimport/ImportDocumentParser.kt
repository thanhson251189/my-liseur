package com.chmouel.liseur.myimport

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Reads a picked TXT, Markdown, HTML or XHTML file as one plain text, with
 * headings kept as `# …` lines so the chapter splitter can find them.
 */
object ImportDocumentParser {

    fun parse(bytes: ByteArray, fileName: String, mime: String?, forcedCharset: String?): ParsedDocument {
        if (bytes.isEmpty()) throw ImportException(ImportError.EMPTY)
        val format = formatOf(fileName, mime)
        val decoded = ImportTextDecoder.decode(bytes, forcedCharset)
        val fileTitle = titleFromFileName(fileName)
        return when (format) {
            ImportFormat.HTML -> {
                val document = Jsoup.parse(decoded.text)
                val contentTitle = document.title().trim().takeIf { it.isNotEmpty() }
                ParsedDocument(
                    text = htmlToText(document.body()),
                    charsetName = decoded.charsetName,
                    format = format,
                    titleFromFile = fileTitle,
                    titleFromContent = contentTitle,
                )
            }
            ImportFormat.MARKDOWN -> ParsedDocument(
                text = markdownToText(decoded.text),
                charsetName = decoded.charsetName,
                format = format,
                titleFromFile = fileTitle,
                titleFromContent = firstMarkdownHeading(decoded.text),
            )
            ImportFormat.TXT -> ParsedDocument(
                text = decoded.text,
                charsetName = decoded.charsetName,
                format = format,
                titleFromFile = fileTitle,
                titleFromContent = null,
            )
        }
    }

    fun formatOf(fileName: String, mime: String?): ImportFormat {
        val name = fileName.lowercase()
        val extension = name.substringAfterLast('.', "")
        when (extension) {
            "txt", "text" -> return ImportFormat.TXT
            "md", "markdown", "mdown" -> return ImportFormat.MARKDOWN
            "html", "htm", "xhtml" -> return ImportFormat.HTML
        }
        val type = mime.orEmpty().lowercase()
        return when {
            type.contains("markdown") -> ImportFormat.MARKDOWN
            type.contains("html") -> ImportFormat.HTML
            type.startsWith("text/") -> ImportFormat.TXT
            else -> throw ImportException(ImportError.UNSUPPORTED, fileName)
        }
    }

    fun titleFromFileName(fileName: String): String {
        val base = fileName.substringBeforeLast('.', fileName)
        return base.replace('_', ' ').replace('-', ' ').trim().ifEmpty { fileName }
    }

    /** True when [text] carries letters or combining marks unique to Vietnamese orthography. */
    fun hasVietnameseSpecificChars(text: String): Boolean {
        for (c in text) {
            if (c in VIETNAMESE_SPECIFIC || c in VIETNAMESE_SPECIFIC_COMBINING) return true
        }
        return false
    }

    fun detectLanguage(text: String): String {
        val sample = text.take(200_000)
        var cjk = 0
        var kana = 0
        var hangul = 0
        var cyrillic = 0
        var latin = 0
        var vietnameseSpecific = 0
        var latinWords = 0
        var latin1DiacriticWords = 0
        var inLatinWord = false
        var wordHasLatin1Diacritic = false
        for (c in sample) {
            val type = Character.getType(c)
            when {
                c in HANGUL -> {
                    if (inLatinWord && wordHasLatin1Diacritic) latin1DiacriticWords++
                    inLatinWord = false
                    wordHasLatin1Diacritic = false
                    hangul++
                }
                c in KANA -> {
                    if (inLatinWord && wordHasLatin1Diacritic) latin1DiacriticWords++
                    inLatinWord = false
                    wordHasLatin1Diacritic = false
                    kana++
                }
                c in CJK -> {
                    if (inLatinWord && wordHasLatin1Diacritic) latin1DiacriticWords++
                    inLatinWord = false
                    wordHasLatin1Diacritic = false
                    cjk++
                }
                c in CYRILLIC -> {
                    if (inLatinWord && wordHasLatin1Diacritic) latin1DiacriticWords++
                    inLatinWord = false
                    wordHasLatin1Diacritic = false
                    cyrillic++
                }
                c.isLetter() -> {
                    latin++
                    if (!inLatinWord) {
                        latinWords++
                        inLatinWord = true
                        wordHasLatin1Diacritic = false
                    }
                    when {
                        c in VIETNAMESE_SPECIFIC -> vietnameseSpecific++
                        c in LATIN1_VIETNAMESE_VOWELS -> wordHasLatin1Diacritic = true
                    }
                }
                inLatinWord && type == Character.NON_SPACING_MARK.toInt() -> {
                    when {
                        c in VIETNAMESE_SPECIFIC_COMBINING -> vietnameseSpecific++
                        c in LATIN1_DIACRITIC_COMBINING -> wordHasLatin1Diacritic = true
                    }
                }
                else -> {
                    if (inLatinWord && wordHasLatin1Diacritic) latin1DiacriticWords++
                    inLatinWord = false
                    wordHasLatin1Diacritic = false
                }
            }
        }
        if (inLatinWord && wordHasLatin1Diacritic) latin1DiacriticWords++
        val letters = cjk + kana + hangul + cyrillic + latin
        if (letters == 0) return "und"
        // A handful of kana or hangul letters inside a Chinese book does
        // not make it Japanese or Korean; those need a real share of the text.
        val japanese = kana > 0 && (cjk == 0 || kana * 10 >= cjk)
        val korean = hangul > 0 && (cjk + kana == 0 || hangul * 4 >= cjk + kana)
        val looksVietnamese = vietnameseSpecific > 0 ||
            (latin1DiacriticWords >= 2 && latin1DiacriticWords * 3 >= latinWords)
        return when {
            japanese -> "ja"
            korean -> "ko"
            cjk * 2 > letters -> "zh"
            cyrillic * 2 > letters -> "ru"
            looksVietnamese -> "vi"
            else -> "en"
        }
    }

    private fun firstMarkdownHeading(text: String): String? = text.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("# ") }
        ?.removePrefix("# ")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    /** Markdown markers are dropped for the reader; heading lines stay for the splitter. */
    private fun markdownToText(text: String): String = text.lineSequence().joinToString("\n") { line ->
        val trimmed = line.trimStart()
        if (trimmed.startsWith("#")) return@joinToString line
        stripInlineMarkdown(line)
    }

    private fun stripInlineMarkdown(line: String): String {
        var out = line
        out = IMAGE.replace(out, "$1")
        out = LINK.replace(out, "$1")
        out = CODE_SPAN.replace(out, "$1")
        out = BOLD_STARS.replace(out, "$1")
        out = BOLD_UNDERSCORES.replace(out, "$1")
        out = EM_STARS.replace(out, "$1")
        out = EM_UNDERSCORES.replace(out, "$1")
        out = STRIKE.replace(out, "$1")
        if (out.startsWith(">")) out = out.trimStart('>', ' ')
        if (out.startsWith("- ") || out.startsWith("* ")) out = "• " + out.substring(2)
        return out
    }

    private fun htmlToText(body: Element): String {
        val out = StringBuilder()
        fun walk(node: Node) {
            when (node) {
                is TextNode -> out.append(node.wholeText)
                is Element -> {
                    val tag = node.tagName().lowercase()
                    if (tag in SKIPPED_TAGS) return
                    if (tag in HEADING_TAGS) {
                        out.append("\n\n# ").append(node.text().trim()).append("\n\n")
                        return
                    }
                    if (tag == "br") {
                        out.append('\n')
                        return
                    }
                    if (tag in BLOCK_TAGS) out.append("\n\n")
                    for (child in node.childNodes()) walk(child)
                    if (tag in BLOCK_TAGS) out.append("\n\n")
                }
                else -> for (child in node.childNodes()) walk(child)
            }
        }
        walk(body)
        return out.toString()
            .replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }

    private val IMAGE = Regex("""!\[([^]]*)]\([^)]*\)""")
    private val LINK = Regex("""\[([^]]*)]\([^)]*\)""")
    private val CODE_SPAN = Regex("""`([^`]*)`""")
    private val BOLD_STARS = Regex("""\*\*([^*]+)\*\*""")
    private val BOLD_UNDERSCORES = Regex("""__([^_]+)__""")
    private val EM_STARS = Regex("""(?<!\w)\*([^*\n]+)\*(?!\w)""")
    private val EM_UNDERSCORES = Regex("""(?<!\w)_([^_\n]+)_(?!\w)""")
    private val STRIKE = Regex("""~~([^~]+)~~""")
    private val SKIPPED_TAGS = setOf("script", "style", "head", "noscript", "template")
    private val HEADING_TAGS = setOf("h1", "h2", "h3")
    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "li", "ul", "ol", "blockquote",
        "pre", "table", "tr", "h4", "h5", "h6", "figure", "figcaption",
    )

    private val CJK: Set<Char> = buildSet {
        addAll('\u4E00'..'\u9FFF')
        addAll('\u3400'..'\u4DBF')
    }
    private val KANA: Set<Char> = buildSet {
        // Letters only: the middle dot (・) and prolonged sound mark (ー)
        // appear in Chinese conversions too and must not vote for Japanese.
        addAll('\u3041'..'\u3096')
        addAll('\u30A1'..'\u30FA')
    }
    private val HANGUL: Set<Char> = buildSet {
        addAll('\uAC00'..'\uD7AF')
        addAll('\u1100'..'\u11FF')
    }
    private val CYRILLIC: Set<Char> = ('\u0400'..'\u04FF').toSet()
    // Letters/diacritics unique to Vietnamese, separate from Latin-1 vowels shared with French/Spanish/Italian.
    private val VIETNAMESE_SPECIFIC: Set<Char> = buildSet {
        addAll("ăâđêôơưĂÂĐÊÔƠƯ".toList())
        addAll('\u1EA0'..'\u1EF9')
    }
    private val LATIN1_VIETNAMESE_VOWELS: Set<Char> =
        "ÀÁÂÃÈÉÊÌÍÒÓÔÕÙÚÝàáâãèéêìíòóôõùúý".toSet()
    private val VIETNAMESE_SPECIFIC_COMBINING: Set<Char> =
        setOf('\u0306', '\u0309', '\u031B', '\u0323')
    private val LATIN1_DIACRITIC_COMBINING: Set<Char> =
        setOf('\u0300', '\u0301', '\u0302', '\u0303')
}
