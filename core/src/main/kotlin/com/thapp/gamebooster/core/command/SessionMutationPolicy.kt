package com.thapp.gamebooster.core.command

/** New applications only. Historical values remain readable/restorable by their journals. */
object SessionMutationPolicy {
    private val settings = setOf("peak_refresh_rate", "min_refresh_rate", "haptic_feedback_enabled",
        "sound_effects_enabled", "heads_up_notifications_enabled", "private_dns_mode", "private_dns_specifier")
    fun canApply(key: String): Boolean = TuningSpec.validKey(key) && (
        key in settings || key.startsWith("game:") || key.startsWith("overlay:") ||
            key.startsWith("standby:") || key.startsWith("radio:") ||
            key.startsWith("/sys/devices/system/cpu/cpufreq/policy") ||
            key.startsWith("/sys/class/devfreq/") || key.startsWith("/sys/class/kgsl/") ||
            TuningSpec.processScoreKey.matches(key) ||
            key == "/dev/cpuctl/top-app/cpu.uclamp.min" ||
            key == "/sys/class/power_supply/battery/constant_charge_current" ||
            key == "/sys/class/power_supply/battery/battery_charging_enabled")
}
