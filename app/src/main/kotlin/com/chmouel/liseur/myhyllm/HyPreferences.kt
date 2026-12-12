package com.chmouel.liseur.myhyllm

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * This fork's switches for Hy-MT3, in its own prefs file so backups and
 * sync from the original app never see them. Shared static StateFlow per
 * key, so every instance sees one truth (same lesson as MoxhiPreferences).
 */
internal class HyPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("myhyllm", Context.MODE_PRIVATE)
    private val xianxiaState = sharedXianxia(prefs)

    /** Whether Vietnamese translations use the web-novel (Hán Việt) register. */
    val xianxiaStyle: StateFlow<Boolean> get() = xianxiaState.asStateFlow()

    fun setXianxiaStyle(value: Boolean) {
        prefs.edit().putBoolean(KEY_XIANXIA, value).apply()
        xianxiaState.value = value
    }

    private companion object {
        const val KEY_XIANXIA = "xianxia_style"
        private var sharedXianxiaState: MutableStateFlow<Boolean>? = null

        @Synchronized
        private fun sharedXianxia(prefs: android.content.SharedPreferences): MutableStateFlow<Boolean> =
            sharedXianxiaState ?: MutableStateFlow(prefs.getBoolean(KEY_XIANXIA, true))
                .also { sharedXianxiaState = it }
    }
}
