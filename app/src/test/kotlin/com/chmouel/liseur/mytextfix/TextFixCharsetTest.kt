package com.chmouel.liseur.mytextfix

import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Test

class TextFixCharsetTest {
    @Test
    fun `fixed text that still fits the page charset keeps it`() {
        val gbk = Charset.forName("GBK")
        val html = "<html><head><meta charset=\"gbk\"/></head><body><p>你好</p></body></html>"

        assertEquals(html, String(encodeHtmlBytes(html, gbk), gbk))
    }

    @Test
    fun `fixed text that no longer fits the page charset is written as utf-8`() {
        val gbk = Charset.forName("GBK")
        val html = "<html><head><meta charset=\"gbk\"/></head><body><p>你好 bạn hiền</p></body></html>"

        val out = encodeHtmlBytes(html, gbk)

        assertEquals(
            "<html><head><meta charset=\"UTF-8\"/></head><body><p>你好 bạn hiền</p></body></html>",
            String(out, Charsets.UTF_8),
        )
    }
}
