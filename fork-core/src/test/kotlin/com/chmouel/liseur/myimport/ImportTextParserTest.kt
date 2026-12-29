package com.chmouel.liseur.myimport

import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportTextParserTest {

    private val gb18030 = Charset.forName("GB18030")

    @Test
    fun `utf-8 text decodes as utf-8`() {
        val text = "Chương một: trời đẹp."
        val decoded = ImportTextDecoder.decode(text.toByteArray(Charsets.UTF_8))
        assertEquals(text, decoded.text)
        assertEquals("UTF-8", decoded.charsetName)
    }

    @Test
    fun `gb18030 text falls back to gb18030`() {
        val text = "第一章 少年出山，天地变化。".repeat(20)
        val decoded = ImportTextDecoder.decode(text.toByteArray(gb18030))
        assertEquals(text, decoded.text)
        assertEquals("GB18030", decoded.charsetName)
    }

    @Test
    fun `big5 text is told apart from gb18030 by its common characters`() {
        val text = "這是一個問題，我們說他不知道這件事。".repeat(20)
        val big5 = Charset.forName("Big5")
        val decoded = ImportTextDecoder.decode(text.toByteArray(big5))
        assertEquals(text, decoded.text)
        assertEquals("Big5", decoded.charsetName)
    }

    @Test
    fun `utf-16le chinese without a bom is auto detected`() {
        val text = "第一章 少年出山，天地变化。".repeat(20)
        val decoded = ImportTextDecoder.decode(text.toByteArray(Charsets.UTF_16LE))
        assertEquals(text, decoded.text)
        assertEquals("UTF-16LE", decoded.charsetName)
    }

    @Test
    fun `utf-16be chinese without a bom is auto detected`() {
        val text = "第一章 少年出山，天地变化。".repeat(20)
        val decoded = ImportTextDecoder.decode(text.toByteArray(Charsets.UTF_16BE))
        assertEquals(text, decoded.text)
        assertEquals("UTF-16BE", decoded.charsetName)
    }

    @Test
    fun `a bom decides over detection`() {
        val text = "hello world"
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        val decoded = ImportTextDecoder.decode(bytes)
        assertEquals(text, decoded.text)
        assertEquals("UTF-16LE", decoded.charsetName)
    }

    @Test
    fun `a forced charset is honoured`() {
        val text = "強制編碼"
        val decoded = ImportTextDecoder.decode(text.toByteArray(gb18030), "GB18030")
        assertEquals(text, decoded.text)
    }

    @Test
    fun `forcing utf-16 without a bom keeps the first character`() {
        val text = "ab中文"
        val decoded = ImportTextDecoder.decode(text.toByteArray(Charsets.UTF_16LE), "UTF-16LE")
        assertEquals(text, decoded.text)
    }

    @Test
    fun `a file of empty headings is not a book`() {
        val error = org.junit.Assert.assertThrows(ImportException::class.java) {
            ImportChapterSplitter.split("第一章\n第二章\n第三章")
        }
        assertEquals(ImportError.NO_TEXT, error.error)
    }

    @Test
    fun `chinese chapter headings split the book`() {
        val text = """
            第一章 起步
            他走了出去。

            第二章 回頭
            他又走了回來。

            第三章 結束
            故事完了。
        """.trimIndent()
        val chapters = ImportChapterSplitter.split(text)
        assertEquals(3, chapters.size)
        assertEquals("第一章 起步", chapters[0].title)
        assertTrue(chapters[1].text.contains("他又走了回來"))
    }

    @Test
    fun `english chapter headings split the book`() {
        val text = """
            Chapter 1
            It began.
            Chapter 2 The end
            It ended.
        """.trimIndent()
        val chapters = ImportChapterSplitter.split(text)
        assertEquals(2, chapters.size)
        assertEquals("Chapter 2 The end", chapters[1].title)
    }

    @Test
    fun `markdown headings split the book`() {
        val text = """
            # One
            first
            ## Two
            second
            ### Three
            third
        """.trimIndent()
        val chapters = ImportChapterSplitter.split(text, markdown = true)
        assertEquals(3, chapters.size)
        assertEquals("Two", chapters[1].title)
    }

    @Test
    fun `a custom pattern overrides detection`() {
        val text = """
            【1】 start
            a
            【2】 next
            b
        """.trimIndent()
        val chapters = ImportChapterSplitter.split(text, custom = "^【\\d+】")
        assertEquals(2, chapters.size)
        assertEquals("【2】 next", chapters[1].title)
    }

    @Test
    fun `unsupported regex features are reported as a bad pattern`() {
        assertTrue(ImportChapterSplitter.chapterPatternError("(?=a)a") != null)
        assertTrue(ImportChapterSplitter.chapterPatternError("(a)\\1") != null)
        assertNull(ImportChapterSplitter.chapterPatternError("^【\\d+】"))
        assertNull(ImportChapterSplitter.chapterPatternError("(?i)^chapter \\d+"))
        val error = org.junit.Assert.assertThrows(ImportException::class.java) {
            ImportChapterSplitter.split("aaa\nbody", custom = "(?=a)a")
        }
        assertEquals(ImportError.BAD_PATTERN, error.error)
    }

    @Test
    fun `the linear engine finishes catastrophic-looking patterns immediately`() {
        val started = System.nanoTime()
        val first = runCatching {
            ImportChapterSplitter.split("a".repeat(28) + "!\nbody", custom = "(a+)+$")
        }
        val second = runCatching {
            ImportChapterSplitter.split("a".repeat(28) + "!\nbody", custom = "(a|aa)+$")
        }
        assertTrue(System.nanoTime() - started < 2_000_000_000L)
        // Either RE2 runs them linearly or refuses them outright; neither may hang.
        for (outcome in listOf(first, second)) {
            val failure = outcome.exceptionOrNull()
            assertTrue(failure == null || (failure is ImportException && failure.error == ImportError.BAD_PATTERN))
        }
    }

    @Test
    fun `a custom pattern matches only at the start of a heading`() {
        val text = """
            前言 第1章 起步
            a
            第12章 后续
            b
        """.trimIndent()
        val chapters = ImportChapterSplitter.split(text, custom = "^第\\d+章")
        assertEquals(2, chapters.size)
        assertEquals("第12章 后续", chapters[1].title)
    }

    @Test
    fun `split stops early when cancelled between lines`() {
        val text = (1..50).joinToString("\n") { "第一章 第${it}回\n正文 $it。" }
        var checks = 0
        org.junit.Assert.assertThrows(CancellationException::class.java) {
            ImportChapterSplitter.split(text, cancelled = { ++checks > 2 })
        }
    }

    @Test
    fun `a custom pattern overrides markdown headings too`() {
        val text = """
            # Hash heading
            body
            【1】 start
            a
        """.trimIndent()
        val chapters = ImportChapterSplitter.split(text, custom = "^【\\d+】", markdown = true)
        assertEquals(2, chapters.size)
        assertEquals("【1】 start", chapters[1].title)
        assertTrue(chapters[0].text.contains("# Hash heading"))
    }

    @Test
    fun `metadata lines are read and removed`() {
        val text = "书名：长夜行\n作者：某人\n第一章 开始\n正文"
        val metadata = ImportChapterSplitter.detectMetadata(text)
        assertEquals("长夜行", metadata.title)
        assertEquals("某人", metadata.author)
        val stripped = ImportChapterSplitter.stripMetadata(text)
        assertTrue(!stripped.contains("书名"))
        assertTrue(stripped.contains("第一章 开始"))
    }

    @Test
    fun `a heading-less dump is cut into bounded parts`() {
        val paragraph = "这是一个很长的段落，没有章节标题。".repeat(40) + "\n\n"
        val text = paragraph.repeat(60)
        val chapters = ImportChapterSplitter.split(text, maxPartChars = 20_000)
        assertTrue(chapters.size > 1)
        assertTrue(chapters.all { it.text.length <= 20_000 })
        assertTrue(chapters.all { it.title.isNotBlank() })
    }

    @Test
    fun `chinese lines stay separate paragraphs and hard-wrapped english joins`() {
        val chinese = ImportChapterSplitter.paragraphsOf("第一段。\n第二段。")
        assertEquals(listOf("第一段。", "第二段。"), chinese)
        val english = ImportChapterSplitter.paragraphsOf("a sentence that was\nhard wrapped here.\nNext one.")
        assertEquals(listOf("a sentence that was hard wrapped here.", "Next one."), english)
    }

    @Test
    fun `language detection`() {
        assertEquals("zh", ImportDocumentParser.detectLanguage("这是一个中文句子，很长很长。"))
        assertEquals("vi", ImportDocumentParser.detectLanguage("Đây là một câu tiếng Việt có dấu."))
        assertEquals("vi", ImportDocumentParser.detectLanguage("Còn không?"))
        assertEquals("vi", ImportDocumentParser.detectLanguage("Có ba con mèo trên bàn."))
        assertEquals("en", ImportDocumentParser.detectLanguage("This is an English sentence."))
        assertNotEquals("vi", ImportDocumentParser.detectLanguage("Chapitre 1 : Début"))
        assertNotEquals("vi", ImportDocumentParser.detectLanguage("Café"))
        assertEquals("ru", ImportDocumentParser.detectLanguage("Глава 1. Начало пути."))
        assertEquals("ja", ImportDocumentParser.detectLanguage("これは日本語の文章です。"))
    }

    @Test
    fun `a lone prolonged sound mark or kana inside chinese stays chinese`() {
        assertEquals("zh", ImportDocumentParser.detectLanguage("这是一个中文句子，很长很长。\n他说：超级ー厉害。"))
        assertEquals("zh", ImportDocumentParser.detectLanguage("这是一本中文小说。\n她哼着「の」的小调。\n他继续往前走去。"))
        assertEquals("zh", ImportDocumentParser.detectLanguage("中文正文很多很多很多。\n한"))
    }

    @Test
    fun `japanese kana mixed with kanji is still japanese`() {
        assertEquals("ja", ImportDocumentParser.detectLanguage("第1章 彼女は静かに微笑んだ。そして、窓の外を見た。"))
        assertEquals("ko", ImportDocumentParser.detectLanguage("그는 조용히 웃으며 창밖을 바라보았다."))
    }

    @Test
    fun `html headings become chapter markers`() {
        val html = "<html><head><title>My Book</title></head><body>" +
            "<h1>First</h1><p>one</p><h1>Second</h1><p>two</p></body></html>"
        val parsed = ImportDocumentParser.parse(html.toByteArray(), "book.html", "text/html", null)
        assertEquals("My Book", parsed.titleFromContent)
        val chapters = ImportChapterSplitter.split(parsed.text, markdown = true)
        assertEquals(2, chapters.size)
        assertEquals("Second", chapters[1].title)
    }

    @Test
    fun `epub builder writes a valid archive with escaped text`() {
        val file = kotlin.io.path.createTempFile("import", ".epub").toFile()
        try {
            val chapters = listOf(
                SplitChapter("One", "Tom & Jerry <script>alert(1)</script>"),
                SplitChapter("Two", "đoạn hai"),
            )
            ImportEpubBuilder.build(file, "urn:myimport:abc", "Title & More", "Author", "vi", chapters)
            ZipFile(file).use { zip ->
                val entries = zip.entries().toList()
                assertEquals("mimetype", entries.first().name)
                assertEquals(ZipEntry.STORED, entries.first().method)
                val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).readBytes().toString(Charsets.UTF_8)
                assertTrue(opf.contains("Title &amp; More"))
                assertTrue(opf.contains("urn:myimport:abc"))
                assertEquals(2, Regex("<itemref ").findAll(opf).count())
                val chapter = zip.getInputStream(zip.getEntry("OEBPS/ch_00001.xhtml")).readBytes().toString(Charsets.UTF_8)
                assertTrue(chapter.contains("Tom &amp; Jerry &lt;script&gt;"))
                assertTrue(!chapter.contains("<script>alert"))
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `escapeXml keeps astral characters and drops invalid ones`() {
        val text = "a\u0000b\uD842\uDFB7😀"
        val escaped = escapeXml(text)
        assertTrue(escaped.contains("\uD842\uDFB7"))
        assertTrue(escaped.contains("😀"))
        assertTrue(!escaped.contains("\u0000"))
    }

    @Test
    fun `the digest is stable for the same content`() {
        val one = ImportEpubBuilder.chapterHref(0)
        val two = ImportEpubBuilder.chapterHref(1)
        assertEquals("ch_00001.xhtml", one)
        assertEquals("ch_00002.xhtml", two)
        assertNotEquals(one, two)
    }

    @Test
    fun `epub builder aborts cleanly when cancelled`() {
        val dir = kotlin.io.path.createTempDirectory("import-cancel").toFile()
        val file = java.io.File(dir, "book.epub")
        try {
            val chapters = listOf(
                SplitChapter("One", "First chapter body."),
                SplitChapter("Two", "Second chapter body."),
            )
            org.junit.Assert.assertThrows(CancellationException::class.java) {
                ImportEpubBuilder.build(
                    outputFile = file,
                    identifier = "urn:myimport:cancel",
                    title = "Cancelled",
                    author = "Author",
                    language = "en",
                    chapters = chapters,
                    cancelled = { true },
                )
            }
            assertTrue(!file.exists())
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
