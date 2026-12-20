package com.chmouel.liseur.mytextfix

import org.junit.Assert.assertEquals
import org.junit.Test

class TextFixHtmlTest {

    private val engine = TextFixEngine.of(
        listOf(TextFixRule(find = "hắn", replace = "yêu tinh", enabled = true, updatedAt = 0)),
        null,
    )

    @Test
    fun `tags and attributes are copied while text nodes get their rules`() {
        val html = "<p title=\"hắn\">hắn nói<span> về hắn</span></p>"
        val fixed = fixHtml(html, engine, emptySet(), false)
        assertEquals("<p title=\"hắn\">yêu tinh nói<span> về yêu tinh</span></p>", fixed)
    }

    @Test
    fun `script and style bodies hold their bytes whatever they say`() {
        val html = "<style>p::after{content:\"hắn\"}</style><p>hắn</p><!-- hắn --><script>var x=\"hắn\";</script>"
        val fixed = fixHtml(html, engine, emptySet(), false)
        assertEquals("<style>p::after{content:\"hắn\"}</style><p>yêu tinh</p><!-- hắn --><script>var x=\"hắn\";</script>", fixed)
    }

    @Test
    fun `a repeated advertisement paragraph leaves with its tags`() {
        val junk = setOf("Đọc truyện tại TruyenFull nhanh nhất")
        val html = "<p>Đọc truyện tại <b>TruyenFull</b> nhanh nhất</p><p>Chuyện thật.</p>"
        val fixed = fixHtml(html, TextFixEngine.EMPTY, junk, false)
        assertEquals("<p>Chuyện thật.</p>", fixed)
    }

    @Test
    fun `a junk text node outside a paragraph loses its words`() {
        val junk = setOf("Q&A với tác giả")
        val html = "<div>Q&amp;A với tác giả</div><div>Đoạn văn.</div>"
        val fixed = fixHtml(html, TextFixEngine.EMPTY, junk, false)
        assertEquals("<div></div><div>Đoạn văn.</div>", fixed)
    }

    @Test
    fun `nothing to apply hands the page back as it was`() {
        val html = "<p>Giữ nguyên.</p>"
        assertEquals(html, fixHtml(html, TextFixEngine.EMPTY, emptySet(), false))
    }

    @Test
    fun `junk is stripped before word rules so rules cannot hide ads from junk detection`() {
        val rules = TextFixEngine.of(
            listOf(TextFixRule(find = "TruyenFull", replace = "Truyen Full", enabled = true, updatedAt = 0)),
            null,
        )
        val junk = setOf("Đọc tại TruyenFull")
        val html = "<p>Đọc tại TruyenFull</p><p>TruyenFull hay.</p>"
        assertEquals("<p>Truyen Full hay.</p>", fixHtml(html, rules, junk, false))
    }

    @Test
    fun `xml special characters in replacement are escaped without touching existing entities`() {
        val rules = TextFixEngine.of(
            listOf(TextFixRule(find = "AB", replace = "A & B <C>", enabled = true, updatedAt = 0)),
            null,
        )
        val html = "<p>AB &nbsp; nguyên</p>"
        assertEquals("<p>A &amp; B &lt;C&gt; &nbsp; nguyên</p>", fixHtml(html, rules, emptySet(), false))
    }

    @Test
    fun `rules do not corrupt xml entities and match decoded entities`() {
        val rules = TextFixEngine.of(
            listOf(
                TextFixRule(find = "amp", replace = "AMP", enabled = true, updatedAt = 0),
                TextFixRule(find = "Tom & Jerry", replace = "T & J", enabled = true, updatedAt = 0),
            ),
            null,
        )
        val html = "<p>Tom &amp; Jerry &amp; Bob &nbsp; end</p>"
        assertEquals("<p>T &amp; J &amp; Bob &nbsp; end</p>", fixHtml(html, rules, emptySet(), false))
    }

    @Test
    fun `nested junk paragraphs flatten cleanly before stripping`() {
        val junk = setOf("Đọc truyện tại TruyenFull mỗi ngày")
        val html = "<body><p><p>Đọc truyện tại TruyenFull mỗi ngày</p></p><p>Nội dung.</p></body>"
        assertEquals("<body><p>Nội dung.</p></body>", fixHtml(html, TextFixEngine.EMPTY, junk, stripRepeats = true))
    }
}
