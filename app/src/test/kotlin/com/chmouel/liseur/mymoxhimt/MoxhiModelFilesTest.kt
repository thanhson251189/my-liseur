package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoxhiModelFilesTest {

    @Test
    fun `each set is direct repo links`() {
        val expected = mapOf(
            MoxhiModelSet.MOXHI60 to listOf(
                "config.json",
                "tokenizer.json",
                "encoder_model_quantized.onnx",
                "decoder_model_merged_quantized.onnx",
            ),
            MoxhiModelSet.MOXHI30 to listOf(
                "config.json",
                "tokenizer.json",
                "encoder_model.onnx",
                "decoder_model_merged.onnx",
            ),
            MoxhiModelSet.HACHIMI30 to listOf(
                "config.json",
                "tokenizer.json",
                "encoder_model_quantized.onnx",
                "decoder_model_merged_quantized.onnx",
            ),
            MoxhiModelSet.HACHIMI60 to listOf(
                "config.json",
                "trim_meta.json",
                "encoder_model.onnx",
                "decoder_model.onnx",
                "tokenizer.json",
            ),
        )
        for (set in MoxhiModelSet.entries) {
            val files = MoxhiModelFiles.filesFor(set)
            assertEquals(expected.getValue(set), files.map { it.fileName })
            for (file in files) {
                assertTrue(file.url.endsWith("/" + file.path))
                // Following the repo means the branch link, never a pinned commit.
                assertTrue(file.url.contains("/resolve/main/"))
            }
        }
    }

    @Test
    fun `hachimi60 borrows moxhi60 tokenizer and serves its own q8 files`() {
        val files = MoxhiModelFiles.filesFor(MoxhiModelSet.HACHIMI60)
        val tokenizer = MoxhiModelFiles.tokenizerOf(MoxhiModelSet.HACHIMI60)
        assertEquals(
            "https://huggingface.co/${MoxhiModelSet.MOXHI60.repo}/resolve/main/tokenizer.json",
            tokenizer.url,
        )
        for (file in files.filter { it != tokenizer }) {
            assertTrue(file.url.startsWith("https://huggingface.co/${MoxhiModelSet.HACHIMI60.repo}/resolve/main/"))
        }
    }

    @Test
    fun `role lookups find one file per set`() {
        for (set in MoxhiModelSet.entries) {
            assertTrue(MoxhiModelFiles.encoderOf(set).fileName.contains("encoder"))
            assertTrue(MoxhiModelFiles.decoderOf(set).fileName.contains("decoder"))
            assertEquals("config.json", MoxhiModelFiles.configOf(set).fileName)
            assertEquals("tokenizer.json", MoxhiModelFiles.tokenizerOf(set).fileName)
        }
    }

    @Test
    fun `only the split export carries a trim table`() {
        assertNull(MoxhiModelFiles.trimMetaOf(MoxhiModelSet.MOXHI60))
        assertNull(MoxhiModelFiles.trimMetaOf(MoxhiModelSet.MOXHI30))
        assertNull(MoxhiModelFiles.trimMetaOf(MoxhiModelSet.HACHIMI30))
        assertEquals("trim_meta.json", MoxhiModelFiles.trimMetaOf(MoxhiModelSet.HACHIMI60)?.fileName)
    }

    @Test
    fun `keep ids parse in order`() {
        val ids = MoxhiOnnxTranslator.keepIdsFrom("""{"keep_ids": [0, 1, 2, 77]}""")
        assertEquals(listOf(0, 1, 2, 77), ids.toList())
    }

    @Test
    fun `downloaded version survives a round trip`() {
        val version = MoxhiDownloadedVersion(etag = "\"abc\"", size = 123L, sha256 = "deadbeef")
        assertEquals(version, MoxhiDownloadedVersion.parse(version.encode()))
        assertEquals(null, MoxhiDownloadedVersion.parse("size=123\n"))
        assertEquals(null, MoxhiDownloadedVersion.parse(""))
    }

    @Test
    fun `etag wins over size when both sides have one`() {
        val stored = MoxhiDownloadedVersion(etag = "a", size = 100L, sha256 = "x")
        assertTrue(stored.matches(MoxhiRemoteVersion(etag = "a", size = 999L)))
        assertFalse(stored.matches(MoxhiRemoteVersion(etag = "b", size = 100L)))
    }

    @Test
    fun `size decides when an etag is missing`() {
        val stored = MoxhiDownloadedVersion(etag = null, size = 100L, sha256 = "x")
        assertTrue(stored.matches(MoxhiRemoteVersion(etag = null, size = 100L)))
        assertFalse(stored.matches(MoxhiRemoteVersion(etag = null, size = 101L)))
        assertFalse(stored.matches(MoxhiRemoteVersion(etag = null, size = -1L)))
    }
}
