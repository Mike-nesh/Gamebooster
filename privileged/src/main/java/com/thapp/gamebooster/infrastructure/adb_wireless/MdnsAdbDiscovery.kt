package com.thapp.gamebooster.infrastructure.adb_wireless

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class AdbDiscoveredService(
    val instance: String,
    val port: Int,
    val pairing: Boolean,
    val hostAddress: String?,
)

/**
 * Same-device discovery used by the UI. Reuse the tested resolver that owns
 * its multicast lock, resolves sequentially and rejects foreign LAN hosts.
 * A separate instance avoids a screen cancelling the notification/tunnel scan.
 */
@Singleton
class MdnsAdbDiscovery @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val delegate = AdbMdnsDiscoveryManager(context)
    val services = delegate.services

    fun start(): Boolean = delegate.start()

    fun stop() = delegate.stop()
}
