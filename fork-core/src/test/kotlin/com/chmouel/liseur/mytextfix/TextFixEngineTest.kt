package com.chmouel.liseur.mytextfix

import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFixEngineTest {

    private fun rule(find: String, replace: String, bookUrl: String? = null, enabled: Boolean = true, id: Long = 0, regex: Boolean = false) =
        TextFixRule(id = id, find = find, replace = replace, regex = regex, bookUrl = bookUrl, enabled = enabled, updatedAt = 0)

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

    @Test
    fun `normalizeRuleInput strips bilingual em-spaces, ideographic spaces and invisible chars`() {
        assertEquals("Từ này", normalizeRuleInput("\u2003\u2003Từ\u200B này\u00AD\uFEFF"))
        assertEquals("một hai", normalizeRuleInput("\u3000\u00A0một\u2003hai\u3000"))
    }

    @Test
    fun `rules stored with bilingual em-spaces still match plain translations`() {
        val engine = TextFixEngine.of(listOf(rule("\u2003\u2003Tiểu Bạch", "Bạch Nhi")), null)
        assertEquals("Bạch Nhi bước vào.", engine.apply("Tiểu Bạch bước vào."))
    }

    @Test
    fun `rules match across Vietnamese NFC and NFD forms`() {
        val nfc = "Tiểu Bạch"
        val nfd = Normalizer.normalize(nfc, Normalizer.Form.NFD)
        val engineFromNfdRule = TextFixEngine.of(listOf(rule(nfd, "Bạch Nhi")), null)
        assertEquals("Bạch Nhi cười.", engineFromNfdRule.apply("$nfc cười."))

        val engineFromNfcRule = TextFixEngine.of(listOf(rule(nfc, "Bạch Nhi")), null)
        assertEquals("Bạch Nhi cười.", engineFromNfcRule.apply("$nfd cười."))
    }

    @Test
    fun `rules match source text containing nbsp or zero-width chars symmetrically`() {
        val engine = TextFixEngine.of(listOf(rule("Tiểu Bạch", "Bạch Nhi")), null)
        assertEquals("Bạch Nhi bước\u00A0vào.", engine.apply("Tiểu\u00A0\u200BBạch bước\u00A0vào."))
        assertTrue(engine.touches("Tiểu\u200B Bạch"))
    }

    @Test
    fun `normalizeReplaceInput preserves intentional spaces`() {
        assertEquals(" ", normalizeReplaceInput(" "))
        val engine = TextFixEngine.of(listOf(rule("-", " ")), null)
        assertEquals("A B", engine.apply("A-B"))
    }

    @Test
    fun `regex rules replace with numbered and named groups`() {
        val numbered = TextFixEngine.of(listOf(rule("""(\d+)-(\d+)""", "$2-$1", regex = true)), null)
        assertEquals("456-123", numbered.apply("123-456"))
        val named = TextFixEngine.of(listOf(rule("""(?<num>\d+)""", "${'$'}{num}x", regex = true)), null)
        assertEquals("12x", named.apply("12"))
    }

    @Test
    fun `regex rules ignore case like plain rules`() {
        val engine = TextFixEngine.of(listOf(rule("hello", "hi", regex = true)), null)
        assertEquals("hi world", engine.apply("HELLO world"))
    }

    @Test
    fun `an invalid regex rule is left out`() {
        val engine = TextFixEngine.of(listOf(rule("([", "x", regex = true)), null)
        assertTrue(engine.empty)
        assertEquals("unchanged", engine.apply("unchanged"))
    }

    @Test
    fun `the longest match wins between a regex and a plain rule`() {
        val engine = TextFixEngine.of(
            listOf(rule("ab", "LITERAL", id = 2), rule("a.c", "REGEX", id = 1, regex = true)),
            null,
        )
        assertEquals("REGEX", engine.apply("abc"))
        val shorter = TextFixEngine.of(
            listOf(rule("abc", "LITERAL", id = 2), rule("a.", "REGEX", id = 1, regex = true)),
            null,
        )
        assertEquals("LITERAL", shorter.apply("abc"))
    }

    @Test
    fun `a book regex rule beats a global one of the same length`() {
        val rules = listOf(
            rule("a.", "GLOBAL", id = 1, regex = true),
            rule("ab", "BOOK", bookUrl = "file:///one.epub", id = 2, regex = true),
        )
        assertEquals("BOOK", TextFixEngine.of(rules, "file:///one.epub").apply("ab"))
        assertEquals("GLOBAL", TextFixEngine.of(rules, "file:///two.epub").apply("ab"))
    }

    @Test
    fun `zero-length regex matches never loop or consume text`() {
        val engine = TextFixEngine.of(listOf(rule("a*", "x", regex = true)), null)
        assertEquals("bbb", engine.apply("bbb"))
    }

    @Test
    fun `regex rules run on normalized text`() {
        val engine = TextFixEngine.of(listOf(rule("""Tôi\s+thích""", "Tôi mến", regex = true)), null)
        assertEquals("Tôi mến sách", engine.apply("Tôi\u00A0thích sách"))
    }

    @Test
    fun `a dollar can be escaped in a regex replacement`() {
        val engine = TextFixEngine.of(listOf(rule("a", """\$1""", regex = true)), null)
        assertEquals("$1", engine.apply("a"))
    }

    @Test
    fun `a trailing digit after a group reference stays literal`() {
        val engine = TextFixEngine.of(listOf(rule("""(\d)(\d)""", "$12", regex = true)), null)
        assertEquals("32", engine.apply("34"))
    }

    @Test
    fun `applyPreview returns the applied text and the match count together`() {
        val literal = TextFixEngine.of(listOf(rule("hắn", "yêu tinh")), null)
        val literalPreview = literal.applyPreview("hắn ta và HẮN")
        assertEquals("yêu tinh ta và yêu tinh", literalPreview.text)
        assertEquals(2, literalPreview.matches)

        val regex = TextFixEngine.of(listOf(rule("a+", "x", regex = true)), null)
        val regexPreview = regex.applyPreview("aa b aaa")
        assertEquals("x b x", regexPreview.text)
        assertEquals(2, regexPreview.matches)

        assertEquals(TextFixPreview("same", 0), literal.applyPreview("same"))
    }
}
