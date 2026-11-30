package com.thapp.gamebooster.domain.ports

import com.thapp.gamebooster.domain.models.NetworkFilterResult

interface INetworkFilterPort {
    suspend fun filterBackgroundUids(
        foregroundGameUid: Int,
        blockedUids: Set<Int>,
    ): NetworkFilterResult

    suspend fun restore(): NetworkFilterResult
}
