package com.chmouel.liseur.mymoxhimt

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.chmouel.liseur.LiseurApplication
import com.chmouel.liseur.MainActivity
import com.chmouel.liseur.R
import com.chmouel.liseur.translate.ServiceTranslate
import com.chmouel.liseur.ui.settings.AppLocales
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps a MoxhiMT model download alive as a `dataSync` foreground service
 * while the user switches to another app or turns the screen off.
 */
class MoxhiDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var inForeground = false

    @Volatile
    private var latestStartId = 0

    private val moxhiService: MoxhiTranslationService?
        get() = ((application as? LiseurApplication)?.container?.translate as? ServiceTranslate)
            ?.services
            ?.filterIsInstance<MoxhiTranslationService>()
            ?.firstOrNull()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocales.overrideConfiguration(newBase)?.let(newBase::createConfigurationContext) ?: newBase)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.moxhi_download), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val service = moxhiService
        if (intent?.action == ACTION_CANCEL) {
            observer?.cancel()
            observer = null
            service?.cancelDownload(clearStaging = true)
            if (inForeground) {
                stopDownloadForeground(startId)
            } else {
                releaseWakeLock()
                stopSelfResult(startId)
            }
            return START_NOT_STICKY
        }
        val initial = service?.downloadState?.value as? MoxhiDownloadState.Running
        if (!promote(notification(initial))) {
            releaseWakeLock()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (service == null || initial == null) {
            stopDownloadForeground(startId)
            return START_NOT_STICKY
        }
        val held = acquireWakeLock()
        observer?.cancel()
        observer = scope.launch {
            var lastNotification = 0L
            try {
                service.downloadState.collect { state ->
                    if (state is MoxhiDownloadState.Running) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastNotification >= 500L && notificationsAllowed()) {
                            getSystemService(NotificationManager::class.java).notify(ID, notification(state))
                            lastNotification = now
                        }
                    } else if (startId == latestStartId) {
                        // An observer replaced by a newer start must not drop the new foreground.
                        stopDownloadForeground(startId)
                        // One-shot observer: stop collecting, so a later Running state cannot post
                        // another ongoing notification before onDestroy() runs.
                        throw CancellationException("model download stopped")
                    }
                }
            } finally {
                releaseWakeLock(held)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        observer?.cancel()
        observer = null
        moxhiService?.cancelDownload(clearStaging = false)
        inForeground = false
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Android 15+ crashes a timed-out dataSync service that is not stopped.
        stopSelf()
    }

    // Android 15 calls the one-argument form; Android 16 calls the two-argument form above.
    override fun onTimeout(startId: Int) {
        onTimeout(startId, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override fun onDestroy() {
        observer?.cancel()
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun notificationsAllowed(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun acquireWakeLock(): PowerManager.WakeLock {
        val held = getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "$packageName:moxhi-model-download",
        ).apply {
            setReferenceCounted(false)
            // Matches Android 15's 6-hour dataSync limit and PreTranslateService.
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }
        synchronized(this) {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = held
        }
        return held
    }

    private fun releaseWakeLock(lock: PowerManager.WakeLock? = null) {
        synchronized(this) {
            val held = lock ?: wakeLock ?: return
            if (held.isHeld) held.release()
            if (wakeLock === held) wakeLock = null
        }
    }

    private fun promote(notification: Notification): Boolean = try {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, notification)
        }
        inForeground = true
        true
    } catch (e: Exception) {
        // startForeground may throw (e.g. ForegroundServiceStartNotAllowedException on Android 12+).
        Log.w(TAG, "Could not promote model download foreground service", e)
        false
    }

    private fun stopDownloadForeground(startId: Int) {
        inForeground = false
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(startId)
    }

    private fun notification(state: MoxhiDownloadState.Running?): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancel = PendingIntent.getService(
            this,
            0,
            Intent(this, MoxhiDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = state?.let { "${getString(R.string.moxhi_label)} · ${getString(moxhiBrandRes(it.set))}" }
            ?: getString(R.string.moxhi_download)
        val downloadedMb = (state?.downloadedBytes ?: 0L) / 1_000_000L
        val total = state?.totalBytes ?: -1L
        val contentText = if (total > 0L && state != null) {
            val totalMb = (total / 1_000_000L).coerceAtLeast(1L)
            val percent = (state.downloadedBytes * 100L / total).toInt().coerceIn(0, 100)
            getString(R.string.moxhi_downloading_progress, downloadedMb, totalMb, percent)
        } else {
            getString(R.string.moxhi_downloading, downloadedMb)
        }
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.cancel), cancel)
        if (total > 0L && state != null) {
            val maxKb = (total / 1024L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
            val doneKb = (state.downloadedBytes / 1024L).coerceIn(0L, maxKb.toLong()).toInt()
            builder.setProgress(maxKb, doneKb, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        private const val TAG = "MoxhiDownloadService"
        private const val CHANNEL = "moxhi_model_download"
        private const val ID = 4103
        private const val WAKE_LOCK_TIMEOUT_MS = 6L * 60 * 60 * 1_000L
        private const val ACTION_CANCEL = "com.chmouel.liseur.mymoxhimt.CANCEL_DOWNLOAD"

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, MoxhiDownloadService::class.java))
            }.onFailure {
                Log.w(TAG, "Failed to start model download foreground service", it)
            }
        }
    }
}
