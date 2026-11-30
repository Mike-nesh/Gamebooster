package com.thapp.gamebooster.domain.ports

import com.thapp.gamebooster.domain.models.DaemonCommand
import com.thapp.gamebooster.domain.models.DaemonResponse

interface IDaemonBridgePort {
    suspend fun isConnected(): Boolean
    suspend fun execute(command: DaemonCommand): DaemonResponse
}
