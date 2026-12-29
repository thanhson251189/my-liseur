package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceScriptGuardTest {

    @Test
    fun `chinese accepts han text including mixed latin and rejects non-han`() {
        assertTrue(SourceScriptGuard.matchesSourceScript("zh", "你好世界"))
        assertTrue(SourceScriptGuard.matchesSourceScript("zh-Hant", "時間之主"))
        assertTrue(SourceScriptGuard.matchesSourceScript("zh-Hans", "他拿出iPhone拍照。"))
        assertFalse(SourceScriptGuard.matchesSourceScript("zh", "Hello world"))
        assertFalse(SourceScriptGuard.matchesSourceScript("zh", "Xin chào thế giới"))
        assertFalse(SourceScriptGuard.matchesSourceScript("zh", "12345 ..."))
    }

    @Test
    fun `vietnamese accepts diacritics and short unaccented words and rejects chinese or english sentences`() {
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Thời Gian Chi Chủ"))
        assertTrue(SourceScriptGuard.matchesSourceScript("vi-VN", "Anh ấy mở cửa phòng."))
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Ai?"))
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Sao?"))
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "你好世界"))
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "He opened the door and walked inside."))
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "Chapter 1: The Beginning of Time"))
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "12345 ..."))
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "He stopped at the café on the corner of the street."))
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "She listened to a résumé presentation at the office yesterday."))
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "你好 Ai"))
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Anh ấy bước vào căn phòng và đóng cửa lại."))
        // Latin-1 only Vietnamese diacritics (no đ/ă/ơ/ư or U+1EA0..U+1EF9).
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Còn không?"))
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Anh có làm gì không mà nói?"))
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Cô có tin không?"))
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Có ba con mèo trên bàn."))
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Ta nhìn cô mà không nói gì."))
        // Vietnamese with brief inline Han annotation.
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Chiêu thức Kiếm Khí (剑气) rất mạnh."))
        assertTrue(SourceScriptGuard.matchesSourceScript("vi", "Chương 1: 道"))
        // English with borrowed Latin-1 diacritics and Chinese with embedded Latin.
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "We met at a café for a quick résumé review."))
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "He ate a café."))
        assertFalse(SourceScriptGuard.matchesSourceScript("vi", "他拿出iPhone拍照。"))
    }
}
