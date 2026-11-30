package com.thapp.gamebooster.monitor.overlay

import android.content.Context

@android.annotation.SuppressLint("UseKtx")
class OverlayConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("overlay_config", Context.MODE_PRIVATE)
    fun load(): OverlayConfig = OverlayConfig.Default.copy(
        corner = runCatching { OverlayCorner.valueOf(prefs.getString("corner", "TOP_START") ?: "TOP_START") }
            .getOrDefault(OverlayCorner.TOP_START),
        showFps = prefs.getBoolean("fps", false), showBattery = prefs.getBoolean("battery", true),
        showMemory = prefs.getBoolean("memory", false), showTemperature = prefs.getBoolean("temperature", false),
        showNetwork = prefs.getBoolean("network", false),
        textSizeSp = prefs.getFloat("textSize", 12f), textColorArgb = prefs.getInt("textColor", 0xFFE8EAED.toInt()),
        updateIntervalMillis = prefs.getLong("interval", OverlayConfig.Default.updateIntervalMillis),
        marginDp = prefs.getInt("margin", OverlayConfig.Default.marginDp),
        paddingDp = prefs.getInt("padding", OverlayConfig.Default.paddingDp),
        backgroundColorArgb = prefs.getInt("background", OverlayConfig.Default.backgroundColorArgb),
    ).sanitized()
    fun save(config: OverlayConfig): Boolean {
        val safe = config.sanitized()
        return prefs.edit().putString("corner", safe.corner.name).putBoolean("fps", safe.showFps)
            .putBoolean("battery", safe.showBattery).putBoolean("memory", safe.showMemory)
            .putBoolean("temperature", safe.showTemperature).putBoolean("network", safe.showNetwork)
            .putFloat("textSize", safe.textSizeSp).putInt("textColor", safe.textColorArgb)
            .putLong("interval", safe.updateIntervalMillis).putInt("margin", safe.marginDp)
            .putInt("padding", safe.paddingDp).putInt("background", safe.backgroundColorArgb)
            .commit() && load() == safe
    }
}
