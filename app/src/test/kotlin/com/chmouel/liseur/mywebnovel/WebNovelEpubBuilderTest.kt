package com.chmouel.liseur.mywebnovel

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

        WebNovelEpubBuilder.buildEpub(
            outputFile = output,
            book = book,
            chapters = initialChapters,
            language = "zh-Hans",
            placeholderText = "Not downloaded yet",
            coverBytes = byteArrayOf(1, 2, 3),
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
}
