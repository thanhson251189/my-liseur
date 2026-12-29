package com.chmouel.liseur.myupdate

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.chmouel.liseur.BuildConfig
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/** What the update dialog is showing, and what the Settings row summarizes. */
internal sealed interface MyUpdateState {
    /** Nothing to say (also the resting state after a silent automatic check). */
    data object Idle : MyUpdateState

    data object Checking : MyUpdateState

    data object UpToDate : MyUpdateState

    /** A newer fork release exists. [asset] is null when it carries no APK for this flavor. */
    data class Available(val release: MyRelease, val asset: MyReleaseAsset?) : MyUpdateState

    /** [percent] is 0..100, or -1 while the server reports no length. */
    data class Downloading(val percent: Int, val totalBytes: Long) : MyUpdateState

    /** The APK is downloaded and verified; installing hands over to Android. */
    data object ReadyToInstall : MyUpdateState

    data class Failed(val kind: FailureKind) : MyUpdateState

    enum class FailureKind { CHECK, DOWNLOAD, VERIFY, INSTALL }
}

/**
 * Everything about asking this fork's GitHub releases for a newer build,
 * downloading its APK and handing it to the system installer. One instance
 * per process (see [get]): the settings row, the startup check and the
 * dialog all read and drive the same state.
 *
 * Only this fork's own release builds take part. A Play Store or F-Droid
 * copy carries a different signature, so Android would refuse the fork APK
 * over it anyway — and a debug or `.dev` build failing that refusal in a
 * dialog helps nobody. [enabled] keeps every entry point quiet there.
 */
internal class MyUpdateController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = MyUpdatePreferences(appContext)
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<MyUpdateState>(MyUpdateState.Idle)
    val state: StateFlow<MyUpdateState> = _state.asStateFlow()

    private val _dialogVisible = MutableStateFlow(false)
    val dialogVisible: StateFlow<Boolean> = _dialogVisible.asStateFlow()

    private val _canInstall = MutableStateFlow(canRequestInstalls())
    val canInstall: StateFlow<Boolean> = _canInstall.asStateFlow()

    /** The fuss-free view settings code reads: the check mode and its timestamps. */
    val preferences: MyUpdatePreferences get() = prefs

    /** This build as a fork version (`0.37.0-fork.2`), for display and comparing. */
    val currentVersion: MyForkVersion? =
        MyForkVersion.installed(BuildConfig.VERSION_NAME, BuildConfig.FORK_BUILD)

    val currentLabel: String get() = currentVersion?.label ?: BuildConfig.VERSION_NAME

    private var latestRelease: MyRelease? = null
    @Volatile
    private var checkJob: Job? = null
    @Volatile
    private var downloadJob: Job? = null

    @Volatile
    private var downloadCall: Call? = null

    @Volatile
    private var userCancelled = false

    @Volatile
    private var lastSessionCheckAt: Long = 0L

    /** True only in this fork's signed release builds of the real package. */
    val enabled: Boolean
        get() = BuildConfig.APPLICATION_ID == BASE_APPLICATION_ID && !BuildConfig.DEBUG

    /** The file the verified APK waits in, inside the cache the FileProvider exposes. */
    fun updateFile(): File = File(File(appContext.cacheDir, FOLDER), FILE_NAME)

    /**
     * App-start hook: restores a verified pending APK if present, then triggers
     * an automatic release check according to the selected [MyUpdateCheckMode].
     */
    fun onAppStart() {
        if (!enabled) return
        if (_state.value is MyUpdateState.Idle) {
            val file = updateFile()
            val pendingTag = prefs.pendingTag
            val pendingVersion = pendingTag?.let(MyForkVersion::parseTag)
            val current = currentVersion
            if (file.isFile && pendingVersion != null && current != null && pendingVersion > current) {
                // Reserve the state before hashing so an early resume check cannot race us.
                _state.value = MyUpdateState.Checking
                scope.launch {
                    val expectedSha = prefs.pendingSha256
                    val valid = expectedSha != null &&
                        runCatching { sha256Of(file).equals(expectedSha, ignoreCase = true) }.getOrDefault(false)
                    if (valid) {
                        var openedAfterPermission = false
                        if (_state.value is MyUpdateState.Checking || _state.value is MyUpdateState.Idle) {
                            _state.value = MyUpdateState.ReadyToInstall
                            if (prefs.awaitingInstallPermission && canRequestInstalls()) {
                                prefs.awaitingInstallPermission = false
                                _dialogVisible.value = true
                                openedAfterPermission = true
                            }
                        }
                        if (!openedAfterPermission) {
                            maybeAutoCheck(fromResume = false)
                        }
                    } else {
                        clearPendingFile()
                        if (_state.value is MyUpdateState.Checking || _state.value is MyUpdateState.Idle) {
                            _state.value = MyUpdateState.Idle
                        }
                        maybeAutoCheck(fromResume = false)
                    }
                }
                return
            } else if (file.isFile || pendingTag != null) {
                scope.launch { clearPendingFile() }
            }
        }
        maybeAutoCheck(fromResume = false)
    }

    fun onAppResume() {
        refreshCanInstall()
        maybeAutoCheck(fromResume = true)
    }

    private fun maybeAutoCheck(fromResume: Boolean) {
        if (!enabled) return
        if (_dialogVisible.value) return
        if (checkJob?.isActive == true) return
        val currentState = _state.value
        if (currentState is MyUpdateState.Checking ||
            currentState is MyUpdateState.Downloading ||
            (currentState is MyUpdateState.ReadyToInstall && latestRelease?.tag == prefs.pendingTag)
        ) {
            return
        }
        val now = System.currentTimeMillis()
        if (!shouldAutoCheck(
                mode = prefs.checkMode.value,
                nowMs = now,
                lastPersistedCheckAt = prefs.lastCheckAt,
                lastSessionCheckAt = lastSessionCheckAt,
                fromResume = fromResume,
                dayMs = DAY_MS,
                resumeCooldownMs = RESUME_COOLDOWN_MS,
            )
        ) {
            return
        }
        val launched = scope.launch(start = CoroutineStart.LAZY) { runCheck(manual = false) }
        checkJob = launched
        launched.start()
    }

    /** The Settings row: show the dialog; check right away unless an update is already known. */
    fun checkNow() {
        if (!enabled) return
        _dialogVisible.value = true
        val current = _state.value
        if (current is MyUpdateState.Available ||
            current is MyUpdateState.Checking ||
            current is MyUpdateState.Downloading ||
            (current is MyUpdateState.ReadyToInstall &&
                updateFile().isFile &&
                latestRelease?.tag == prefs.pendingTag)
        ) {
            return
        }
        val previous = checkJob
        checkJob = null
        previous?.cancel()
        val launched = scope.launch(start = CoroutineStart.LAZY) { runCheck(manual = true) }
        checkJob = launched
        launched.start()
    }

    private suspend fun runCheck(manual: Boolean) {
        val myJob = currentCoroutineContext()[Job]
        val priorState = _state.value
        if (priorState !is MyUpdateState.ReadyToInstall && (manual || priorState !is MyUpdateState.Available)) {
            _state.value = MyUpdateState.Checking
        }
        try {
            val release = fetchLatestRelease()
                ?: throw IOException("Unparsable release reply")
            if (checkJob !== myJob) return
            val finishedAt = System.currentTimeMillis()
            prefs.lastCheckAt = finishedAt
            lastSessionCheckAt = finishedAt
            val current = currentVersion
            if (current == null || release.version <= current) {
                _state.value = if (manual) MyUpdateState.UpToDate else MyUpdateState.Idle
                return
            }
            latestRelease = release
            val asset = release.assetFor(BuildConfig.FLAVOR)
            val file = updateFile()
            val pendingSha = prefs.pendingSha256
            val pendingVersion = prefs.pendingTag?.let(MyForkVersion::parseTag)
            val expected = asset?.sha256?.takeIf { it.isNotEmpty() }
            // The APK left on disk is re-hashed, never trusted by its file name: a pending file
            // with no recorded hash, a changed digest or different bytes is discarded.
            val ready = file.isFile && prefs.pendingTag == release.tag && pendingSha != null &&
                // A release without a GitHub digest cannot be verified; downloadTo refuses one too.
                expected != null && pendingSha.equals(expected, ignoreCase = true) &&
                runCatching { sha256Of(file).equals(pendingSha, ignoreCase = true) }.getOrDefault(false)
            when (
                resolvePendingCheckAction(
                    ready = ready,
                    pendingTag = prefs.pendingTag,
                    pendingVersion = pendingVersion,
                    releaseTag = release.tag,
                    releaseVersion = release.version,
                    fileExists = file.isFile,
                    wasReady = priorState is MyUpdateState.ReadyToInstall,
                )
            ) {
                PendingCheckAction.KEEP_READY -> _state.value = MyUpdateState.ReadyToInstall
                PendingCheckAction.CLEAR_AND_OFFER -> {
                    clearPendingFile()
                    _state.value = MyUpdateState.Available(release, asset)
                }
                PendingCheckAction.OFFER -> _state.value = MyUpdateState.Available(release, asset)
            }
            // Automatic checks stay silent: the Settings row shows the result and
            // opens the dialog when the reader taps it. Only manual checks show it.
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (checkJob !== myJob) return
            val finishedAt = System.currentTimeMillis()
            prefs.lastCheckAt = finishedAt
            lastSessionCheckAt = finishedAt
            _state.value = when {
                priorState is MyUpdateState.ReadyToInstall -> priorState
                manual -> MyUpdateState.Failed(MyUpdateState.FailureKind.CHECK)
                priorState is MyUpdateState.Available -> priorState
                else -> MyUpdateState.Idle
            }
        }
    }

    /** Blocking GET of the newest-release reply, parsed; throws on any trouble. */
    private suspend fun fetchLatestRelease(): MyRelease? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LiseurFork/${BuildConfig.VERSION_NAME}")
            .build()
        val call = client.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body.string()
                MyReleaseParser.parse(body)
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    /** Downloads the available APK, verifies it, and leaves it ready to install. */
    fun download() {
        val available = _state.value as? MyUpdateState.Available ?: return
        val asset = available.asset ?: return
        _dialogVisible.value = true
        userCancelled = false
        downloadCall?.cancel()
        val previous = downloadJob
        downloadJob = null
        previous?.cancel()
        val launched = scope.launch(start = CoroutineStart.LAZY) {
            val myJob = currentCoroutineContext()[Job]
            _state.value = MyUpdateState.Downloading(percent = 0, totalBytes = asset.sizeBytes)
            try {
                val actualSha256 = downloadTo(asset, myJob)
                if (downloadJob !== myJob) return@launch
                prefs.pendingTag = available.release.tag
                prefs.pendingSha256 = actualSha256
                prefs.pendingPageUrl = available.release.pageUrl.takeIf { it.isNotEmpty() }
                _dialogVisible.value = true
                _state.value = MyUpdateState.ReadyToInstall
            } catch (cancelled: CancellationException) {
                if (downloadJob === myJob) {
                    _state.value = available
                }
                throw cancelled
            } catch (_: VerifyMismatch) {
                if (downloadJob === myJob) {
                    _state.value = MyUpdateState.Failed(MyUpdateState.FailureKind.VERIFY)
                }
            } catch (_: IOException) {
                if (downloadJob === myJob) {
                    _state.value =
                        if (userCancelled) available
                        else MyUpdateState.Failed(MyUpdateState.FailureKind.DOWNLOAD)
                }
            } catch (_: Exception) {
                if (downloadJob === myJob) {
                    _state.value = MyUpdateState.Failed(MyUpdateState.FailureKind.DOWNLOAD)
                }
            }
        }
        downloadJob = launched
        launched.start()
    }

    fun cancelDownload() {
        userCancelled = true
        val active = downloadJob
        downloadJob = null
        downloadCall?.cancel()
        active?.cancel()
        val release = latestRelease
        _state.value = if (release != null) {
            MyUpdateState.Available(release, release.assetFor(BuildConfig.FLAVOR))
        } else {
            MyUpdateState.Idle
        }
    }

    private suspend fun downloadTo(asset: MyReleaseAsset, ownerJob: Job?): String =
        withContext(Dispatchers.IO) {
            if (!asset.url.startsWith("https://", ignoreCase = true)) {
                throw IOException("Unsupported update URL scheme")
            }
            val target = updateFile()
            target.parentFile?.mkdirs()
            val part = File(target.parentFile, "liseur-update-${System.nanoTime()}.part")
            val call = client.newCall(Request.Builder().url(asset.url).build())
            downloadCall = call
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code} for ${asset.name}")
                    }
                    val body = response.body
                    val total = body.contentLength().takeIf { it > 0L } ?: asset.sizeBytes
                    val digest = MessageDigest.getInstance("SHA-256")
                    var written = 0L
                    part.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                digest.update(buffer, 0, read)
                                out.write(buffer, 0, read)
                                written += read
                                val percent =
                                    if (total > 0L) (written * 100 / total).toInt().coerceIn(0, 100) else -1
                                if (downloadJob === ownerJob) {
                                    _state.value = MyUpdateState.Downloading(percent, total)
                                }
                            }
                        }
                    }
                    if (asset.sizeBytes > 0L && written != asset.sizeBytes) {
                        throw IOException("Truncated download of ${asset.name}")
                    }
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    val expected = asset.sha256
                    // Every fork release carries a GitHub SHA-256 digest; no digest means the
                    // APK cannot be verified, so it is refused rather than installed blind.
                    if (expected == null || !actual.equals(expected, ignoreCase = true)) {
                        throw VerifyMismatch()
                    }
                    currentCoroutineContext().ensureActive()
                    replaceFile(part, target)
                    actual
                }
            } catch (cancelled: CancellationException) {
                part.delete()
                throw cancelled
            } catch (failure: IOException) {
                part.delete()
                throw failure
            } finally {
                cancelHandle?.dispose()
                if (downloadCall === call) downloadCall = null
                if (part.exists()) part.delete()
            }
        }

    private fun replaceFile(source: File, target: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return
        }
        if (target.exists()) target.delete()
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun clearPendingFile() {
        updateFile().takeIf { it.isFile }?.delete()
        prefs.pendingTag = null
        prefs.pendingSha256 = null
        prefs.pendingPageUrl = null
        prefs.awaitingInstallPermission = false
    }

    /** Retries whatever the dialog last failed at: a check, download, or install. */
    fun retry() {
        when (val state = _state.value) {
            is MyUpdateState.Failed -> when (state.kind) {
                MyUpdateState.FailureKind.CHECK -> checkNow()
                MyUpdateState.FailureKind.INSTALL -> {
                    _state.value = MyUpdateState.ReadyToInstall
                    install()
                }
                MyUpdateState.FailureKind.DOWNLOAD,
                MyUpdateState.FailureKind.VERIFY,
                -> {
                    val release = latestRelease
                    if (release != null) {
                        _state.value =
                            MyUpdateState.Available(release, release.assetFor(BuildConfig.FLAVOR))
                        download()
                    } else {
                        checkNow()
                    }
                }
            }

            else -> Unit
        }
    }

    /**
     * Hands the verified APK to Android. Without the per-app install
     * permission Android's own settings page opens instead; the dialog
     * picks the action up again when the reader returns.
     */
    fun install() {
        val file = updateFile()
        if (!file.isFile) {
            prefs.pendingTag = null
            prefs.pendingSha256 = null
            prefs.pendingPageUrl = null
            val release = latestRelease
            _state.value = if (release != null) {
                MyUpdateState.Available(release, release.assetFor(BuildConfig.FLAVOR))
            } else {
                MyUpdateState.Failed(MyUpdateState.FailureKind.DOWNLOAD)
            }
            return
        }
        if (!canRequestInstalls()) {
            prefs.awaitingInstallPermission = true
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { appContext.startActivity(intent) }
                .onFailure {
                    prefs.awaitingInstallPermission = false
                    Log.w(TAG, "Unable to open install-permission settings", it)
                    _state.value = MyUpdateState.Failed(MyUpdateState.FailureKind.INSTALL)
                }
            return
        }
        prefs.awaitingInstallPermission = false
        val intent = runCatching {
            val uri = FileProvider.getUriForFile(
                appContext, "${appContext.packageName}.myupdate", file,
            )
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, APK_MIME_TYPE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.getOrElse {
            Log.w(TAG, "Unable to build package installer intent", it)
            _state.value = MyUpdateState.Failed(MyUpdateState.FailureKind.INSTALL)
            return
        }
        runCatching { appContext.startActivity(intent) }
            .onSuccess {
                _dialogVisible.value = false
            }
            .onFailure {
                Log.w(TAG, "Unable to launch package installer", it)
                _state.value = MyUpdateState.Failed(MyUpdateState.FailureKind.INSTALL)
            }
    }

    fun refreshCanInstall() {
        val allowed = canRequestInstalls()
        _canInstall.value = allowed
        // Consume the awaiting flag only once the verified APK is Ready: a cold start may
        // still be hashing it, and clearing the flag here would lose the reopen after the
        // user comes back from granting the install permission.
        if (allowed && prefs.awaitingInstallPermission && _state.value is MyUpdateState.ReadyToInstall) {
            prefs.awaitingInstallPermission = false
            _dialogVisible.value = true
        }
    }

    private fun canRequestInstalls(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            appContext.packageManager.canRequestPackageInstalls()

    /** Opens the release page in the reader's browser, for the manual route. */
    fun openReleasePage() {
        val url = latestRelease?.pageUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: prefs.pendingPageUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(intent) }
            .onFailure { Log.w(TAG, "No browser available for release page", it) }
    }

    /**
     * Closes the dialog. An available update stays in the state so the
     * Settings row keeps showing it; a running download or verified ready
     * APK stays intact in the background.
     */
    fun dismiss() {
        _dialogVisible.value = false
        when (_state.value) {
            is MyUpdateState.Checking -> {
                val active = checkJob
                checkJob = null
                active?.cancel()
                _state.value = MyUpdateState.Idle
            }
            is MyUpdateState.Available,
            is MyUpdateState.Downloading,
            is MyUpdateState.ReadyToInstall,
            -> Unit
            else -> _state.value = MyUpdateState.Idle
        }
    }

    private class VerifyMismatch : IOException("Checksum mismatch")

    companion object {
        private const val TAG = "MyUpdate"
        private const val BASE_APPLICATION_ID = "com.chmouel.liseur.fork"
        private const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/thanhson251189/my-liseur/releases/latest"
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val RESUME_COOLDOWN_MS = 60L * 1000
        private const val FOLDER = "myupdate"
        private const val FILE_NAME = "liseur-update.apk"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

        @Volatile
        private var instance: MyUpdateController? = null

        fun get(context: Context): MyUpdateController =
            instance ?: synchronized(this) {
                instance ?: MyUpdateController(context).also { instance = it }
            }
    }
}

internal enum class PendingCheckAction {
    KEEP_READY,
    CLEAR_AND_OFFER,
    OFFER,
}

internal fun resolvePendingCheckAction(
    ready: Boolean,
    pendingTag: String?,
    pendingVersion: MyForkVersion?,
    releaseTag: String,
    releaseVersion: MyForkVersion,
    fileExists: Boolean,
    wasReady: Boolean,
): PendingCheckAction = when {
    ready -> PendingCheckAction.KEEP_READY
    fileExists && (pendingTag == releaseTag || (pendingVersion != null && releaseVersion > pendingVersion)) ->
        PendingCheckAction.CLEAR_AND_OFFER
    fileExists && wasReady && pendingVersion != null && releaseVersion <= pendingVersion ->
        PendingCheckAction.KEEP_READY
    else -> PendingCheckAction.OFFER
}
