package com.thapp.gamebooster.session.snapshot

import com.thapp.gamebooster.engines.dns.PrivateDnsMode

data class SystemSnapshot(
    val snapshotId: String,
    val createdAtMillis: Long,
    val targetPackageName: String?,
    val dndInterruptionFilter: Int?,
    val privateDnsMode: PrivateDnsMode,
    val privateDnsSpecifier: String?,
    val physicalResolution: String?,
    val overrideResolution: String?,
    val restrictedBackgroundUids: Set<Int>,
    val rollbackCommands: List<String>,
) {
    val hasAnyPrivilegeChange: Boolean
        get() = rollbackCommands.isNotEmpty() ||
                overrideResolution != null ||
                restrictedBackgroundUids.isNotEmpty()
}
