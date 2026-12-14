package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Test

class MoxhiContextTest {

    @Test
    fun `a chinese window splits on its own terminators`() {
        assertEquals(
            listOf("林昭推门而入，屋里空无一人。", "看见桌上有一封信。"),
            MoxhiContext.sentences("林昭推门而入，屋里空无一人。 看见桌上有一封信。"),
        )
    }

    @Test
    fun `a quote closes the sentence it ends`() {
        assertEquals(
            listOf("他低声道：“小心。”", "然后便走了。"),
            MoxhiContext.sentences("他低声道：“小心。” 然后便走了。"),
        )
        assertEquals(
            listOf("Nói xong, cô ấy cười.”"),
            MoxhiContext.sentences("Nói xong, cô ấy cười.”"),
        )
    }

    @Test
    fun `a vietnamese answer splits like the source`() {
        assertEquals(
            listOf("Hắn ngẩng đầu.", "Nhìn thấy Kiếm Trủng.", "Ánh trăng lạnh lẽo!"),
            MoxhiContext.sentences("Hắn ngẩng đầu. Nhìn thấy Kiếm Trủng. Ánh trăng lạnh lẽo!"),
        )
    }

    @Test
    fun `text without a terminator is one part`() {
        assertEquals(listOf("Gió dừng rồi"), MoxhiContext.sentences("Gió dừng rồi"))
        assertEquals(emptyList<String>(), MoxhiContext.sentences("   "))
    }

    @Test
    fun `the tail is kept only when the reply splits as asked`() {
        assertEquals("Câu hai.", MoxhiContext.tail("Câu một. Câu hai.", 2))
        // One sentence for two asked: the model merged them, so it is not trusted.
        assertEquals(null, MoxhiContext.tail("Chỉ một câu gộp lại.", 2))
        assertEquals(null, MoxhiContext.tail("Thừa câu ra. Vẫn còn.", 1))
        assertEquals(null, MoxhiContext.tail("", 1))
    }

    @Test
    fun `a tail that is only punctuation is refused`() {
        // Seen on a phone: the reply split as asked, but the passage's own part
        // came back as a lone opening quote. That must not reach the page.
        assertEquals(null, MoxhiContext.tail("“", 1))
        assertEquals(null, MoxhiContext.tail("Nói xong.” “", 2))
        assertEquals("Được.", MoxhiContext.tail("Một câu trước. Được.", 2))
    }

    @Test
    fun `a tail must be a whole sentence, quote closers included`() {
        // Also seen on a phone: the model ran two sentences together and the
        // last part stopped mid-quote. Half a sentence is not an answer.
        assertEquals(null, MoxhiContext.tail("Câu trước. Trầm ngâm, mở lời: “Chuyện", 2))
        assertEquals("Nói: “X.”", MoxhiContext.tail("Câu trước. Nói: “X.”", 2))
    }

    @Test
    fun `ascii question mark splits and ends a vietnamese question`() {
        assertEquals(
            listOf("Sao vậy?", "Đi đâu thế?"),
            MoxhiContext.sentences("Sao vậy? Đi đâu thế?"),
        )
        assertEquals("Đi đâu thế?", MoxhiContext.tail("Sao vậy? Đi đâu thế?", 2))
    }

    @Test
    fun `ellipsis, decimal numbers and corner brackets do not split prematurely`() {
        assertEquals(
            listOf("Chương 1.5 bắt đầu…", "“Thật sao?!”", "「Được rồi。」"),
            MoxhiContext.sentences("Chương 1.5 bắt đầu… “Thật sao?!” 「Được rồi。」"),
        )
        assertEquals("「Được rồi。」", MoxhiContext.tail("Đoạn trước. 「Được rồi。」", 2))
    }
}
