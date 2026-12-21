package com.chmouel.liseur.mypretranslate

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
import com.chmouel.liseur.MainActivity
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.settings.AppLocales
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps whole-book background pre-translation alive as a `dataSync` foreground
 * service while the reader switches apps or locks the screen.
 */
class PreTranslateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var inForeground = false

    @Volatile
    private var latestStartId = 0

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(
            AppLocales.overrideConfiguration(newBase)?.let(newBase::createConfigurationContext) ?: newBase,
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.pretranslate_title), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val controller = PreTranslate.get(applicationContext)
        when (intent?.action) {
            ACTION_PAUSE -> {
                observer?.cancel()
                observer = null
                controller.pause()
                if (inForeground) {
                    stopPreTranslateForeground(startId)
                } else {
                    releaseWakeLock()
                    stopSelfResult(startId)
                }
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                observer?.cancel()
                observer = null
                controller.stop()
                if (inForeground) {
                    stopPreTranslateForeground(startId)
                } else {
                    releaseWakeLock()
                    stopSelfResult(startId)
                }
                return START_NOT_STICKY
            }
        }
        val initial = controller.state.value as? PreTranslateState.Running
        if (!promote(notification(initial))) {
            releaseWakeLock()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (initial == null) {
            stopPreTranslateForeground(startId)
            return START_NOT_STICKY
        }
        val held = acquireWakeLock()
        observer?.cancel()
        observer = scope.launch {
            var lastNotification = 0L
            try {
                controller.state.collect { state ->
                    if (state is PreTranslateState.Running) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastNotification >= 700L && notificationsAllowed()) {
                            getSystemService(NotificationManager::class.java).notify(ID, notification(state))
                            lastNotification = now
                        }
                    } else if (startId == latestStartId) {
                        // An observer replaced by a newer start must not drop the new foreground.
                        stopPreTranslateForeground(startId)
                        // One-shot observer: stop collecting, so a later Running state cannot post
                        // another ongoing notification before onDestroy() runs.
                        throw CancellationException("pre-translation stopped")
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
        // System timeout, not a reader tap.
        PreTranslate.get(applicationContext).pause(
            PreTranslatePauseReason.Error(PreTranslateErrorKind.Other),
        )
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
            "$packageName:mypretranslate",
        ).apply {
            setReferenceCounted(false)
            // Matches Android 15's 6-hour dataSync limit and upstream WholeBookTranslationService.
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
        Log.w(TAG, "Could not promote pre-translation foreground service", e)
        false
    }

    private fun stopPreTranslateForeground(startId: Int) {
        inForeground = false
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(startId)
    }

    private fun notification(state: PreTranslateState.Running?): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PreTranslateService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, PreTranslateService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = state?.bookTitle?.takeIf { it.isNotBlank() }?.let {
            "${getString(R.string.pretranslate_title)} · $it"
        } ?: getString(R.string.pretranslate_title)
        val text = if (state != null && state.totalChapters > 0) {
            getString(
                R.string.pretranslate_progress,
                state.completedChapters,
                state.totalChapters,
                state.translatedSentences,
            )
        } else {
            getString(R.string.translation_loading)
        }
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.pretranslate_pause), pauseIntent)
            .addAction(0, getString(R.string.pretranslate_stop), stopIntent)
        if (state != null && state.totalChapters > 0) {
            builder.setProgress(state.totalChapters, state.completedChapters.coerceIn(0, state.totalChapters), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        private const val TAG = "PreTranslateService"
        private const val CHANNEL = "mypretranslate"
        private const val ID = 4104
        private const val WAKE_LOCK_TIMEOUT_MS = 6L * 60 * 60 * 1_000L
        private const val ACTION_PAUSE = "com.chmouel.liseur.mypretranslate.PAUSE"
        private const val ACTION_STOP = "com.chmouel.liseur.mypretranslate.STOP"

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, PreTranslateService::class.java))
            }.onFailure {
                Log.w(TAG, "Failed to start pre-translation foreground service", it)
            }
        }
    }
}
