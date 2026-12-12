package com.chmouel.liseur.mymoxhimt

import android.content.Context
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Owns the downloaded files of one [MoxhiModelSet], in `noBackupFilesDir`
 * so a ~87–234 MB download never enters a device backup. Nothing outside
 * this fork's folder reads or writes here yet.
 *
 * Downloads land in a staging folder and replace the old set only when
 * every file arrived whole, so an interrupted update keeps the previous
 * model set intact and usable.
 */
internal class MoxhiModelStore(
    context: Context,
    val set: MoxhiModelSet = MoxhiModelSet.MOXHI60,
    private val client: OkHttpClient = defaultClient(),
    private val files: List<MoxhiModelFile> = MoxhiModelFiles.filesFor(set),
) {
    private val moxhiRoot = File(context.applicationContext.noBackupFilesDir, "mymoxhimt")

    // A backup copy of a downloaded model would blow past backup quotas.
    private val root = File(moxhiRoot, set.folder)

    init {
        // Fork migrations, each a one-shot rename/delete of a folder this
        // fork owned under an older layout:
        // - "fp32": the original MoxhiMT-30 set, before the two-set picker.
        File(moxhiRoot, "fp32").deleteRecursively()
        // - "model": the int8 MoxhiMT-60 set before sets had own folders.
        if (set == MoxhiModelSet.MOXHI60) {
            val legacy = File(moxhiRoot, "model")
            if (legacy.isDirectory && !root.exists()) legacy.renameTo(root)
        }
    }

    fun file(modelFile: MoxhiModelFile): File = File(root, modelFile.fileName)

    private fun metaFile(modelFile: MoxhiModelFile): File =
        File(root, modelFile.fileName + ".meta")

    fun storedVersion(modelFile: MoxhiModelFile): MoxhiDownloadedVersion? {
        val meta = metaFile(modelFile)
        if (!meta.isFile) return null
        return MoxhiDownloadedVersion.parse(runCatching { meta.readText() }.getOrNull() ?: return null)
    }

    /** A present file with no readable record of its download does not count. */
    fun isDownloaded(modelFile: MoxhiModelFile): Boolean {
        val file = file(modelFile)
        return file.isFile && file.length() > 0 && storedVersion(modelFile) != null
    }

    fun isDownloaded(): Boolean = files.all(::isDownloaded)

    fun downloadedBytes(): Long = files.sumOf { file(it).length() }

    fun deleteAll() {
        root.deleteRecursively()
    }

    /** The repo's current version of [modelFile], or null when it cannot be asked. */
    suspend fun checkRemote(modelFile: MoxhiModelFile): MoxhiRemoteVersion? =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().head().url(modelFile.url).build()
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    MoxhiRemoteVersion(
                        etag = response.header("ETag"),
                        size = response.header("Content-Length")?.toLongOrNull() ?: -1L,
                    )
                }
            } catch (_: IOException) {
                null
            }
        }

    /**
     * Whether [modelFile] should be fetched again: missing, or the repo
     * has moved on since it was downloaded. When the repo cannot be
     * asked, an existing download is kept as is.
     */
    suspend fun needsDownload(modelFile: MoxhiModelFile): Boolean {
        if (!isDownloaded(modelFile)) return true
        val stored = storedVersion(modelFile) ?: return true
        val remote = checkRemote(modelFile) ?: return false
        return !stored.matches(remote)
    }

    /**
     * Fetches every file that is missing or stale, reporting
     * [onProgress] with the bytes of the file in flight. Throws
     * [IOException] (or [CancellationException]) without touching the
     * files already on disk.
     */
    suspend fun downloadMissing(
        onProgress: (modelFile: MoxhiModelFile, fileBytes: Long, fileTotal: Long) -> Unit = { _, _, _ -> },
    ) {
        withContext(Dispatchers.IO) {
            val staged = mutableListOf<Pair<MoxhiModelFile, MoxhiDownloadedVersion>>()
            val staging = File(root, "staging")
            try {
                staging.deleteRecursively()
                staging.mkdirs()
                for (modelFile in files) {
                    currentCoroutineContext().ensureActive()
                    if (!needsDownload(modelFile)) continue
                    val version = downloadTo(modelFile, File(staging, modelFile.fileName), onProgress)
                    staged.add(modelFile to version)
                }
                // Every needed file is whole on disk; only now replace the
                // old set, so the four files never mix two model versions.
                root.mkdirs()
                for ((modelFile, version) in staged) {
                    val from = File(staging, modelFile.fileName)
                    val to = file(modelFile)
                    if (to.exists() && !to.delete()) throw IOException("Cannot replace ${modelFile.path}")
                    if (!from.renameTo(to)) {
                        from.copyTo(to, overwrite = true)
                        from.delete()
                    }
                    metaFile(modelFile).writeText(version.encode())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                throw IOException("Downloading ${set.repo} failed")
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    private suspend fun downloadTo(
        modelFile: MoxhiModelFile,
        target: File,
        onProgress: (MoxhiModelFile, Long, Long) -> Unit,
    ): MoxhiDownloadedVersion {
        val request = Request.Builder().url(modelFile.url).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for ${modelFile.path}")
            val body = response.body ?: throw IOException("Empty reply for ${modelFile.path}")
            val total = body.contentLength().takeIf { it > 0L } ?: -1L
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            target.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        out.write(buffer, 0, read)
                        written += read
                        onProgress(modelFile, written, total)
                    }
                }
            }
            if (total > 0 && written != total) {
                throw IOException("Truncated download of ${modelFile.path}")
            }
            return MoxhiDownloadedVersion(
                etag = response.header("ETag"),
                size = written,
                sha256 = digest.digest().joinToString("") { "%02x".format(it) },
            )
        }
    }

    companion object {
        // Redirects stay on: the repo's /resolve/ links answer with a
        // redirect to its CDN. No secret is sent, so following it is safe.
        // No call timeout: a 116 MB file on a slow link may take a while,
        // but a stall longer than the read timeout still fails the call.
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
