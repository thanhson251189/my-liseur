package com.chmouel.liseur.myenmt

import org.junit.Assert.assertEquals
import org.junit.Test

class UnigramTokenizerTest {
    private val sampleJson = """
        {
          "added_tokens": [
            {"id": 0, "special": true, "content": "</s>"},
            {"id": 1, "special": true, "content": "<unk>"},
            {"id": 10, "special": true, "content": "<pad>"}
          ],
          "model": {
            "type": "Unigram",
            "unk_id": 2,
            "vocab": [
              ["</s>", 0.0],
              ["<unk>", 0.0],
              [",", -3.0],
              ["▁hello", -1.0],
              ["▁he", -5.0],
              ["llo", -5.0],
              ["▁world", -1.2],
              ["!", -2.0],
              ["▁你", -1.5],
              ["好", -1.5],
              ["<pad>", 0.0]
            ]
          }
        }
    """.trimIndent()

    @Test
    fun `resolves special tokens from added_tokens instead of bogus model unk_id`() {
        val tok = UnigramTokenizer.fromTokenizerJson(sampleJson)
        assertEquals(0, tok.eosId)
        assertEquals(1, tok.unkId)
        assertEquals(10, tok.padId)
    }

    @Test
    fun `viterbi picks higher-scoring multi-char piece over split pieces`() {
        val tok = UnigramTokenizer.fromTokenizerJson(sampleJson)
        assertEquals(listOf(3, 6, 7, 0), tok.encode("hello world!"))
        assertEquals(listOf(3, 6, 7), tok.encode("hello world!", addEos = false))
    }

    @Test
    fun `normalizes fullwidth punctuation and collapses consecutive unknown tokens`() {
        val tok = UnigramTokenizer.fromTokenizerJson(sampleJson)
        // Fullwidth `！` normalizes to `!` (id 7); unknown `xyz` collapses to a single <unk> (id 1).
        assertEquals(listOf(1, 7, 0), tok.encode("xyz！"))
        assertEquals(listOf(8, 9, 2, 0), tok.encode("你好，"))
    }

    @Test
    fun `handles supplementary unicode characters without splitting surrogate pairs`() {
        val tok = UnigramTokenizer.fromTokenizerJson(sampleJson)
        // Two supplementary emoji outside vocab collapse to one <unk> followed by eos.
        assertEquals(listOf(1, 0), tok.encode("\uD83D\uDE00\uD83D\uDE01"))
    }

    @Test
    fun `decode strips leading space stops at eos and skips pad`() {
        val tok = UnigramTokenizer.fromTokenizerJson(sampleJson)
        assertEquals("hello world!", tok.decode(listOf(10, 3, 6, 7, 0, 3)))
        assertEquals("hello\uFFFD!", tok.decode(listOf(3, 1, 7)))
    }
}
