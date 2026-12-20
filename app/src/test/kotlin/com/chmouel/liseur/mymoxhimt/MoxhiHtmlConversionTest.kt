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
}
