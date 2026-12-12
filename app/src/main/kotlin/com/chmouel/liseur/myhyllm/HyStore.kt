package com.chmouel.liseur.myhyllm

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Owns the downloaded Hy-MT3 model in `noBackupFilesDir`, so a 1.35 GB file
 * never enters a device backup. The download lands in `staging/` and only
 * replaces the live copy once every byte arrived and matched the pinned
 * SHA-256, so an interrupted download keeps the previous model intact.
 * The engine itself is the bundled llama-bro library; nothing executable
 * is downloaded, because Android forbids apps to run files they wrote.
 */
internal class HyStore(context: Context) {
    private val root = File(context.applicationContext.noBackupFilesDir, "myhyllm")
    private val staging = File(root, "staging")

    /** The downloaded model file, or a not-yet-present path. */
    val modelFile = File(root, HyFiles.MODEL_FILE_NAME)

    private fun modelVersionFile() = File(root, HyFiles.MODEL_FILE_NAME + ".meta")

    fun isModelReady(): Boolean =
        modelFile.isFile && modelFile.length() == HyFiles.MODEL_SIZE &&
            modelVersionFile().readVersionOrNull() != null

    /** What the model file was when it arrived; null until it is whole. */
    fun modelVersion(): HyDownloadedVersion? = modelVersionFile().readVersionOrNull()

    fun deleteAll() {
        root.deleteRecursively()
    }

    suspend fun ensureModel(
        client: OkHttpClient,
        onProgress: (done: Long, total: Long) -> Unit,
    ) {
        if (isModelReady()) return
        staging.mkdirs()
        val tmp = File(staging, HyFiles.MODEL_FILE_NAME)
        download(client, HyFiles.MODEL_URL, tmp, HyFiles.MODEL_SHA256, onProgress)
        if (modelFile.isFile) modelFile.delete()
        check(tmp.renameTo(modelFile)) { "could not move the model into place" }
        modelVersionFile().writeText(
            HyDownloadedVersion(etag = null, size = HyFiles.MODEL_SIZE, sha256 = HyFiles.MODEL_SHA256).encode(),
        )
    }

    private suspend fun download(
        client: OkHttpClient,
        url: String,
        into: File,
        expectedSha: String,
        onProgress: (done: Long, total: Long) -> Unit,
    ) {
        into.delete()
        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "download failed: ${response.code}" }
            val total = response.body.contentLength().takeIf { it > 0 } ?: -1L
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            FileOutputStream(into).use { sink ->
                response.body.byteStream().use { source ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        sink.write(buffer, 0, read)
                        written += read
                        onProgress(written, total)
                    }
                }
            }
            check(total < 0 || written == total) { "truncated download" }
            val got = digest.digest().joinToString("") { "%02x".format(it) }
            check(got.equals(expectedSha, ignoreCase = true)) { "checksum mismatch" }
        }
    }

    private fun File.readVersionOrNull(): HyDownloadedVersion? =
        if (isFile) HyDownloadedVersion.parse(runCatching { readText() }.getOrNull() ?: return null) else null
}
