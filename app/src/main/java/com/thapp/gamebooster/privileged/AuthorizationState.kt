package com.thapp.gamebooster.privileged

enum class PrivilegedChannel {
    NONE,
    SHELL_LEGACY,
    SHELL_TLS,
    ROOT,
}

data class PrivilegedAvailability(
    val shellLegacyAvailable: Boolean,
    val shellTlsAvailable: Boolean,
    val shellUid: Int?,
    val rootAvailable: Boolean,
    val rootUid: Int?,
    val preferred: PrivilegedChannel,
    val reason: String,
) {
    val hasAnyChannel: Boolean
        get() = preferred != PrivilegedChannel.NONE
}

data class PrivilegedExecutionRequest(
    val commandId: com.thapp.gamebooster.privileged.command.SystemCommand,
    val timeoutMillis: Long,
    val requireVerification: Boolean = true,
)
