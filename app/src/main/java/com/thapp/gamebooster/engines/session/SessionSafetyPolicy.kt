package com.thapp.gamebooster.engines.session

/** Missing telemetry must not authorize a privileged write. Android SEVERE has value 3. */
object SessionSafetyPolicy {
    fun batteryUnsafe(percent: Int?): Boolean = percent == null || percent !in 16..100
    fun thermalUnsafe(status: Int?): Boolean = status == null || status !in 0..2
}
