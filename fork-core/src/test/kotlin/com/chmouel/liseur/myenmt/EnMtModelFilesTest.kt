package com.chmouel.liseur.myenmt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnMtModelFilesTest {
    private val hex40 = Regex("^[0-9a-f]{40}$")
    private val hex64 = Regex("^[0-9a-f]{64}$")

    @Test
    fun `all model pairs have valid commit pins, digests, sizes and unique filenames`() {
        for (pair in EnMtPair.entries) {
            assertTrue("${pair.name} revision", hex40.matches(pair.revision))
            val files = EnMtModelFiles.filesFor(pair)
            assertEquals(4, files.size)
            assertEquals(4, files.map { it.fileName }.toSet().size)
            for (file in files) {
                assertTrue("${pair.name}/${file.fileName} sha256", hex64.matches(file.sha256))
                assertTrue("${pair.name}/${file.fileName} size", file.size > 0L)
            }
            assertTrue("encoder" in EnMtModelFiles.encoderOf(pair).fileName)
            assertTrue("decoder" in EnMtModelFiles.decoderOf(pair).fileName)
            assertEquals("config.json", EnMtModelFiles.configOf(pair).fileName)
            assertEquals("tokenizer.json", EnMtModelFiles.tokenizerOf(pair).fileName)
            assertEquals(1.0f, pair.lengthPenalty, 0f)
            assertTrue(EnMtModelFiles.approxSizeMb(pair) > 50)
        }
        assertEquals("decoder_model_fp16.onnx", EnMtModelFiles.decoderOf(EnMtPair.ZH_EN).fileName)
        assertEquals(177, EnMtModelFiles.approxSizeMb(EnMtPair.ZH_EN))
        assertEquals(159, EnMtModelFiles.approxSizeMb(EnMtPair.VI_EN))
    }

    @Test
    fun `inferPairForText picks zh for Han characters and vi otherwise`() {
        val both = setOf(EnMtPair.ZH_EN, EnMtPair.VI_EN)
        assertEquals(EnMtPair.ZH_EN, EnMtModelFiles.inferPairForText("你好世界", both))
        assertEquals(EnMtPair.VI_EN, EnMtModelFiles.inferPairForText("Xin chào thế giới", both))
        assertEquals(EnMtPair.VI_EN, EnMtModelFiles.inferPairForText("你好", setOf(EnMtPair.VI_EN)))
        assertEquals(EnMtPair.ZH_EN, EnMtModelFiles.inferPairForText("Xin chào", setOf(EnMtPair.ZH_EN)))
        assertNull(EnMtModelFiles.inferPairForText("Xin chào", emptySet()))
    }
}
