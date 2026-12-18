package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoxhiTextConverterTest {

    private val converter = MoxhiTextConverter(
        mapOf(
            '們' to '们',
            '這' to '这',
            '裡' to '里',
            '個' to '个',
            '時' to '时',
            '麼' to '么',
            '鐘' to '钟',
            '註' to '注',
            '解' to '解',
        ),
    )

    @Test
    fun `only text nodes convert, the page itself is untouched`() {
        val html = "<p title=\"我們\">我們在<a href=\"x時\">這裡</a>，<script>var 們=\"時\";</script><!-- 註解時 -->時鐘</p>"
        val expected = "<p title=\"我們\">我们在<a href=\"x時\">这里</a>，<script>var 們=\"時\";</script><!-- 註解時 -->时钟</p>"
        val converted = converter.convertHtml(html)
        assertEquals(expected, converted)
        // One character for one character: positions in the page still line up.
        assertEquals(html.length, converted.length)
    }

    @Test
    fun `style bodies are not converted`() {
        val html = "<style>.a{content:\"麼\"}</style>麼"
        assertEquals("<style>.a{content:\"麼\"}</style>么", converter.convertHtml(html))
    }

    @Test
    fun `a gt inside an attribute does not end the tag`() {
        val html = "<p data-x=\"a>b時\">時</p>"
        assertEquals("<p data-x=\"a>b時\">时</p>", converter.convertHtml(html))
    }

    @Test
    fun `plain text converts and counts`() {
        assertEquals("我们这里去", converter.convertText("我們這裡去"))
        assertEquals(3, converter.tradCharCount("我們這裡"))
        assertEquals(0, converter.tradCharCount("我们这里"))
    }

    @Test
    fun `map parsing skips comments and short lines`() {
        val parsed = MoxhiTextConverter.parseMap("# header\n們 们\n\n壞\n這 这 多 多\n讀 读\n")
        assertEquals(mapOf('們' to '们', '這' to '这', '讀' to '读'), parsed)
    }

    @Test
    fun `declared charset is kept when converting html bytes`() {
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
    fun `declared traditional converts without a sample`() {
        assertTrue(MoxhiScriptDetect.shouldConvert(listOf("zh-Hant"), 0))
        assertTrue(MoxhiScriptDetect.shouldConvert(listOf("zh-TW"), 0))
        assertTrue(MoxhiScriptDetect.shouldConvert(listOf("zh-HK"), 0))
        assertTrue(MoxhiScriptDetect.shouldConvert(listOf("en", "zh-MO"), 0))
    }

    @Test
    fun `the sample decides for declared simplified books too`() {
        // A truly simplified sample holds almost no traditional-only
        // characters; a traditional text mislabeled simplified holds many.
        assertFalse(MoxhiScriptDetect.shouldConvert(listOf("zh-Hans"), 0))
        assertFalse(MoxhiScriptDetect.shouldConvert(listOf("zh-CN"), 3))
        assertTrue(MoxhiScriptDetect.shouldConvert(listOf("zh-CN"), 500))
    }

    @Test
    fun `bare zh needs traditional text in the sample`() {
        assertFalse(MoxhiScriptDetect.shouldConvert(listOf("zh"), 0))
        assertFalse(MoxhiScriptDetect.shouldConvert(listOf("zh"), 3))
        assertTrue(MoxhiScriptDetect.shouldConvert(listOf("zh"), 4))
    }

    @Test
    fun `non Chinese books never convert`() {
        assertFalse(MoxhiScriptDetect.shouldConvert(listOf("ja"), 500))
        assertFalse(MoxhiScriptDetect.shouldConvert(listOf("en"), 500))
        assertFalse(MoxhiScriptDetect.shouldConvert(emptyList(), 500))
    }
}
