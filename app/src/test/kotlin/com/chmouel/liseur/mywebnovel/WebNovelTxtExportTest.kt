package com.chmouel.liseur.mywebnovel

import com.chmouel.liseur.myimport.ImportChapterSplitter
import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebNovelTxtExportTest {
    @Test
    fun `sudu gu parts lose their repeated site header and merge in order`() {
        val part1 = """
            《太尊！》
            作者：莫默
            来源：速读谷
            网址：http://www.sudugu520.com

            1.狐妖月见
            　　第一段。
        """.trimIndent()
        val part2 = """
            《太尊！》
            作者：莫默
            来源：速读谷
            网址：http://www.sudugu520.com

            500.人型凶兵
            　　第二段。
        """.trimIndent()
        val merged = WebNovelTxtExporter.mergeTxtParts(Sudugu520Source.id, listOf(part1, part2))
        assertTrue(merged.startsWith("1.狐妖月见"))
        assertTrue(merged.contains("500.人型凶兵"))
        assertFalse(merged.contains("速读谷"))
        assertFalse(merged.contains("作者："))
    }

    @Test
    fun `sudu gu numbered headings split into chapters`() {
        val merged = WebNovelTxtExporter.mergeTxtParts(
            Sudugu520Source.id,
            listOf(
                """
                《太尊！》
                作者：莫默
                来源：速读谷
                网址：http://www.sudugu520.com

                1.狐妖月见
                　　第一段。
                2.第二集
                　　第二段。
                """.trimIndent(),
            ),
        )
        val chapters = ImportChapterSplitter.splitLines(
            lines = merged.split('\n'),
            custom = WebNovelTxtExporter.SUDUGU_CHAPTER_PATTERN,
        )
        assertEquals(listOf("1.狐妖月见", "2.第二集"), chapters.map { it.title })
        assertEquals("第一段。", chapters[0].text)
    }

    @Test
    fun `txt file names stay readable and safe`() {
        assertEquals("太尊！.txt", WebNovelTxtExporter.txtFileName("太尊！"))
        assertEquals("A B C.txt", WebNovelTxtExporter.txtFileName("A/B:C? "))
        assertEquals("book.txt", WebNovelTxtExporter.txtFileName("  .  "))
        assertEquals(84, WebNovelTxtExporter.txtFileName("x".repeat(200)).length)
    }

    @Test
    fun `html error pages and archives are rejected while plain text passes`() {
        assertFalse(WebNovelTxtExporter.isTxtPayload("<!DOCTYPE html><html><body>blocked</body></html>".toByteArray()))
        assertFalse(WebNovelTxtExporter.isTxtPayload("  \n<HTML><script>alert(1)</script>".toByteArray()))
        assertFalse(WebNovelTxtExporter.isTxtPayload("<?xml version=\"1.0\"?><error/>".toByteArray()))
        assertFalse(WebNovelTxtExporter.isTxtPayload(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)))
        assertFalse(WebNovelTxtExporter.isTxtPayload("Rar!\u0000".toByteArray(Charsets.ISO_8859_1)))
        assertFalse(WebNovelTxtExporter.isTxtPayload(byteArrayOf(0x1F, 0x8B.toByte(), 0x08)))
        assertFalse(WebNovelTxtExporter.isTxtPayload(ByteArray(0)))
        assertTrue(WebNovelTxtExporter.isTxtPayload("第一段正文。".toByteArray(Charsets.UTF_8)))
        assertTrue(WebNovelTxtExporter.isTxtPayload("第一段正文。".toByteArray(Charset.forName("GB18030"))))
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "正文".toByteArray(Charsets.UTF_8)
        assertTrue(WebNovelTxtExporter.isTxtPayload(bom))
    }
}
