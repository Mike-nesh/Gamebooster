package com.thapp.gamebooster.domain.ports

import com.thapp.gamebooster.domain.models.AdbEndpoint

interface IAdbWirelessPort {
    suspend fun discover(): List<AdbEndpoint>
    suspend fun pair(endpoint: AdbEndpoint, pairingCode: String): Boolean
    suspend fun connect(endpoint: AdbEndpoint): Boolean
    suspend fun disconnect()
}
