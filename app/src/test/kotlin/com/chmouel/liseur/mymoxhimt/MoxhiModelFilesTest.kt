package com.chmouel.liseur.mymoxhimt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoxhiModelFilesTest {

    @Test
    fun `fp32 set is the four direct repo links`() {
        val files = MoxhiModelFiles.FP32
        assertEquals(4, files.size)
        assertEquals(
            listOf("config.json", "tokenizer.json", "encoder_model.onnx", "decoder_model_merged.onnx"),
            files.map { it.fileName },
        )
        for (file in files) {
            assertTrue(file.url.startsWith(MoxhiModelFiles.BASE_URL))
            assertTrue(file.url.endsWith("/" + file.path))
        }
        // Following the repo means the branch link, never a pinned commit.
        assertTrue(MoxhiModelFiles.BASE_URL.contains("/resolve/main/"))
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
