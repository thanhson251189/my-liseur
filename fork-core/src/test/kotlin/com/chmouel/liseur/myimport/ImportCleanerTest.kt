package com.chmouel.liseur.myimport

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportCleanerTest {

    private val allOn = ImportCleanOptions()

    @Test
    fun `cleaning stops early when cancelled`() {
        val chapters = (1..20).map { SplitChapter("第${it}章", "第一段。\n第二段。\n第三段。") }
        var checks = 0
        assertThrows(CancellationException::class.java) {
            ImportCleaner.clean(chapters, allOn, cancelled = { ++checks > 2 })
        }
    }

    @Test
    fun `disabled cleaning returns chapters untouched`() {
        val chapters = listOf(
            SplitChapter("第1章 开始", "第1章 开始\n正文。\n观看访问??"),
            SplitChapter("第1章 开始", "第1章 开始\n正文。\n观看访问??"),
        )
        val result = ImportCleaner.clean(chapters, ImportCleanOptions(enabled = false))
        assertEquals(chapters, result.chapters)
        assertEquals(ImportCleanStats(), result.stats)
    }

    @Test
    fun `identical duplicate chapters are dropped and different ones kept`() {
        val chapters = listOf(
            SplitChapter("第1章 开始", "第一段。\n第二段。"),
            SplitChapter("第1章 开始", "第一段。\n第二段。"),
            SplitChapter("第1章 开始", "另一段不同的正文。"),
            SplitChapter("第2章 继续", "第一段。\n第二段。"),
        )
        val result = ImportCleaner.clean(chapters, allOn)
        assertEquals(3, result.chapters.size)
        assertEquals(listOf("第1章 开始", "第1章 开始", "第2章 继续"), result.chapters.map { it.title })
        assertEquals(1, result.stats.removedChapters)
    }

    @Test
    fun `duplicate title check ignores case and extra whitespace`() {
        val chapters = listOf(
            SplitChapter("Chapter 1", "Some body text here."),
            SplitChapter("  chapter   1 ", "Some   body text here."),
        )
        val result = ImportCleaner.clean(chapters, allOn)
        assertEquals(1, result.chapters.size)
        assertEquals(1, result.stats.removedChapters)
    }

    @Test
    fun `repeated title lines at the start are removed`() {
        val chapter = SplitChapter(
            "第5章 羽书",
            "第5章 羽书\n第5章 羽书\n正文第一段。\n第5章 羽书\n正文第二段。\n后面再提起第5章 羽书也没事。",
        )
        val result = ImportCleaner.clean(listOf(chapter), allOn)
        assertEquals(1, result.chapters.size)
        val text = result.chapters[0].text
        assertTrue(!text.contains("第5章 羽书\n"))
        assertTrue(text.contains("正文第一段。"))
        assertTrue(text.contains("后面再提起第5章 羽书也没事。"))
        assertEquals(3, result.stats.removedTitleLines)
    }

    @Test
    fun `short chapter titles repeated in the body are removed`() {
        val chapter = SplitChapter("Chương 5", "Chương 5\nChương 5\nNội dung thật.")
        val result = ImportCleaner.clean(listOf(chapter), allOn)
        assertEquals("Nội dung thật.", result.chapters[0].text)
        assertEquals(2, result.stats.removedTitleLines)
    }

    @Test
    fun `known ads in several languages and garbled lines are removed`() {
        val lines = listOf(
            "正文第一段。",
            "观看访问?9",
            "想看更多精彩章节，????????.??????",
            "本章节来源于??",
            "??提醒您查看最新内容",
            "??9最快的",
            "，??9",
            "??",
            "章节????????.??????",
            "看本书，.?",
            "D、『』～(▽｀???)=▊=▋=▍",
            "更多精彩小说，请访问：速读谷 http://www.sudugu520.com",
            "Đọc truyện tại truyenfull.vn để xem thêm",
            "Nguồn: truyenfull",
            "Read more at example.com",
            "Advertisement",
            "正文第二段。",
        )
        val chapter = SplitChapter("第1章", lines.joinToString("\n"))
        val result = ImportCleaner.clean(listOf(chapter), allOn)
        assertEquals("正文第一段。\n正文第二段。", result.chapters[0].text)
        assertEquals(15, result.stats.removedAdLines)
    }

    @Test
    fun `ordinary prose with question marks is kept`() {
        val chapter = SplitChapter("第1章", "张羽，估值？？？\n他问：「真的吗？？」\n普通正文。")
        val result = ImportCleaner.clean(listOf(chapter), allOn)
        assertEquals(0, result.stats.removedAdLines)
        assertTrue(result.chapters[0].text.contains("张羽，估值？？？"))
    }

    @Test
    fun `lines repeated across most chapters are removed and story repeats are kept`() {
        val repeatedAd = "请访问小说网站阅读最新章节，谢谢支持"
        val storyRepeat = "这一段是剧情里反复出现的话"
        val shortRepeat = "短句"
        val chapters = (1..4).map { index ->
            val lines = mutableListOf("第${index}章正文。")
            if (index <= 3) lines += repeatedAd
            if (index <= 3) lines += shortRepeat
            if (index <= 2) lines += storyRepeat
            SplitChapter("第${index}章", lines.joinToString("\n"))
        }
        val result = ImportCleaner.clean(chapters, allOn)
        assertTrue(result.chapters.none { it.text.contains(repeatedAd) })
        assertTrue(result.chapters.take(3).all { it.text.contains(shortRepeat) })
        assertTrue(result.chapters.take(2).all { it.text.contains(storyRepeat) })
        assertEquals(3, result.stats.removedAdLines)
    }

    @Test
    fun `statistical cleaning does nothing with fewer than three chapters`() {
        val ad = "请访问小说网站阅读最新章节，谢谢支持"
        val chapters = listOf(
            SplitChapter("第1章", "正文一。\n$ad"),
            SplitChapter("第2章", "正文二。\n$ad"),
        )
        val result = ImportCleaner.clean(chapters, allOn)
        assertTrue(result.chapters.all { it.text.contains(ad) })
        assertEquals(0, result.stats.removedAdLines)
    }

    @Test
    fun `each cleanup sub option can be turned off`() {
        val chapters = listOf(
            SplitChapter("第5章", "第5章\n正文。\n观看访问??\n" + "重复的广告文字内容超过十二个字。"),
            SplitChapter("第5章", "第5章\n正文。\n观看访问??\n" + "重复的广告文字内容超过十二个字。"),
            SplitChapter("第6章", "第6章\n正文。\n观看访问??\n" + "重复的广告文字内容超过十二个字。"),
        )
        val noDuplicates = ImportCleaner.clean(chapters, allOn.copy(duplicates = false))
        assertEquals(3, noDuplicates.chapters.size)
        val noTitleEcho = ImportCleaner.clean(chapters, allOn.copy(titleEcho = false))
        assertTrue(noTitleEcho.chapters[0].text.contains("第5章"))
        val noPattern = ImportCleaner.clean(chapters, allOn.copy(adsByPattern = false))
        assertTrue(noPattern.chapters[0].text.contains("观看访问??"))
        val noRepeated = ImportCleaner.clean(chapters, allOn.copy(adsRepeated = false))
        assertTrue(noRepeated.chapters[0].text.contains("重复的广告文字内容超过十二个字。"))
    }

    @Test
    fun `a chapter left empty after cleanup is dropped`() {
        val chapters = listOf(
            SplitChapter("第1章", "第1章\n观看访问??"),
            SplitChapter("第2章", "真正的正文。"),
        )
        val result = ImportCleaner.clean(chapters, allOn)
        assertEquals(1, result.chapters.size)
        assertEquals("第2章", result.chapters[0].title)
        assertEquals(1, result.stats.removedChapters)
    }

    @Test
    fun `when every chapter would be emptied the original book is kept`() {
        val chapters = listOf(SplitChapter("第1章", "第1章\n观看访问??"))
        val result = ImportCleaner.clean(chapters, allOn)
        assertEquals(chapters, result.chapters)
        assertEquals(ImportCleanStats(), result.stats)
    }
}
