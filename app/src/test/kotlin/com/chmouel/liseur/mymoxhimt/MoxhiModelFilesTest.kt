package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            assertTrue(set.revision.matches(HEX40))
            for (file in files) {
                assertTrue(file.url.endsWith("/" + file.path))
                // A repo's branch moves under the app; a commit never does,
                // so every file is fetched at the one this fork verified.
                assertTrue(file.url.contains("/resolve/${file.revision}/"))
                assertTrue(file.sha256.matches(HEX64))
                assertTrue(file.size > 0)
            }
        }
    }

    @Test
    fun `hachimi60 borrows moxhi60 tokenizer and serves its own fp16 files`() {
        val files = MoxhiModelFiles.filesFor(MoxhiModelSet.HACHIMI60)
        val tokenizer = MoxhiModelFiles.tokenizerOf(MoxhiModelSet.HACHIMI60)
        assertEquals(
            "https://huggingface.co/${MoxhiModelSet.MOXHI60.repo}/resolve/${MoxhiModelSet.MOXHI60.revision}/tokenizer.json",
            tokenizer.url,
        )
        for (file in files.filter { it != tokenizer }) {
            assertEquals(MoxhiModelSet.HACHIMI60.repo, file.repo)
            assertTrue(file.url.startsWith("https://huggingface.co/${MoxhiModelSet.HACHIMI60.repo}/"))
        }
    }

    @Test
    fun `every set carries its measured speed`() {
        // The picker's description lines quote measured seconds; a set added without
        // running the speed test on a phone has nothing honest to say about itself.
        assertEquals(MoxhiModelSet.entries.toSet(), MoxhiBenchmark.MEASURED.keys)
        for ((set, measured) in MoxhiBenchmark.MEASURED) {
            assertTrue("$set alone runs faster than it runs with context", measured.first > 0 && measured.first < measured.second)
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
        val version = MoxhiDownloadedVersion(size = 123L, sha256 = "deadbeef")
        assertEquals(version, MoxhiDownloadedVersion.parse(version.encode()))
        assertEquals(null, MoxhiDownloadedVersion.parse("size=123\n"))
        assertEquals(null, MoxhiDownloadedVersion.parse(""))
    }

    @Test
    fun `a record written before the pins still parses, and its digest decides`() {
        // Old `.meta` files carry an `etag=` line the app no longer writes.
        val stored = MoxhiDownloadedVersion.parse("etag=\"abc\"\nsize=123\nsha256=cafe\n")
        assertEquals(MoxhiDownloadedVersion(123L, "cafe"), stored)
        val pin = file(sha = "cafe", size = 123L)
        assertTrue(pin.isWhole(stored, 123L))
        assertFalse(pin.isWhole(stored, 122L))
        assertFalse(pin.isWhole(stored?.copy(sha256 = "beef"), 123L))
        assertFalse(pin.isWhole(null, 123L))
    }

    @Test
    fun `a repo whose files match the pins is not drifted`() {
        val files = listOf(file("onnx/encoder_model.onnx", sha = "aa", size = 100L), file("config.json", size = 7L))
        val tree = """
            [{"type":"file","path":"onnx/encoder_model.onnx","oid":"git","size":100,"lfs":{"oid":"aa"}},
             {"type":"file","path":"config.json","oid":"git","size":7},
             {"type":"directory","path":"onnx","oid":"tree","size":0}]
        """.trimIndent()
        assertFalse(MoxhiUpdates.drifted(tree, files))
    }

    @Test
    fun `a changed graph, a changed file or a missing one is drift`() {
        val pinned = file("onnx/encoder_model.onnx", sha = "aa", size = 100L)
        assertTrue(
            "the repo re-exported the graph",
            MoxhiUpdates.drifted("""[{"type":"file","path":"onnx/encoder_model.onnx","lfs":{"oid":"bb"},"size":100}]""", listOf(pinned)),
        )
        assertTrue(
            "a plain file's bytes changed its length",
            MoxhiUpdates.drifted("""[{"type":"file","path":"config.json","size":8}]""", listOf(file("config.json", size = 7L))),
        )
        assertTrue(
            "the file left the repo",
            MoxhiUpdates.drifted("[]", listOf(pinned)),
        )
    }

    private fun file(path: String = "tokenizer.json", sha: String = "cafe", size: Long = 123L) =
        MoxhiModelFile("DanVP/MoxhiMT-30-onnx", "0123456789abcdef0123456789abcdef01234567", path, sha, size)

    private companion object {
        val HEX40 = Regex("[0-9a-f]{40}")
        val HEX64 = Regex("[0-9a-f]{64}")
    }
}
