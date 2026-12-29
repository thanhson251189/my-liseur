package com.chmouel.liseur.mychaptertitles

import com.chmouel.liseur.mywebnovel.SourceLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterTitleTranslationTest {
    @Test
    fun `chapter titles detect their source language`() {
        assertEquals(SourceLanguage.ZH, chapterTitleSourceLanguage("第一千四百三十五章 冥府不空，我不成佛！"))
        assertEquals(SourceLanguage.JA, chapterTitleSourceLanguage("第1話 こんにちは"))
        assertEquals(SourceLanguage.EN, chapterTitleSourceLanguage("Chapter 12 The End"))
        assertEquals(SourceLanguage.VI, chapterTitleSourceLanguage("Chương 12 Kết thúc"))
        assertNull(chapterTitleSourceLanguage("123"))
        assertNull(chapterTitleSourceLanguage("123", bookLanguage = SourceLanguage.ZH))
        assertNull(chapterTitleSourceLanguage("", bookLanguage = SourceLanguage.ZH))
        assertFalse(chapterTitleNeedsTranslation("123", "vi", SourceLanguage.ZH))
        assertFalse(chapterTitleNeedsTranslation("", "vi", SourceLanguage.ZH))
    }

    @Test
    fun `book language breaks ties for ambiguous latin titles`() {
        assertEquals(
            SourceLanguage.VI,
            chapterTitleSourceLanguage("Chuong 1: Mo dau", bookLanguage = SourceLanguage.VI),
        )
        assertEquals(SourceLanguage.VI, chapterSourceLanguageTag("vi-VN"))
        assertEquals(SourceLanguage.ZH, chapterSourceLanguageTag("zh-Hans"))
        assertEquals(SourceLanguage.OTHER, chapterSourceLanguageTag("ru"))
        assertNull(chapterSourceLanguageTag(null))
    }

    @Test
    fun `only titles in another language than the target need translation`() {
        assertTrue(chapterTitleNeedsTranslation("第一章 开始", "vi"))
        assertTrue(chapterTitleNeedsTranslation("Chapter 12 The End", "vi", SourceLanguage.EN))
        assertFalse(chapterTitleNeedsTranslation("Chapter 12 The End", "en", SourceLanguage.EN))
        assertFalse(chapterTitleNeedsTranslation("Chương 12 Kết thúc", "vi"))
        assertFalse(chapterTitleNeedsTranslation("Chuong 1: Mo dau", "vi", SourceLanguage.VI))
        assertTrue(chapterTitleNeedsTranslation("Chuong 1: Mo dau", "en", SourceLanguage.VI))
        assertFalse(chapterTitleNeedsTranslation("", "vi"))
    }

    @Test
    fun `non-core book languages keep their exact tag for accented and plain latin titles`() {
        assertEquals(ChapterTitleSource(SourceLanguage.OTHER, "fr"), chapterTitleSource("Chapitre 1 : Début", "fr"))
        assertEquals(ChapterTitleSource(SourceLanguage.OTHER, "fr"), chapterTitleSource("Chapitre 2 : La nuit", "fr"))
        assertTrue(chapterTitleNeedsTranslation("Chapitre 1 : Début", "vi", "fr"))
        assertTrue(chapterTitleNeedsTranslation("Chapitre 2 : La nuit", "vi", "fr"))
        assertFalse(chapterTitleNeedsTranslation("Chapitre 1 : Début", "fr", "fr"))
        assertEquals(ChapterTitleSource(SourceLanguage.OTHER, "ru"), chapterTitleSource("Глава 1. Начало", "ru"))
        assertEquals(ChapterTitleSource(SourceLanguage.VI, "vi"), chapterTitleSource("Chương 1: Mở đầu", "fr"))
        assertFalse(chapterTitleNeedsTranslation("123", "vi", "fr"))
        assertNull(chapterTitleSource("123", "und"))
    }
}
