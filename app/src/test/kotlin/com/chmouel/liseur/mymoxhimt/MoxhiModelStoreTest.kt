package com.chmouel.liseur.mymoxhimt

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MoxhiModelStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `resumes partial staged file via HTTP Range and cleans staging on success`() = runBlocking {
        val fullPayload = "0123456789abcdef-resumed-payload".encodeToByteArray()
        val split = 10
        val fileSpec = modelFile("encoder.onnx", fullPayload)
        val moxhiRoot = temp.newFolder("mymoxhimt")
        val staging = File(moxhiRoot, "${MoxhiModelSet.MOXHI60.folder}/staging").apply { mkdirs() }
        File(staging, "encoder.onnx").writeBytes(fullPayload.copyOfRange(0, split))

        val server = MockWebServer()
        server.enqueue(
            MockResponse(
                code = 206,
                headers = Headers.headersOf("Content-Range", "bytes $split-${fullPayload.size - 1}/${fullPayload.size}"),
                body = String(fullPayload.copyOfRange(split, fullPayload.size)),
            ),
        )
        server.start()
        try {
            val store = MoxhiModelStore(
                moxhiRoot = moxhiRoot,
                set = MoxhiModelSet.MOXHI60,
                client = routedClient(server),
                files = listOf(fileSpec),
            )
            store.downloadMissing()

            val recorded = server.takeRequest()
            assertEquals("bytes=$split-", recorded.headers["Range"])
            assertTrue(store.isDownloaded())
            assertEquals(String(fullPayload), store.file(fileSpec).readText())
            assertFalse(staging.exists())
        } finally {
            server.close()
        }
    }

    @Test
    fun `reuses completed staged file when retrying after another file fails`() = runBlocking {
        val firstPayload = "first-file-whole-content".encodeToByteArray()
        val secondPayload = "second-file-whole-content".encodeToByteArray()
        val firstFile = modelFile("config.json", firstPayload)
        val secondFile = modelFile("tokenizer.json", secondPayload)
        val moxhiRoot = temp.newFolder("mymoxhimt")

        val server = MockWebServer()
        // First run: first file succeeds; second file fails all 3 attempts with HTTP 500.
        server.enqueue(MockResponse(body = String(firstPayload)))
        repeat(3) { server.enqueue(MockResponse(code = 500)) }
        // Second run: first file must be reused from staging; only second file is requested.
        server.enqueue(MockResponse(body = String(secondPayload)))
        server.start()
        try {
            val store = MoxhiModelStore(
                moxhiRoot = moxhiRoot,
                set = MoxhiModelSet.MOXHI60,
                client = routedClient(server),
                files = listOf(firstFile, secondFile),
            )
            val failed = runCatching { store.downloadMissing() }.exceptionOrNull()
            assertTrue(failed != null)
            assertFalse(store.isDownloaded())
            assertEquals(4, server.requestCount)

            store.downloadMissing()
            assertEquals(5, server.requestCount)
            val requests = List(5) { server.takeRequest() }
            assertTrue(requests.last().url.encodedPath.endsWith("/tokenizer.json"))
            assertTrue(store.isDownloaded())
        } finally {
            server.close()
        }
    }

    @Test
    fun `deletes corrupted staged file on SHA mismatch and retries cleanly from byte 0`() = runBlocking {
        val goodPayload = "verified-model-bytes-payload".encodeToByteArray()
        val fileSpec = modelFile("decoder.onnx", goodPayload)
        val moxhiRoot = temp.newFolder("mymoxhimt")
        val staging = File(moxhiRoot, "${MoxhiModelSet.MOXHI60.folder}/staging").apply { mkdirs() }
        // Same length as goodPayload, wrong bytes -> completes via 206, fails SHA, deletes and retries from 0.
        val corruptPrefix = "corrupted-prefix".encodeToByteArray()
        File(staging, "decoder.onnx").writeBytes(corruptPrefix)

        val server = MockWebServer()
        server.enqueue(
            MockResponse(
                code = 206,
                headers = Headers.headersOf(
                    "Content-Range",
                    "bytes ${corruptPrefix.size}-${goodPayload.size - 1}/${goodPayload.size}",
                ),
                body = String(goodPayload.copyOfRange(corruptPrefix.size, goodPayload.size)),
            ),
        )
        server.enqueue(MockResponse(body = String(goodPayload)))
        server.start()
        try {
            val store = MoxhiModelStore(
                moxhiRoot = moxhiRoot,
                set = MoxhiModelSet.MOXHI60,
                client = routedClient(server),
                files = listOf(fileSpec),
            )
            store.downloadMissing()

            val firstReq = server.takeRequest()
            val secondReq = server.takeRequest()
            assertEquals("bytes=${corruptPrefix.size}-", firstReq.headers["Range"])
            assertEquals(null, secondReq.headers["Range"])
            assertTrue(store.isDownloaded())
            assertEquals(String(goodPayload), store.file(fileSpec).readText())
        } finally {
            server.close()
        }
    }

    @Test
    fun `clearStaging removes partial staged files without touching installed files`() {
        val moxhiRoot = temp.newFolder("mymoxhimt")
        val payload = "installed-content".encodeToByteArray()
        val fileSpec = modelFile("config.json", payload)
        val store = MoxhiModelStore(
            moxhiRoot = moxhiRoot,
            set = MoxhiModelSet.MOXHI60,
            client = OkHttpClient(),
            files = listOf(fileSpec),
        )
        val installed = store.file(fileSpec).apply {
            parentFile?.mkdirs()
            writeBytes(payload)
        }
        File(installed.parentFile, "${fileSpec.fileName}.meta")
            .writeText(MoxhiDownloadedVersion(payload.size.toLong(), fileSpec.sha256).encode())
        val stagedPartial = File(installed.parentFile, "staging/encoder.onnx").apply {
            parentFile?.mkdirs()
            writeText("partial")
        }

        store.clearStaging()

        assertFalse(stagedPartial.parentFile?.exists() ?: false)
        assertTrue(store.isDownloaded())
    }

    @Test
    fun `downloadMissing cleans orphan bak and meta part files and replaces existing model cleanly`() = runBlocking {
        val moxhiRoot = temp.newFolder("mymoxhimt")
        val modelDir = File(moxhiRoot, MoxhiModelSet.MOXHI60.folder).apply { mkdirs() }
        val orphanBak = File(modelDir, "encoder_model_quantized.onnx.bak").apply { writeText("stale bak") }
        val orphanMetaBak = File(modelDir, "encoder_model_quantized.onnx.meta.bak").apply { writeText("stale meta bak") }
        val orphanMetaPart = File(modelDir, "encoder_model_quantized.onnx.meta.part").apply { writeText("stale part") }

        val oldPayload = "old-model-bytes".encodeToByteArray()
        val newPayload = "new-pinned-model-bytes".encodeToByteArray()
        val fileSpec = modelFile("encoder_model_quantized.onnx", newPayload)

        File(modelDir, fileSpec.fileName).writeBytes(oldPayload)
        File(modelDir, "${fileSpec.fileName}.meta")
            .writeText(MoxhiDownloadedVersion(oldPayload.size.toLong(), "oldsha").encode())

        val server = MockWebServer()
        server.enqueue(MockResponse(body = String(newPayload)))
        server.start()
        try {
            val store = MoxhiModelStore(
                moxhiRoot = moxhiRoot,
                set = MoxhiModelSet.MOXHI60,
                client = routedClient(server),
                files = listOf(fileSpec),
            )
            store.downloadMissing()

            assertFalse(orphanBak.exists())
            assertFalse(orphanMetaBak.exists())
            assertFalse(orphanMetaPart.exists())
            assertFalse(File(modelDir, "${fileSpec.fileName}.bak").exists())
            assertFalse(File(modelDir, "${fileSpec.fileName}.meta.bak").exists())
            assertFalse(File(modelDir, "${fileSpec.fileName}.meta.part").exists())
            assertTrue(store.isDownloaded())
            assertEquals(String(newPayload), store.file(fileSpec).readText())
        } finally {
            server.close()
        }
    }

    @Test
    fun `downloadMissing removes stale decoder files only after replacement succeeds`() = runBlocking {
        val root = temp.newFolder("zh-en")
        val oldDecoder = File(root, "decoder_model_quantized.onnx").apply { writeText("old-int8-decoder") }
        val oldDecoderMeta = File(root, "decoder_model_quantized.onnx.meta").apply { writeText("size=16\nsha256=old\n") }

        val newPayload = "new-fp16-decoder-bytes".encodeToByteArray()
        val newDecoderSpec = modelFile("onnx/decoder_model_fp16.onnx", newPayload)

        val server = MockWebServer()
        server.enqueue(MockResponse(body = String(newPayload)))
        server.start()
        try {
            val store = MoxhiModelStore(
                root = root,
                repo = MoxhiModelSet.MOXHI60.repo,
                files = listOf(newDecoderSpec),
                client = routedClient(server),
            )
            store.downloadMissing()

            assertTrue(store.isDownloaded())
            assertEquals(String(newPayload), store.file(newDecoderSpec).readText())
            assertFalse(oldDecoder.exists())
            assertFalse(oldDecoderMeta.exists())
        } finally {
            server.close()
        }
    }

    private fun routedClient(server: MockWebServer): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val original = chain.request()
            val targetUrl = server.url(original.url.encodedPath)
            chain.proceed(original.newBuilder().url(targetUrl).build())
        }
        .build()

    private fun modelFile(path: String, payload: ByteArray): MoxhiModelFile {
        val digest = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        return MoxhiModelFile(
            repo = MoxhiModelSet.MOXHI60.repo,
            revision = MoxhiModelSet.MOXHI60.revision,
            path = path,
            sha256 = digest,
            size = payload.size.toLong(),
        )
    }
}
