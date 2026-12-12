package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Test

class MoxhiTokenizerTest {

    private fun tokenizer(byteFallback: Boolean = true) = MoxhiTokenizer(
        vocab = mapOf(
            "<pad>" to 0,
            "<s>" to 1,
            "</s>" to 2,
            "<unk>" to 3,
            "▁" to 4,
            "▁你" to 5,
            "好" to 6,
            "世" to 7,
            "界" to 8,
            "世界" to 9,
            "你" to 10,
            "<0xE7>" to 11,
            "<0x8C>" to 12,
            "<0xAB>" to 13,
        ),
        merges = listOf("▁" to "你", "世" to "界"),
        eosId = 2,
        unkId = 3,
        byteFallback = byteFallback,
    )

    @Test
    fun `words get a metaspace prefix, merges apply, eos is appended`() {
        // 你好 -> ▁你 好 ; 世界 -> ▁ 世界
        assertEquals(listOf(5, 6, 4, 9, 2), tokenizer().encode("你好 世界"))
    }

    @Test
    fun `unknown character falls back to its utf8 bytes`() {
        // 猫 is E7 8C AB in UTF-8 and has no token of its own here.
        assertEquals(listOf(5, 11, 12, 13, 2), tokenizer().encode("你猫"))
    }

    @Test
    fun `unknown character is unk without byte fallback`() {
        assertEquals(listOf(4, 3, 2), tokenizer(byteFallback = false).encode("猫"))
    }

    @Test
    fun `blank text is only the eos`() {
        assertEquals(listOf(2), tokenizer().encode("  \n "))
    }

    @Test
    fun `decode strips the leading space and reassembles bytes`() {
        val tokenizer = tokenizer()
        assertEquals("你好 世界", tokenizer.decode(listOf(5, 6, 4, 9, 2)))
        assertEquals("你猫", tokenizer.decode(listOf(5, 11, 12, 13)))
        assertEquals("你", tokenizer.decode(listOf(0, 5, 2, 6)))
    }

    @Test
    fun `tokenizer json parses vocab and pair merges`() {
        val json = """
            {
              "model": {
                "type": "BPE",
                "unk_token": "<unk>",
                "byte_fallback": true,
                "vocab": {"<pad>": 0, "<s>": 1, "</s>": 2, "<unk>": 3, "▁你": 4, "好": 5, "▁": 6, "你": 7},
                "merges": [["▁", "你"]]
              }
            }
        """.trimIndent()
        val tokenizer = MoxhiTokenizer.fromTokenizerJson(json)
        assertEquals(listOf(4, 5, 2), tokenizer.encode("你好"))
    }
}
