package com.thapp.gamebooster.infrastructure.system_apis

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.view.Window
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class SustainedPerfAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun supported(): Boolean {
        return runCatching {
            context.getSystemService(PowerManager::class.java)
                ?.isSustainedPerformanceModeSupported == true
        }.getOrDefault(false)
    }

    fun applyToOwnedWindow(window: Window, enabled: Boolean): Boolean {
        if (!supported()) return false
        return runCatching {
            window.setSustainedPerformanceMode(enabled)
        }.isSuccess
    }
}
