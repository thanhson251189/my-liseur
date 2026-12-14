package com.chmouel.liseur.myupdate

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.chmouel.liseur.BuildConfig
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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

    enum class FailureKind { CHECK, DOWNLOAD, VERIFY }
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
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<MyUpdateState>(MyUpdateState.Idle)
    val state: StateFlow<MyUpdateState> = _state.asStateFlow()

    private val _dialogVisible = MutableStateFlow(false)
    val dialogVisible: StateFlow<Boolean> = _dialogVisible.asStateFlow()

    private val _canInstall = MutableStateFlow(canRequestInstalls())
    val canInstall: StateFlow<Boolean> = _canInstall.asStateFlow()

    /** The fuss-free view settings code reads: switches and the dismissed tag. */
    val preferences: MyUpdatePreferences get() = prefs

    /** This build as a fork version (`0.37.0-fork.2`), for display and comparing. */
    val currentVersion: MyForkVersion? =
        MyForkVersion.installed(BuildConfig.VERSION_NAME, BuildConfig.FORK_BUILD)

    val currentLabel: String get() = currentVersion?.label ?: BuildConfig.VERSION_NAME

    private var latestRelease: MyRelease? = null
    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    @Volatile
    private var downloadCall: Call? = null

    @Volatile
    private var userCancelled = false

    /** True only in this fork's signed release builds of the real package. */
    val enabled: Boolean
        get() = BuildConfig.APPLICATION_ID == BASE_APPLICATION_ID && !BuildConfig.DEBUG

    /** The file the verified APK waits in, inside the cache the FileProvider exposes. */
    fun updateFile(): File = File(File(appContext.cacheDir, FOLDER), FILE_NAME)

    /**
     * App-start hook: check at most once a day, and only when the switch
     * allows it. A found update nobody dismissed yet opens the dialog;
     * everything else stays silent.
     */
    fun onAppStart() {
        if (!enabled) return
        if (_state.value is MyUpdateState.Idle) {
            scope.launch { updateFile().takeIf { it.isFile }?.delete() }
        }
        if (!prefs.autoCheck.value) return
        val last = prefs.lastCheckAt
        if (last > 0L && System.currentTimeMillis() - last < DAY_MS) return
        if (checkJob?.isActive == true) return
        checkJob = scope.launch { runCheck(manual = false) }
    }

    /** The Settings row: show the dialog and check right away. */
    fun checkNow() {
        if (!enabled) return
        _dialogVisible.value = true
        if (_state.value is MyUpdateState.Checking ||
            _state.value is MyUpdateState.Downloading ||
            _state.value is MyUpdateState.ReadyToInstall
        ) {
            return
        }
        checkJob?.cancel()
        checkJob = scope.launch { runCheck(manual = true) }
    }

    private suspend fun runCheck(manual: Boolean) {
        _state.value = MyUpdateState.Checking
        try {
            val release = fetchLatestRelease()
            prefs.lastCheckAt = System.currentTimeMillis()
            val current = currentVersion
            if (release == null || current == null || release.version <= current) {
                _state.value = if (manual) MyUpdateState.UpToDate else MyUpdateState.Idle
                return
            }
            latestRelease = release
            _state.value = MyUpdateState.Available(release, release.assetFor(BuildConfig.FLAVOR))
            if (manual || prefs.dismissedTag != release.tag) {
                _dialogVisible.value = true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // One attempt a day, win or lose, keeps a dead network from
            // being asked again on every single launch.
            prefs.lastCheckAt = System.currentTimeMillis()
            _state.value =
                if (manual) MyUpdateState.Failed(MyUpdateState.FailureKind.CHECK)
                else MyUpdateState.Idle
        }
    }

    /** Blocking GET of the newest-release reply, parsed; throws on any trouble. */
    private suspend fun fetchLatestRelease(): MyRelease? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LiseurFork/${BuildConfig.VERSION_NAME}")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body.string()
            MyReleaseParser.parse(body)
        }
    }

    /** Downloads the available APK, verifies it, and leaves it ready to install. */
    fun download() {
        val available = _state.value as? MyUpdateState.Available ?: return
        val asset = available.asset ?: return
        _dialogVisible.value = true
        userCancelled = false
        downloadCall?.cancel()
        downloadJob?.cancel()
        downloadJob = scope.launch {
            _state.value = MyUpdateState.Downloading(percent = 0, totalBytes = asset.sizeBytes)
            try {
                downloadTo(asset)
                _dialogVisible.value = true
                _state.value = MyUpdateState.ReadyToInstall
            } catch (cancelled: CancellationException) {
                _state.value = available
                throw cancelled
            } catch (_: VerifyMismatch) {
                _state.value = MyUpdateState.Failed(MyUpdateState.FailureKind.VERIFY)
            } catch (_: IOException) {
                _state.value =
                    if (userCancelled) available
                    else MyUpdateState.Failed(MyUpdateState.FailureKind.DOWNLOAD)
            } catch (_: Exception) {
                _state.value = MyUpdateState.Failed(MyUpdateState.FailureKind.DOWNLOAD)
            }
        }
    }

    fun cancelDownload() {
        userCancelled = true
        downloadCall?.cancel()
        downloadJob?.cancel()
        downloadJob = null
    }

    private suspend fun downloadTo(asset: MyReleaseAsset) {
        withContext(Dispatchers.IO) {
            val target = updateFile()
            target.parentFile?.mkdirs()
            if (target.exists()) target.delete()
            val call = client.newCall(Request.Builder().url(asset.url).build())
            downloadCall = call
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code} for ${asset.name}")
                    }
                    val body = response.body
                    val total = body.contentLength().takeIf { it > 0L } ?: asset.sizeBytes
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
                                val percent =
                                    if (total > 0L) (written * 100 / total).toInt().coerceIn(0, 100) else -1
                                _state.value =
                                    MyUpdateState.Downloading(percent, total)
                            }
                        }
                    }
                    if (asset.sizeBytes > 0L && written != asset.sizeBytes) {
                        throw IOException("Truncated download of ${asset.name}")
                    }
                    val expected = asset.sha256
                    if (expected != null) {
                        val actual = digest.digest()
                            .joinToString("") { "%02x".format(it) }
                        if (!actual.equals(expected, ignoreCase = true)) {
                            target.delete()
                            throw VerifyMismatch()
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                target.delete()
                throw cancelled
            } catch (failure: IOException) {
                // A half file must never reach the installer.
                if (target.exists()) target.delete()
                throw failure
            } finally {
                downloadCall = null
            }
        }
    }

    /** Retries whatever the dialog last failed at: a check, or the download. */
    fun retry() {
        when (val state = _state.value) {
            is MyUpdateState.Failed -> when (state.kind) {
                MyUpdateState.FailureKind.CHECK -> checkNow()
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
            val release = latestRelease
            _state.value = if (release != null) {
                MyUpdateState.Available(release, release.assetFor(BuildConfig.FLAVOR))
            } else {
                MyUpdateState.Failed(MyUpdateState.FailureKind.DOWNLOAD)
            }
            return
        }
        if (!canRequestInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { appContext.startActivity(intent) }
            return
        }
        val uri = FileProvider.getUriForFile(
            appContext, "${appContext.packageName}.myupdate", file,
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME_TYPE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { appContext.startActivity(intent) }
            .onSuccess {
                _dialogVisible.value = false
                _state.value = MyUpdateState.Idle
            }
            .onFailure {
                _state.value = MyUpdateState.Failed(MyUpdateState.FailureKind.DOWNLOAD)
            }
    }

    fun refreshCanInstall() {
        _canInstall.value = canRequestInstalls()
    }

    private fun canRequestInstalls(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            appContext.packageManager.canRequestPackageInstalls()

    /** Opens the release page in the reader's browser, for the manual route. */
    fun openReleasePage() {
        val url = latestRelease?.pageUrl?.takeIf { it.isNotBlank() } ?: return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(intent) }
    }

    /**
     * Closes the dialog. Waving away a found update remembers its tag, so
     * the silent daily check does not reopen the dialog for the same
     * release; the Settings row can still check by hand any time. A
     * running download is not stopped by closing — its dialog reopens when
     * the file is ready.
     */
    fun dismiss() {
        _dialogVisible.value = false
        val state = _state.value
        if (state is MyUpdateState.Available) {
            prefs.dismissedTag = state.release.tag
        }
        if (state !is MyUpdateState.Downloading) {
            _state.value = MyUpdateState.Idle
        }
    }

    private class VerifyMismatch : IOException("Checksum mismatch")

    companion object {
        private const val BASE_APPLICATION_ID = "com.chmouel.liseur"
        private const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/thanhson251189/my-liseur/releases/latest"
        private const val DAY_MS = 24L * 60 * 60 * 1000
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
