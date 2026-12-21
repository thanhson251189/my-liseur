package com.chmouel.liseur.myupdate

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class MyUpdateCheckMode {
    OFF,
    DAILY,
    ON_LAUNCH,
}

internal fun shouldAutoCheck(
    mode: MyUpdateCheckMode,
    nowMs: Long,
    lastPersistedCheckAt: Long,
    lastSessionCheckAt: Long,
    fromResume: Boolean,
    dayMs: Long = 24L * 60 * 60 * 1000,
    resumeCooldownMs: Long = 60L * 1000,
): Boolean = when (mode) {
    MyUpdateCheckMode.OFF -> false
    MyUpdateCheckMode.DAILY ->
        !(lastPersistedCheckAt > 0L && (nowMs - lastPersistedCheckAt) in 0L until dayMs)
    MyUpdateCheckMode.ON_LAUNCH -> {
        if (!fromResume && lastSessionCheckAt == 0L) {
            true
        } else {
            !(lastSessionCheckAt > 0L && (nowMs - lastSessionCheckAt) in 0L until resumeCooldownMs)
        }
    }
}

/**
 * This fork's own switches for release checking, kept out of the upstream
 * settings store like TextFixPreferences: a backup or sync from the
 * original app never has to know them.
 *
 * Defaults to checking on app launch so readers always see new fork builds
 * right away, while allowing them to switch to daily checks or turn it off.
 */
internal class MyUpdatePreferences(context: Context) {
    private val prefs =
        context.applicationContext.getSharedPreferences("myupdate", Context.MODE_PRIVATE)
    private val checkModeState = MutableStateFlow(loadInitialMode())

    val checkMode: StateFlow<MyUpdateCheckMode> get() = checkModeState.asStateFlow()

    fun setCheckMode(mode: MyUpdateCheckMode) {
        prefs.edit()
            .putString(KEY_CHECK_MODE, mode.name)
            .putBoolean(KEY_AUTO_CHECK, mode != MyUpdateCheckMode.OFF)
            .apply()
        checkModeState.value = mode
    }

    private fun loadInitialMode(): MyUpdateCheckMode {
        val stored = prefs.getString(KEY_CHECK_MODE, null)
        val parsed = stored?.let { raw -> MyUpdateCheckMode.entries.firstOrNull { it.name == raw } }
        if (parsed != null) return parsed
        if (prefs.contains(KEY_AUTO_CHECK) && !prefs.getBoolean(KEY_AUTO_CHECK, true)) {
            return MyUpdateCheckMode.OFF
        }
        return MyUpdateCheckMode.ON_LAUNCH
    }

    /** Epoch millis of the last finished check, manual or automatic; 0 = never. */
    var lastCheckAt: Long
        get() = prefs.getLong(KEY_LAST_CHECK_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_CHECK_AT, value).apply()
        }

    /** Tag of the verified APK currently sitting on disk ready to install. */
    var pendingTag: String?
        get() = prefs.getString(KEY_PENDING_TAG, null)
        set(value) {
            prefs.edit().putString(KEY_PENDING_TAG, value).apply()
        }

    /** SHA-256 of the verified APK currently sitting on disk. */
    var pendingSha256: String?
        get() = prefs.getString(KEY_PENDING_SHA256, null)
        set(value) {
            prefs.edit().putString(KEY_PENDING_SHA256, value).apply()
        }

    /** Release page of the pending APK, so "Open on GitHub" works after a restart. */
    var pendingPageUrl: String?
        get() = prefs.getString(KEY_PENDING_PAGE_URL, null)
        set(value) {
            prefs.edit().putString(KEY_PENDING_PAGE_URL, value).apply()
        }

    /** True while waiting for the user to grant unknown-source install permission in Android settings. */
    var awaitingInstallPermission: Boolean
        get() = prefs.getBoolean(KEY_AWAITING_INSTALL_PERMISSION, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AWAITING_INSTALL_PERMISSION, value).apply()
        }

    private companion object {
        const val KEY_AUTO_CHECK = "auto_check"
        const val KEY_CHECK_MODE = "check_mode"
        const val KEY_LAST_CHECK_AT = "last_check_at"
        const val KEY_PENDING_TAG = "pending_tag"
        const val KEY_PENDING_SHA256 = "pending_sha256"
        const val KEY_PENDING_PAGE_URL = "pending_page_url"
        const val KEY_AWAITING_INSTALL_PERMISSION = "awaiting_install_permission"
    }
}
