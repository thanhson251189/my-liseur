package com.chmouel.liseur.mymoxhimt

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
internal class MoxhiModelStore private constructor(
    private val root: File,
    private val repo: String,
    val set: MoxhiModelSet? = null,
    private val legacyRoot: File? = null,
    private val migrateLegacyModelDir: Boolean = false,
    private val client: OkHttpClient = defaultClient(),
    private val files: List<MoxhiModelFile>,
) {
    internal constructor(
        moxhiRoot: File,
        set: MoxhiModelSet = MoxhiModelSet.MOXHI60,
        client: OkHttpClient = defaultClient(),
        files: List<MoxhiModelFile> = MoxhiModelFiles.filesFor(set),
    ) : this(
        root = File(moxhiRoot, set.folder),
        repo = set.repo,
        set = set,
        legacyRoot = moxhiRoot,
        migrateLegacyModelDir = set == MoxhiModelSet.MOXHI60,
        client = client,
        files = files,
    )

    internal constructor(
        root: File,
        repo: String,
        files: List<MoxhiModelFile>,
        client: OkHttpClient = defaultClient(),
    ) : this(
        root = root,
        repo = repo,
        set = null,
        legacyRoot = null,
        migrateLegacyModelDir = false,
        client = client,
        files = files,
    )

    constructor(
        context: Context,
        set: MoxhiModelSet = MoxhiModelSet.MOXHI60,
        client: OkHttpClient = defaultClient(),
        files: List<MoxhiModelFile> = MoxhiModelFiles.filesFor(set),
    ) : this(File(context.applicationContext.noBackupFilesDir, "mymoxhimt"), set, client, files)

    @Volatile
    private var migrated = false

    /** One-shot migration from older folder layouts; call off the main thread. */
    fun migrateLegacyFolders() {
        if (migrated) return
        migrated = true
        val legacyBase = legacyRoot ?: return
        File(legacyBase, "fp32").takeIf { it.exists() }?.deleteRecursively()
        if (migrateLegacyModelDir) {
            val legacy = File(legacyBase, "model")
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

    /** Discards incomplete staged files after an explicit user cancel. */
    fun clearStaging() {
        File(root, "staging").deleteRecursively()
    }

    /**
     * Whether the repo's `main` has moved past the commit these files are
     * pinned to, or null when it cannot be asked. Only this fork's pin
     * runs: a newer model reaches phones through a code change that re-ran
     * the author's sample sentence against it. Files borrowed from another
     * set are not asked about, since that set reports them itself.
     */
    suspend fun repoDrift(): Boolean? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(MoxhiUpdates.treeUrl(repo)).build()
        val call = client.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) return@use null
                val source = response.body.source()
                // A list larger than the cap is not read; guessing from it is worse than saying nothing.
                if (source.request(TREE_BYTES + 1L)) return@use null
                MoxhiUpdates.drifted(source.buffer.readUtf8(), files.filter { it.repo == repo })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            cancelHandle?.dispose()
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
            migrateLegacyFolders()
            root.listFiles { file ->
                file.isFile && (file.name.endsWith(".bak") || file.name.endsWith(".meta.part"))
            }?.forEach { it.delete() }
            val staged = mutableListOf<Pair<MoxhiModelFile, MoxhiDownloadedVersion>>()
            val staging = File(root, "staging")
            try {
                staging.mkdirs()
                val missing = files.filter(::needsDownload)
                val expectedNames = missing.map { it.fileName }.toSet()
                staging.listFiles()?.forEach { existing ->
                    if (existing.name !in expectedNames) existing.deleteRecursively()
                }
                val totalMissing = missing.sumOf { it.size }.takeIf { it > 0L } ?: -1L
                var completedBytes = 0L
                for (modelFile in missing) {
                    currentCoroutineContext().ensureActive()
                    val reportTotal = if (totalMissing > 0L) totalMissing else modelFile.size
                    val target = File(staging, modelFile.fileName)
                    val readyVersion = reuseVerifiedStaged(modelFile, target)
                    if (readyVersion != null) {
                        completedBytes += modelFile.size
                        onProgress(modelFile, completedBytes, reportTotal)
                        staged.add(modelFile to readyVersion)
                        continue
                    }
                    val version = downloadTo(modelFile, target) { file, fileBytes, _ ->
                        onProgress(file, completedBytes + fileBytes, reportTotal)
                    }
                    completedBytes += modelFile.size
                    staged.add(modelFile to version)
                }
                // Every needed file is whole on disk; swap with backup rollback so an
                // out-of-space failure mid-swap never leaves a half-broken model set.
                root.mkdirs()
                val backups = mutableListOf<Pair<File, File>>()
                val installedNew = mutableListOf<File>()
                try {
                    for ((modelFile, version) in staged) {
                        val from = File(staging, modelFile.fileName)
                        val to = file(modelFile)
                        val meta = metaFile(modelFile)
                        if (to.exists()) {
                            val bak = File(root, "${modelFile.fileName}.bak")
                            if (bak.exists()) bak.delete()
                            if (!to.renameTo(bak)) {
                                throw IOException("Could not back up ${modelFile.fileName}")
                            }
                            backups += bak to to
                        }
                        if (meta.exists()) {
                            val metaBak = File(root, "${modelFile.fileName}.meta.bak")
                            if (metaBak.exists()) metaBak.delete()
                            if (!meta.renameTo(metaBak)) {
                                throw IOException("Could not back up ${metaFile(modelFile).name}")
                            }
                            backups += metaBak to meta
                        }
                        if (!from.renameTo(to)) {
                            from.copyTo(to, overwrite = true)
                            from.delete()
                        }
                        installedNew += to
                        val metaPart = File(root, "${modelFile.fileName}.meta.part")
                        metaPart.writeText(version.encode())
                        if (!metaPart.renameTo(meta)) {
                            metaPart.copyTo(meta, overwrite = true)
                            metaPart.delete()
                        }
                        installedNew += meta
                    }
                    backups.forEach { (bak, _) -> bak.delete() }
                } catch (swapError: Throwable) {
                    installedNew.forEach { it.delete() }
                    backups.forEach { (bak, orig) -> bak.renameTo(orig) }
                    root.listFiles { file ->
                        file.isFile && file.name.endsWith(".meta.part")
                    }?.forEach { it.delete() }
                    throw swapError
                }
                staging.deleteRecursively()
                // Drop stale model files (e.g. a replaced quantized decoder) only after all new files are safely in place.
                val activeNames = files.flatMapTo(HashSet()) { listOf(it.fileName, "${it.fileName}.meta") }
                root.listFiles { file -> file.isFile && file.name !in activeNames }?.forEach { it.delete() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (mismatch: MoxhiChecksumMismatch) {
                // The repo did not give back the bytes this fork verified:
                // said plainly, since "check your connection" would mislead.
                throw mismatch
            } catch (e: IOException) {
                Log.w("MoxhiModelStore", "Downloading $repo failed: ${e.message}", e)
                throw IOException("Downloading $repo failed: ${e.message}", e)
            }
        }
    }

    private suspend fun reuseVerifiedStaged(modelFile: MoxhiModelFile, target: File): MoxhiDownloadedVersion? {
        if (!target.isFile) return null
        val len = target.length()
        if (len > modelFile.size) {
            target.delete()
            return null
        }
        if (len != modelFile.size) return null
        val sha = sha256Of(target)
        return if (sha == modelFile.sha256) {
            MoxhiDownloadedVersion(size = len, sha256 = sha)
        } else {
            target.delete()
            null
        }
    }

    /**
     * [modelFile] in [target], resuming via HTTP `Range` from partial staged
     * bytes when possible. Partial bytes are kept across transient network drops
     * so switching apps or brief disconnects do not restart from 0; a length or
     * digest mismatch deletes the file and retries cleanly from byte 0.
     */
    private suspend fun downloadTo(
        modelFile: MoxhiModelFile,
        target: File,
        onProgress: (MoxhiModelFile, Long, Long) -> Unit,
    ): MoxhiDownloadedVersion {
        var failure: IOException? = null
        for (attempt in 1..3) {
            try {
                return verify(modelFile, fetch(modelFile, target, onProgress))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (mismatch: MoxhiChecksumMismatch) {
                target.delete()
                failure = mismatch
            } catch (e: IOException) {
                if (target.isFile && target.length() > modelFile.size) target.delete()
                failure = e
            }
            if (attempt < 3) delay(attempt * 1_000L)
        }
        throw failure ?: IOException("Downloading ${modelFile.path} failed")
    }

    private suspend fun fetch(
        modelFile: MoxhiModelFile,
        target: File,
        onProgress: (MoxhiModelFile, Long, Long) -> Unit,
    ): MoxhiDownloadedVersion {
        val resumeFrom = target.takeIf { it.isFile }?.length()
            ?.takeIf { it in 1L until modelFile.size }
            ?: 0L
        val request = Request.Builder().url(modelFile.url).apply {
            if (resumeFrom > 0L) header("Range", "bytes=$resumeFrom-")
        }.build()
        val call = client.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        try {
            call.execute().use { response ->
                if (response.code == 416) {
                    target.delete()
                    throw IOException("Range not satisfiable for ${modelFile.path}")
                }
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} for ${modelFile.path}")
                val contentRange = response.header("Content-Range")
                val appending = resumeFrom > 0L && response.code == 206 &&
                    contentRange != null && contentRange.startsWith("bytes $resumeFrom-")
                if (resumeFrom > 0L && response.code == 206 && !appending) {
                    target.delete()
                    throw IOException("Unexpected Content-Range for ${modelFile.path}")
                }
                val body = response.body
                val bodyLength = body.contentLength().takeIf { it > 0L } ?: -1L
                val expectedTotal = when {
                    appending && bodyLength > 0L -> resumeFrom + bodyLength
                    !appending && bodyLength > 0L -> bodyLength
                    else -> modelFile.size
                }
                val digest = if (!appending) MessageDigest.getInstance("SHA-256") else null
                var written = if (appending) resumeFrom else 0L
                if (appending) onProgress(modelFile, written, expectedTotal)
                FileOutputStream(target, appending).use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            digest?.update(buffer, 0, read)
                            out.write(buffer, 0, read)
                            written += read
                            onProgress(modelFile, written, expectedTotal)
                        }
                    }
                }
                if (expectedTotal > 0L && written != expectedTotal) {
                    throw IOException("Truncated download of ${modelFile.path}")
                }
                val sha256 = digest?.digest()?.joinToString("") { "%02x".format(it) } ?: sha256Of(target)
                return MoxhiDownloadedVersion(size = written, sha256 = sha256)
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private suspend fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verify(modelFile: MoxhiModelFile, version: MoxhiDownloadedVersion): MoxhiDownloadedVersion {
        if (version.sha256 != modelFile.sha256 || version.size != modelFile.size) throw MoxhiChecksumMismatch(modelFile)
        return version
    }

    companion object {
        // A repo's file list is a few kilobytes; more than this is not it.
        private const val TREE_BYTES = 512L * 1024

        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }

        // Redirects stay on: the repo's /resolve/ links answer with a
        // redirect to its CDN. No secret is sent, so following it is safe.
        // No call timeout: a 116 MB file on a slow link may take a while,
        // but a stall longer than the read timeout still fails the call.
        fun defaultClient(): OkHttpClient = sharedClient
    }
}
