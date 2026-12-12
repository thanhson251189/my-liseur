package com.chmouel.liseur.mymoxhimt

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class MoxhiDialogueTextTest {

    @Test
    fun `straight quotes are one range`() {
        assertEquals(listOf(2..6), MoxhiDialogueText.quotedRanges("他说\"你好吗\"然后走了"))
    }

    @Test
    fun `curly and corner quotes pair with their own closers`() {
        val text = "“走吧。”他说道「快一点」又说『别回头』"
        assertEquals(listOf(0..4, 8..12, 15..19), MoxhiDialogueText.quotedRanges(text))
    }

    @Test
    fun `two dialogues in one sentence both count`() {
        val text = "“你去哪儿？”“回家。”"
        assertEquals(listOf(0..6, 7..11), MoxhiDialogueText.quotedRanges(text))
    }

    @Test
    fun `an unmatched opener stays plain`() {
        assertEquals(emptyList<IntRange>(), MoxhiDialogueText.quotedRanges("他说“走吧，然后"))
        assertEquals(emptyList<IntRange>(), MoxhiDialogueText.quotedRanges("没有对话的句子。"))
    }

    @Test
    fun `annotated text keeps every character`() {
        val text = "他低声说：“别出声。”"
        assertEquals(text, MoxhiDialogueText.annotated(text).text)
    }

    @Test
    fun `annotated with an italic family styles each quote with that family`() {
        val text = "Hắn hỏi: “Đi không?” Rồi im."
        val styled = MoxhiDialogueText.annotated(text, FontFamily.Default)
        assertEquals(text, styled.text)
        assertEquals(1, styled.spanStyles.size)
        assertEquals(9, styled.spanStyles.first().start)
        assertEquals(FontStyle.Italic, styled.spanStyles.first().item.fontStyle)
        assertEquals(FontFamily.Default, styled.spanStyles.first().item.fontFamily)
    }
}
