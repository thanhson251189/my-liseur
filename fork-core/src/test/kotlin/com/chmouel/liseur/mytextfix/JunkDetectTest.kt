package com.chmouel.liseur.mytextfix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JunkDetectTest {

    @Test
    fun `the same ad written with any padding is one signature`() {
        val a = JunkDetect.normalize("  Đọc   tại\n\tTruyenFull  ")
        val b = JunkDetect.normalize("Đọc tại TruyenFull")
        assertEquals("Đọc tại TruyenFull", a)
        assertEquals(a, b)
    }

    @Test
    fun `short lines are never signatures`() {
        val chapter = "<p>Chương 5</p><p>" + "Dòng quảng cáo dài quá ngưỡng tối thiểu." + "</p>"
        val texts = JunkDetect.paragraphTexts(chapter)
        assertFalse(texts.any { it.startsWith("Chương") })
        assertTrue(texts.any { it.startsWith("Dòng quảng") })
    }

    @Test
    fun `a paragraph is junk once it repeats across chapters`() {
        val ad = "Dòng quảng cáo dài quá ngưỡng tối thiểu."
        val closing = "Anh mỉm cười rồi bước đi thật xa."
        val chapters = listOf(
            listOf("Nội dung riêng chương 1 kể một câu chuyện dài.", ad, closing),
            listOf("Nội dung riêng chương 2 kể một câu chuyện dài.", ad, closing),
            listOf("Nội dung riêng chương 3 kể một câu chuyện dài.", ad),
            listOf("Nội dung riêng chương 4 kể một câu chuyện dài.", ad),
        )
        // The line two of four chapters end with is prose; the ad every chapter carries is not.
        assertEquals(setOf(ad), JunkDetect.signatures(chapters))
    }

    @Test
    fun `entities decode before matching`() {
        val html = "<p>M&amp;M &nbsp;quán &#8212; luôn luôn.</p>"
        val texts = JunkDetect.paragraphTexts(html)
        assertEquals(listOf("M&M quán — luôn luôn."), texts)
    }

    @Test
    fun `stripping drops whole matching paragraphs only`() {
        val junk = setOf("Bấm vào đây để xem tiếp")
        val html = "<div><p>Bấm vào đây để xem tiếp</p><p>Đừng xóa đoạn này</p></div>"
        assertEquals("<div><p>Đừng xóa đoạn này</p></div>", JunkDetect.stripBlocks(html, junk))
    }

    @Test
    fun `title echoes under the heading leave, prose stays`() {
        val html = "<h1>Chương 115: Cánh Buồm Đen (18)</h1>" +
            "<p>CHƯƠNG 115: CÁNH BUỒM ĐEN (18)</p>" +
            "<p><strong>Chương 115: Cánh Buồm Đen (18)</strong></p>" +
            "<p>Hắn chưa nói hết thì thiếu nữ tóc đỏ đã xông vào bếp.</p>"
        val stripped = JunkDetect.stripRepeats(html)
        assertEquals(
            "<h1>Chương 115: Cánh Buồm Đen (18)</h1>" +
                "<p>Hắn chưa nói hết thì thiếu nữ tóc đỏ đã xông vào bếp.</p>",
            stripped,
        )
    }

    @Test
    fun `a line said twice in a row is kept once`() {
        val html = "<p>Mở đầu.</p><p>Đoạn giữa.</p><p>Đoạn giữa.</p><p>Đoạn sau.</p>"
        assertEquals("<p>Mở đầu.</p><p>Đoạn giữa.</p><p>Đoạn sau.</p>", JunkDetect.stripRepeats(html))
    }

    @Test
    fun `prose far apart from the title and from itself is never touched`() {
        val html = "<p>One.</p><p>Two.</p><p>Three.</p>"
        assertEquals(html, JunkDetect.stripRepeats(html))
    }

    @Test
    fun `nested converter paragraphs are flattened for the parser`() {
        val html = "<body><p><p style=\"text-align:justify\">Đoạn một.</p></p>" +
            "<p><p><strong>Đoạn hai</strong></p></p><p>Đoạn ba.</p></body>"
        val repaired = JunkDetect.repairParagraphs(html)
        assertEquals(
            "<body><p style=\"text-align:justify\">Đoạn một.</p>" +
                "<p><strong>Đoạn hai</strong></p><p>Đoạn ba.</p></body>",
            repaired,
        )
    }

    @Test
    fun `same names settle into copies and continuations`() {
        val chapters = listOf(
            "Chương 1" to "a",
            "Chương 1" to "b", // copy of a
            "Chương 1" to "c", // its own words
            "Chương 1" to "d", // copy of a again
            "Chương 2" to "e",
        )
        val digests = mapOf("a" to "chung", "b" to "chung", "c" to "khác", "d" to "chung", "e" to "khác")
        val duplicates = duplicateChapters(chapters) { digests[it] }
        assertEquals(setOf("b", "d"), duplicates.copies)
        assertEquals(setOf("c"), duplicates.continuations)
        assertEquals(setOf("b", "c", "d"), duplicates.hiddenFromContents)
    }

    @Test
    fun `a chapter that cannot be read never marks another as its copy`() {
        val chapters = listOf("Chương 1" to "a", "Chương 1" to "b")
        val duplicates = duplicateChapters(chapters) { key -> if (key == "a") null else "chung" }
        assertTrue(duplicates.copies.isEmpty())
        assertEquals(setOf("b"), duplicates.continuations)
    }

    @Test
    fun `deeply nested converter paragraphs flatten all layers`() {
        val html = "<body><p><p><p>Đoạn một.</p></p></p></body>"
        assertEquals("<body><p>Đoạn một.</p></body>", JunkDetect.repairParagraphs(html))
        val deep = "<body>" + "<p>".repeat(20) + "X" + "</p>".repeat(20) + "</body>"
        assertEquals("<body><p>X</p></body>", JunkDetect.repairParagraphs(deep))
    }

    @Test
    fun `short repeated dialogue, scene breaks and mid-chapter echoes stay`() {
        val html = "<h1>Chương 1</h1>" +
            "<p>* * *</p>" +
            "<p>Không.</p>" +
            "<p>Không.</p>" +
            "<p>Đoạn một đủ dài để đọc.</p>" +
            "<p>Đoạn hai đủ dài để đọc.</p>" +
            "<p>Chương 1</p>"
        assertEquals(html, JunkDetect.stripRepeats(html))
    }

    @Test
    fun `self-closing p tags never swallow following real content`() {
        val junk = setOf("Quảng cáo lặp lại dài hơn 12 ký tự")
        val html = "<p/><div>Nội dung thật cần giữ.</div><p>Quảng cáo lặp lại dài hơn 12 ký tự</p>"
        assertEquals("<p/><div>Nội dung thật cần giữ.</div>", JunkDetect.stripBlocks(html, junk))
        assertEquals(html, JunkDetect.stripRepeats(html))
    }

    @Test
    fun `repairParagraphs never leaves orphan closing p on mismatched nesting`() {
        val html = "<p><p>A</p>Trailing</p>"
        assertEquals(html, JunkDetect.repairParagraphs(html))
    }

    @Test
    fun `decodeEntities handles hex, avoids double-unescape, and ignores surrogates`() {
        assertEquals("It’s &lt;safe&gt; &#55296;", JunkDetect.decodeEntities("It&#x2019;s &amp;lt;safe&amp;gt; &#55296;"))
    }
}
