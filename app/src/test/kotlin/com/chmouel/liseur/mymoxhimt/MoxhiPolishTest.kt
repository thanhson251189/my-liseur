package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Each case is a shape actually seen in the speed test's answers on a phone
 * (12/2026): straight quotes, a sentence that stopped without a mark, a quote
 * opened and never filled.
 */
class MoxhiPolishTest {

    @Test
    fun `straight quotes become the book's own`() {
        assertEquals(
            "Hắn nói: “Việc này cần bàn bạc.”",
            MoxhiPolish.repair("他缓缓说道：“此事需要从长计议。”", "Hắn nói: \"Việc này cần bàn bạc.\""),
        )
    }

    @Test
    fun `a pair mixed of straight and curly is made consistent`() {
        assertEquals(
            "“Chờ chết sao?”",
            MoxhiPolish.repair("等死吗？", "\"Chờ chết sao?”"),
        )
    }

    @Test
    fun `a sentence that stopped without a mark gets the source's one`() {
        assertEquals(
            "Ngay cả gió cũng không dám thổi nữa.",
            MoxhiPolish.repair("连风都不敢再吹。", "Ngay cả gió cũng không dám thổi nữa"),
        )
    }

    @Test
    fun `a question or an exclamation keeps its own mark`() {
        assertEquals("Sao lại thế?", MoxhiPolish.repair("怎么回事？", "Sao lại thế"))
        assertEquals("Chạy đi!", MoxhiPolish.repair("快跑！", "Chạy đi"))
    }

    @Test
    fun `the mark belongs inside the closing quote`() {
        assertEquals("Nói: “X.”", MoxhiPolish.repair("道：“X。”", "Nói: “X”"))
    }

    @Test
    fun `a quote opened and never filled is dropped, not filled in`() {
        // The model promised words it did not give; the app must not invent them,
        // and a colon is a fine way for a sentence to trail off.
        assertEquals("Hắn chậm rãi mở lời:", MoxhiPolish.repair("他缓缓开口说道：“此事从长计议。”", "Hắn chậm rãi mở lời: “"))
    }

    @Test
    fun `a source with no ending mark gets none`() {
        assertEquals("Gió vừa dừng", MoxhiPolish.repair("风刚停", "Gió vừa dừng"))
    }

    @Test
    fun `text that is already right is left alone`() {
        val answer = "“Ngươi điên rồi!” Thẩm Thanh Trúc sắc mặt trắng bệch."
        assertEquals(answer, MoxhiPolish.repair("“你疯了！”沈青竹脸色煞白。", answer))
        assertEquals(answer, MoxhiPolish.repair("“你疯了！”沈青竹脸色煞白。", MoxhiPolish.repair("“你疯了！”沈青竹脸色煞白。", answer)))
    }

    @Test
    fun `edges and doubled spaces go, words stay`() {
        val source = "他深吸一口气，运转灵力。"
        val answer = "  Hắn   hít sâu một hơi, vận chuyển   linh lực  "
        val repaired = MoxhiPolish.repair(source, answer)
        assertEquals("Hắn hít sâu một hơi, vận chuyển linh lực.", repaired)
        // Nothing was added or removed but marks and spacing.
        assertEquals(
            answer.filterNot { it.isWhitespace() || it in "\"“”.,、" }.toList(),
            repaired.filterNot { it.isWhitespace() || it in "\"“”.,、" }.toList(),
        )
    }

    @Test
    fun `a curly opener followed by a straight closer closes the quote`() {
        assertEquals(
            "Hắn nói: “Đi thôi.”",
            MoxhiPolish.repair("他说道：“走吧。”", "Hắn nói: “Đi thôi.\""),
        )
    }

    @Test
    fun `mid-sentence punctuation in unended headings or hanging clauses is not copied to the end`() {
        assertEquals("Chương 1.5 Trở về", MoxhiPolish.repair("第1.5章 归来", "Chương 1.5 Trở về"))
        assertEquals("“Ngươi đi đâu?” hắn nghĩ", MoxhiPolish.repair("“你去哪？”他想", "“Ngươi đi đâu?” hắn nghĩ"))
    }

    @Test
    fun `corner quotes keep terminator inside instead of appending trailing period`() {
        assertEquals("「Đi thôi。」", MoxhiPolish.repair("「走吧。」", "「Đi thôi。」"))
        assertEquals("「Đi thôi.」", MoxhiPolish.repair("「走吧。」", "「Đi thôi」"))
    }
}
