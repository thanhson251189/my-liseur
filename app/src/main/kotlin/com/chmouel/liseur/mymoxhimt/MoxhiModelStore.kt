package com.chmouel.liseur.mymoxhimt

import android.content.Context
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
 * every file arrived whole and matched its pin, so an interrupted update
 * keeps the previous model set intact and usable.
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

    /**
     * Whether this phone holds exactly the pinned file: the record written
     * when it was fetched names the expected digest, and the bytes there
     * now are the expected length. A truncated, rotated or pre-pinning
     * copy reads as missing and gets fetched again.
     */
    fun isDownloaded(modelFile: MoxhiModelFile): Boolean {
        val file = file(modelFile)
        return file.isFile && modelFile.isWhole(storedVersion(modelFile), file.length())
    }

    fun isDownloaded(): Boolean = files.all(::isDownloaded)

    fun downloadedBytes(): Long = files.sumOf { file(it).length() }

    fun deleteAll() {
        root.deleteRecursively()
    }

    /**
     * Whether the repo's `main` has moved past the commit these files are
     * pinned to, or null when it cannot be asked. Only this fork's pin
     * runs: a newer model reaches phones through a code change that re-ran
     * the author's sample sentence against it. Files borrowed from another
     * set are not asked about, since that set reports them itself.
     */
    suspend fun repoDrift(): Boolean? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(MoxhiUpdates.treeUrl(set.repo)).build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val source = response.body.source()
                // A list larger than the cap is not read; guessing from it is worse than saying nothing.
                if (source.request(TREE_BYTES + 1L)) return@use null
                MoxhiUpdates.drifted(source.buffer.readUtf8(), files.filter { it.repo == set.repo })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Whether [modelFile] must be fetched again: not on disk, or no longer
     * the pinned bytes. The repo is never asked, so this is cheap and
     * works with no connection.
     */
    fun needsDownload(modelFile: MoxhiModelFile): Boolean = !isDownloaded(modelFile)

    /**
     * Fetches every file the phone does not already hold as the pinned
     * bytes, reporting [onProgress] with the bytes of the file in flight.
     * Throws [MoxhiChecksumMismatch] when a file will not match its pin,
     * or [IOException] (or [CancellationException]) for anything else,
     * without touching the files already on disk.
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
                val missing = files.filter(::needsDownload)
                val totalMissing = missing.sumOf { it.size }.takeIf { it > 0L } ?: -1L
                var completedBytes = 0L
                for (modelFile in missing) {
                    currentCoroutineContext().ensureActive()
                    val version = downloadTo(modelFile, File(staging, modelFile.fileName)) { file, fileBytes, _ ->
                        val reportTotal = if (totalMissing > 0L) totalMissing else file.size
                        onProgress(file, completedBytes + fileBytes, reportTotal)
                    }
                    completedBytes += modelFile.size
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
            } catch (mismatch: MoxhiChecksumMismatch) {
                // The repo did not give back the bytes this fork verified:
                // said plainly, since "check your connection" would mislead.
                throw mismatch
            } catch (_: IOException) {
                throw IOException("Downloading ${set.repo} failed")
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    /**
     * [modelFile] in [target], its digest taken as the bytes arrive. A
     * transfer whose length or digest does not match the pin is deleted and
     * tried once more — a bad CDN edge is likelier than a changed repo —
     * and only then reported, so unverified bytes never reach a model run.
     */
    private suspend fun downloadTo(
        modelFile: MoxhiModelFile,
        target: File,
        onProgress: (MoxhiModelFile, Long, Long) -> Unit,
    ): MoxhiDownloadedVersion {
        var failure: IOException? = null
        for (attempt in 1..2) {
            try {
                return verify(modelFile, fetch(modelFile, target, onProgress))
            } catch (e: IOException) {
                target.delete()
                if (e is MoxhiChecksumMismatch || attempt == 2) failure = e
            }
        }
        throw failure ?: IOException("Downloading ${modelFile.path} failed")
    }

    private suspend fun fetch(
        modelFile: MoxhiModelFile,
        target: File,
        onProgress: (MoxhiModelFile, Long, Long) -> Unit,
    ): MoxhiDownloadedVersion {
        val request = Request.Builder().url(modelFile.url).build()
        val call = client.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} for ${modelFile.path}")
                val body = response.body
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
                return MoxhiDownloadedVersion(size = written, sha256 = digest.digest().joinToString("") { "%02x".format(it) })
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun verify(modelFile: MoxhiModelFile, version: MoxhiDownloadedVersion): MoxhiDownloadedVersion {
        if (version.sha256 != modelFile.sha256 || version.size != modelFile.size) throw MoxhiChecksumMismatch(modelFile)
        return version
    }

    companion object {
        // A repo's file list is a few kilobytes; more than this is not it.
        private const val TREE_BYTES = 512L * 1024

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
