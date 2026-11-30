package com.thapp.gamebooster.domain.models

data class DaemonResponse(
    val accepted: Boolean,
    val verified: Boolean,
    val diagnosticCode: String,
    val payload: ByteArray,
)
