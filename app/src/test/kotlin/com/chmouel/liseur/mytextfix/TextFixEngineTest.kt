package com.chmouel.liseur.mytextfix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFixEngineTest {

    private fun rule(find: String, replace: String, bookUrl: String? = null, enabled: Boolean = true, id: Long = 0) =
        TextFixRule(id = id, find = find, replace = replace, bookUrl = bookUrl, enabled = enabled, updatedAt = 0)

    @Test
    fun `rules rewrite every occurrence ignoring case`() {
        val engine = TextFixEngine.of(listOf(rule("mộ", "Mộ")), null)
        assertEquals("Mộ cha Mộ bà", engine.apply("mộ cha MỘ bà"))
    }

    @Test
    fun `an empty replacement removes the words`() {
        val engine = TextFixEngine.of(listOf(rule("Đọc tại TruyenFull.vn", "")), null)
        assertEquals("Nội dung. ", engine.apply("Nội dung. Đọc tại TruyenFull.vn"))
    }

    @Test
    fun `the longest rule wins where rules overlap`() {
        val engine = TextFixEngine.of(
            listOf(rule("hắn", "yêu tinh", id = 2), rule("hắn ta", "gã", id = 1)),
            null,
        )
        assertEquals("gã và yêu tinh", engine.apply("hắn ta và hắn"))
    }

    @Test
    fun `book rules only answer for their own book`() {
        val rules = listOf(rule("a", "b"), rule("x", "y", bookUrl = "file:///one.epub"))
        assertEquals("b…y", TextFixEngine.of(rules, "file:///one.epub").apply("a…x"))
        assertEquals("b…x", TextFixEngine.of(rules, "file:///two.epub").apply("a…x"))
        // A global engine sees global rules only.
        assertEquals("b…x", TextFixEngine.of(rules, null).apply("a…x"))
    }

    @Test
    fun `disabled, empty and no-op rules never load the engine`() {
        assertTrue(TextFixEngine.of(listOf(rule("a", "b", enabled = false)), null).empty)
        assertTrue(TextFixEngine.of(listOf(rule("", "b")), null).empty)
        assertTrue(TextFixEngine.of(listOf(rule("a", "a")), null).empty)
        assertSame(TextFixEngine.EMPTY, TextFixEngine.of(emptyList(), null))
    }

    @Test
    fun `text without a match comes back untouched`() {
        val engine = TextFixEngine.of(listOf(rule("z", "y")), null)
        val text = "không có gì để thay"
        assertEquals(text, engine.apply(text))
        assertTrue(TextFixEngine.EMPTY.apply(text) === text)
    }

    @Test
    fun `a book-specific rule overrides a global rule for the same words`() {
        val rules = listOf(
            rule("Tiểu Bạch", "Bạch Nhi", bookUrl = null, id = 1),
            rule("Tiểu Bạch", "Tiểu Bạch (chó)", bookUrl = "file:///one.epub", id = 2),
        )
        assertEquals("Tiểu Bạch (chó)", TextFixEngine.of(rules, "file:///one.epub").apply("Tiểu Bạch"))
        assertEquals("Bạch Nhi", TextFixEngine.of(rules, "file:///two.epub").apply("Tiểu Bạch"))
    }
}
