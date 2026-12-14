package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Test

class MoxhiOnnxTranslatorTest {

    @Test
    fun `config reads the model file values`() {
        val config = MoxhiConfig.fromJson(
            """
            {
              "pad_token_id": 0, "bos_token_id": 1, "eos_token_id": 2,
              "decoder_start_token_id": 0, "decoder_layers": 2,
              "decoder_attention_heads": 8, "d_model": 448,
              "max_position_embeddings": 512, "vocab_size": 24000,
              "forced_eos_token_id": null
            }
            """.trimIndent(),
        )
        assertEquals(0, config.decoderStartId)
        assertEquals(2, config.eosId)
        assertEquals(56, config.headDim)
        assertEquals(512, config.maxPositionEmbeddings)
    }

    @Test
    fun `config falls back to the exported defaults`() {
        val config = MoxhiConfig.fromJson("{}")
        assertEquals(MoxhiConfig(), config)
    }

    @Test
    fun `past input names cover both decoder layers`() {
        assertEquals(
            listOf(
                "past_key_values.0.decoder.key",
                "past_key_values.0.decoder.value",
                "past_key_values.0.encoder.key",
                "past_key_values.0.encoder.value",
                "past_key_values.1.decoder.key",
                "past_key_values.1.decoder.value",
                "past_key_values.1.encoder.key",
                "past_key_values.1.encoder.value",
            ),
            MoxhiOnnxTranslator.pastInputNames(2),
        )
    }

    @Test
    fun `long sources are bounded and still end with eos`() {
        val ids = (1..600).toList()
        val bounded = MoxhiOnnxTranslator.boundToPositions(ids, 512, eosId = 2)
        assertEquals(512, bounded.size)
        assertEquals(2, bounded.last())
        assertEquals(ids.take(511), bounded.dropLast(1))
        assertEquals(listOf(1, 2), MoxhiOnnxTranslator.boundToPositions(listOf(1, 2), 512, eosId = 2))
    }

    @Test
    fun `bfloat16 bits decode to float32`() {
        assertEquals(1.0f, MoxhiOnnxTranslator.bfloatToFloat(0x3F80), 0f)
        assertEquals(-2.0f, MoxhiOnnxTranslator.bfloatToFloat(0xC000), 0f)
    }
}
