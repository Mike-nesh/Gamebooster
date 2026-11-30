package com.thapp.gamebooster.session.snapshot

data class RestoreVerificationReport(
    val allRestored: Boolean,
    val dndRestored: Boolean,
    val dnsRestored: Boolean,
    val resolutionRestored: Boolean,
    val details: List<String>,
)
