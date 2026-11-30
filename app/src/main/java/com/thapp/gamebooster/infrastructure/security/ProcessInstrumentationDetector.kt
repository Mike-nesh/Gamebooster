package com.thapp.gamebooster.infrastructure.security

import android.os.Debug
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProcessInstrumentationDetector @Inject constructor() {
    fun isDebuggerOrInstrumentationDetected(): Boolean {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) return true
        val mapsFile = File("/proc/self/maps")
        if (!runCatching { mapsFile.canRead() }.getOrDefault(false)) return false
        return runCatching {
            mapsFile.useLines { lines ->
                lines.any { line ->
                    val lowered = line.lowercase()
                    lowered.contains("frida-agent") || lowered.contains("frida-gadget")
                }
            }
        }.getOrDefault(false)
    }
}
