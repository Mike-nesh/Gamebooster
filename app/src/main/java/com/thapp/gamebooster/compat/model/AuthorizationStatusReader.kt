package com.thapp.gamebooster.compat.model

/** Authorization observation with the same refresh defaults as the privileged provider. */
interface AuthorizationStatusReader {
    fun currentState(): AuthorizationState

    suspend fun refresh(probeRoot: Boolean = true): AuthorizationState
}
