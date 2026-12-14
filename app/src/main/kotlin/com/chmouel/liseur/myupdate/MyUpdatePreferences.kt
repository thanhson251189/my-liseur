package com.chmouel.liseur.myupdate

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * This fork's own switches for release checking, kept out of the upstream
 * settings store like TextFixPreferences: a backup or sync from the
 * original app never has to know them.
 *
 * The automatic check is on by default — the fork releases only on its own
 * GitHub, so without it nobody would ever learn a new fork build exists —
 * and the switch in the update dialog turns it off.
 */
internal class MyUpdatePreferences(context: Context) {
    private val prefs =
        context.applicationContext.getSharedPreferences("myupdate", Context.MODE_PRIVATE)
    private val autoCheckState = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CHECK, true))

    /** Whether opening the app may check GitHub for a newer fork release (at most once a day). */
    val autoCheck: StateFlow<Boolean> get() = autoCheckState.asStateFlow()

    fun setAutoCheck(value: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK, value).apply()
        autoCheckState.value = value
    }

    /** Epoch millis of the last finished check, manual or automatic; 0 = never. */
    var lastCheckAt: Long
        get() = prefs.getLong(KEY_LAST_CHECK_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_CHECK_AT, value).apply()
        }

    /** Tag of the newest release the reader waved away, so the daily check stays quiet about it. */
    var dismissedTag: String?
        get() = prefs.getString(KEY_DISMISSED_TAG, null)
        set(value) {
            prefs.edit().putString(KEY_DISMISSED_TAG, value).apply()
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

    /** True while waiting for the user to grant unknown-source install permission in Android settings. */
    var awaitingInstallPermission: Boolean
        get() = prefs.getBoolean(KEY_AWAITING_INSTALL_PERMISSION, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AWAITING_INSTALL_PERMISSION, value).apply()
        }

    private companion object {
        const val KEY_AUTO_CHECK = "auto_check"
        const val KEY_LAST_CHECK_AT = "last_check_at"
        const val KEY_DISMISSED_TAG = "dismissed_tag"
        const val KEY_PENDING_TAG = "pending_tag"
        const val KEY_PENDING_SHA256 = "pending_sha256"
        const val KEY_AWAITING_INSTALL_PERMISSION = "awaiting_install_permission"
    }
}
