package com.chmouel.liseur.mytextfix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class TextFixTransferTest {

    private fun rule(
        find: String,
        replace: String,
        regex: Boolean = false,
        bookUrl: String? = null,
        enabled: Boolean = true,
        id: Long = 0,
    ) = TextFixRule(
        id = id,
        find = find,
        replace = replace,
        regex = regex,
        bookUrl = bookUrl,
        bookTitle = bookUrl?.let { "Book" },
        enabled = enabled,
        updatedAt = 0,
    )

    @Test
    fun `rules survive an encode and decode round trip`() {
        val rules = listOf(
            rule("广告", "", id = 3),
            rule("""(\d+)""", "$1!", regex = true, bookUrl = "file:///one.epub", enabled = false),
        )
        val decoded = TextFixTransfer.decode(TextFixTransfer.encode(rules))
        assertEquals(2, decoded.size)
        assertEquals("广告", decoded[0].find)
        assertEquals("", decoded[0].replace)
        assertEquals("file:///one.epub", decoded[1].bookUrl)
        assertTrue(decoded[1].regex)
        assertTrue(!decoded[1].enabled)
    }

    @Test
    fun `a bare array of rules is accepted`() {
        val decoded = TextFixTransfer.decode("""[{"find":"a","replace":"b"}]""")
        assertEquals(1, decoded.size)
        assertEquals("a", decoded[0].find)
        assertEquals("b", decoded[0].replace)
    }

    @Test
    fun `a newer format version is refused`() {
        val error = assertThrows(TransferException::class.java) {
            TextFixTransfer.decode("""{"format":"liseur-textfix","version":99,"rules":[{"find":"a"}]}""")
        }
        assertEquals(TransferError.UNSUPPORTED_VERSION, error.error)
    }

    @Test
    fun `another app's json is refused`() {
        val error = assertThrows(TransferException::class.java) {
            TextFixTransfer.decode("""{"format":"something-else","rules":[]}""")
        }
        assertEquals(TransferError.NOT_RULES, error.error)
    }

    @Test
    fun `invalid entries are skipped and an empty result is an error`() {
        val decoded = TextFixTransfer.decode("""[{"find":"ok","replace":"x"},{"find":"","replace":"y"},{"replace":"z"}]""")
        assertEquals(1, decoded.size)
        val error = assertThrows(TransferException::class.java) {
            TextFixTransfer.decode("""[{"find":"","replace":"y"}]""")
        }
        assertEquals(TransferError.NOT_RULES, error.error)
    }

    @Test
    fun `merge adds, updates and counts what it did`() {
        val existing = listOf(rule("hello", "hi", id = 7))
        val incoming = listOf(
            rule("HELLO", "hey"),
            rule("new", "word"),
            rule("", "dropped"),
        )
        val merged = TextFixTransfer.merge(existing, incoming, now = 1000)
        assertEquals(1, merged.added)
        assertEquals(1, merged.updated)
        assertEquals(1, merged.skipped)
        assertEquals(7, merged.toWrite.first { it.find.equals("HELLO", true) }.id)
        assertEquals("hey", merged.toWrite.first { it.find.equals("HELLO", true) }.replace)
    }

    @Test
    fun `a regex and a plain rule with the same find are different rules`() {
        val existing = listOf(rule("a", "b", id = 1))
        val incoming = listOf(rule("a", "c", regex = true))
        val merged = TextFixTransfer.merge(existing, incoming, now = 1000)
        assertEquals(1, merged.added)
        assertEquals(0, merged.updated)
    }

    @Test
    fun `duplicate incoming rules collapse into one write`() {
        val incoming = listOf(
            rule("new", "first"),
            rule("NEW", "second"),
        )
        val merged = TextFixTransfer.merge(emptyList(), incoming, now = 1000)
        assertEquals(1, merged.added)
        assertEquals(1, merged.updated)
        assertEquals(1, merged.toWrite.size)
        assertEquals(0, merged.toWrite.single().id)
        assertEquals("second", merged.toWrite.single().replace)
    }

    @Test
    fun `json null fields stay null instead of the text null`() {
        val decoded = TextFixTransfer.decode(
            """[{"find":"a","replace":"b","bookUrl":null,"bookTitle":null}]""",
        )
        assertEquals(1, decoded.size)
        assertNull(decoded[0].bookUrl)
        assertNull(decoded[0].bookTitle)
        assertEquals("a", decoded[0].find)

        val error = assertThrows(TransferException::class.java) {
            TextFixTransfer.decode("""[{"find":null,"replace":"b"}]""")
        }
        assertEquals(TransferError.NOT_RULES, error.error)
    }

    @Test
    fun `imported rules are capped by the decoder`() {
        val many = (0 until TextFixTransfer.MAX_RULES + 1).joinToString(",") { """{"find":"f$it"}""" }
        val error = assertThrows(TransferException::class.java) {
            TextFixTransfer.decode("[$many]")
        }
        assertEquals(TransferError.TOO_MANY, error.error)
    }
}
