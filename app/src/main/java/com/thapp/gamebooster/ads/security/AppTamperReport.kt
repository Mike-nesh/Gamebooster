package com.thapp.gamebooster.ads.security

enum class IntegrityVerdict {
    OK,
    TAMPERED,
    AD_BLOCKED,
    CLOCK_UNTRUSTED,
    UNKNOWN,
}

data class AppTamperReport(
    val verdict: IntegrityVerdict,
    val isUntampered: Boolean,
    val canGrantVipReward: Boolean,
    val isSignatureValid: Boolean,
    val isInstallerTrusted: Boolean,
    val isBasicIntegrityMet: Boolean,
    val isClockTrusted: Boolean,
    val isClockTampered: Boolean?,
    val isHostsClean: Boolean?,
    val blockedHostsDomains: List<String>,
    val debuggerOrFridaDetected: Boolean?,
    val evaluatedAtMillis: Long,
    val summary: String,
) {
    val isApkRepackaged: Boolean
        get() = verdict == IntegrityVerdict.TAMPERED && !isSignatureValid
}
