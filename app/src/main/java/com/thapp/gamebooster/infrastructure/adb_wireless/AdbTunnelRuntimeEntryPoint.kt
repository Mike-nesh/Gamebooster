package com.thapp.gamebooster.infrastructure.adb_wireless

import com.thapp.gamebooster.ads.vip.VipManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Internal dependency boundary used by device acceptance tests. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AdbTunnelRuntimeEntryPoint {
    fun orchestrator(): AdbTunnelOrchestrator
    fun pairing(): RemoteInputPairingService
    fun vip(): VipManager
    fun daemon(): DaemonProcessLauncher
}
