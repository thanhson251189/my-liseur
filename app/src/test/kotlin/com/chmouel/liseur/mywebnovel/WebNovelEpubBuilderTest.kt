package com.chmouel.liseur.mywebnovel

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebNovelEpubBuilderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `buildEpub produces valid stored mimetype and preserves hrefs across chapter updates`() {
        val output = File(tempFolder.root, "novel.epub")
        val bookKey = bookKeyOf("sudugu520", "/14/")
        val book = WebBookEntity(
            bookKey = bookKey,
            sourceId = "sudugu520",
            bookPath = "/14/",
            fileSlug = fileSlugOf(bookKey),
            title = "Test & <Novel>",
            author = "Author",
            description = "Desc",
            totalChapters = 2,
        )
        val initialChapters = listOf(
            WebChapterEntity(bookKey, 0, "/14/1.html", "Ch 1", "Line 1 & <tag>"),
            WebChapterEntity(bookKey, 1, "/14/2.html", "Ch 2", null),
        )
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)

        WebNovelEpubBuilder.buildEpub(
            outputFile = output,
            book = book,
            chapters = initialChapters,
            language = "zh-Hans",
            placeholderText = "Not downloaded yet",
            coverBytes = jpegBytes,
        )

        assertTrue(output.isFile)
        ZipFile(output).use { zip ->
            val entries = zip.entries().toList()
            assertEquals("mimetype", entries.first().name)
            assertEquals(ZipEntry.STORED, entries.first().method)

            assertNotNull(zip.getEntry("META-INF/container.xml"))
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).bufferedReader().readText()
            assertTrue(opf.contains("urn:mywebnovel:sudugu520:/14/"))
            assertTrue(opf.contains("ch_00001.xhtml"))
            assertTrue(opf.contains("ch_00002.xhtml"))
            assertTrue(opf.contains("cover.jpg"))

            val ch1 = zip.getInputStream(zip.getEntry("OEBPS/ch_00001.xhtml")).bufferedReader().readText()
            assertTrue(ch1.contains("Line 1 &amp; &lt;tag&gt;"))

            val ch2 = zip.getInputStream(zip.getEntry("OEBPS/ch_00002.xhtml")).bufferedReader().readText()
            assertTrue(ch2.contains("Not downloaded yet"))
        }

        // Update with chapter 3: identifier and previous chapter hrefs stay identical.
        val updatedChapters = initialChapters + WebChapterEntity(bookKey, 2, "/14/3.html", "Ch 3", "Line 3")
        WebNovelEpubBuilder.buildEpub(
            outputFile = output,
            book = book.copy(totalChapters = 3),
            chapters = updatedChapters,
            language = "zh-Hans",
            placeholderText = "Not downloaded yet",
        )
        ZipFile(output).use { zip ->
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).bufferedReader().readText()
            assertTrue(opf.contains("urn:mywebnovel:sudugu520:/14/"))
            assertNotNull(zip.getEntry("OEBPS/ch_00001.xhtml"))
            assertNotNull(zip.getEntry("OEBPS/ch_00002.xhtml"))
            assertNotNull(zip.getEntry("OEBPS/ch_00003.xhtml"))
        }

        val locator = WebNovelEpubBuilder.chapterLocatorJson(1, "Ch 2")
        assertTrue(locator.contains("OEBPS/ch_00002.xhtml"))
        assertEquals(1, WebNovelEpubBuilder.parseChapterIndex("OEBPS/ch_00002.xhtml"))
        assertEquals(1, WebNovelEpubBuilder.parseChapterIndex("/OEBPS/ch_00002.xhtml#sec"))
    }

    @Test
    fun `buildEpub detects PNG cover media type and skips invalid HTML cover bytes`() {
        val pngOutput = File(tempFolder.root, "png.epub")
        val bookKey = bookKeyOf("sudugu520", "/99/")
        val book = WebBookEntity(
            bookKey = bookKey,
            sourceId = "sudugu520",
            bookPath = "/99/",
            fileSlug = fileSlugOf(bookKey),
            title = "PNG Book",
            author = "Author",
            totalChapters = 1,
        )
        val chapters = listOf(WebChapterEntity(bookKey, 0, "/99/1.html", "Ch 1", "Body"))
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)

        WebNovelEpubBuilder.buildEpub(
            outputFile = pngOutput,
            book = book,
            chapters = chapters,
            language = "zh-Hans",
            placeholderText = "Placeholder",
            coverBytes = pngBytes,
        )
        ZipFile(pngOutput).use { zip ->
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).bufferedReader().readText()
            assertTrue(opf.contains("href=\"cover.png\" media-type=\"image/png\""))
            assertNotNull(zip.getEntry("OEBPS/cover.png"))
            assertNull(zip.getEntry("OEBPS/cover.jpg"))
        }

        val badCoverOutput = File(tempFolder.root, "bad.epub")
        WebNovelEpubBuilder.buildEpub(
            outputFile = badCoverOutput,
            book = book,
            chapters = chapters,
            language = "zh-Hans",
            placeholderText = "Placeholder",
            coverBytes = "<html>403 Forbidden</html>".toByteArray(),
        )
        ZipFile(badCoverOutput).use { zip ->
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).bufferedReader().readText()
            assertFalse(opf.contains("cover-image"))
            assertNull(zip.getEntry("OEBPS/cover.jpg"))
        }
    }
}
