package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Test

class MoxhiHtmlConversionTest {
    @Test
    fun `declared charset is kept when converting html bytes`() {
        val converter = MoxhiTextConverter(mapOf('們' to '们', '這' to '这', '裡' to '里'))
        val gbk = java.nio.charset.Charset.forName("GBK")
        val html = "<html><head><meta charset=\"gbk\"/></head><body><p>我們在這裡</p></body></html>"
        val bytes = html.toByteArray(gbk)
        val (decoded, charset) = decodeHtmlBytes(bytes)
        assertEquals(gbk, charset)
        assertEquals(html, decoded)
        val converted = converter.convertHtml(decoded).toByteArray(charset)
        assertEquals("<html><head><meta charset=\"gbk\"/></head><body><p>我们在这里</p></body></html>", String(converted, gbk))
    }

    @Test
    fun `converted text that no longer fits the declared charset is written as utf-8`() {
        val converter = MoxhiTextConverter(mapOf('們' to '们'))
        val big5 = java.nio.charset.Charset.forName("Big5")
        val html = "<html><head><meta charset=\"big5\"/></head><body><p>我們</p></body></html>"
        val (decoded, charset) = decodeHtmlBytes(html.toByteArray(big5))
        assertEquals(big5, charset)

        val converted = encodeHtmlBytes(converter.convertHtml(decoded), charset)

        assertEquals(
            "<html><head><meta charset=\"UTF-8\"/></head><body><p>我们</p></body></html>",
            String(converted, Charsets.UTF_8),
        )
    }

    @Test
    fun `xml declaration encoding is rewritten when the text moves to utf-8`() {
        val html = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><html><body>Má ơi</body></html>"

        val converted = encodeHtmlBytes(html, Charsets.ISO_8859_1)

        assertEquals(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><html><body>Má ơi</body></html>",
            String(converted, Charsets.UTF_8),
        )
    }
}
