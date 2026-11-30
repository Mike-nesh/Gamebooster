package com.thapp.gamebooster.di

import com.thapp.gamebooster.engines.resource.ResourceEfficiencyEngine
import com.thapp.gamebooster.engines.session.SessionTuningEngine
import com.thapp.gamebooster.infrastructure.ipc.LocalSocketClientAdapter
import com.thapp.gamebooster.monitor.SystemMonitor
import com.thapp.gamebooster.privileged.AuthorizationManager
import com.thapp.gamebooster.session.GameSessionManager
import com.thapp.gamebooster.session.SessionCoordinator
import com.thapp.gamebooster.session.SessionRuntimeObserver
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Debug-only graph for opt-in on-device session validation. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SessionLifecycleValidationGraph {
    fun coordinator(): SessionCoordinator
    fun sessions(): GameSessionManager
    fun runtime(): SessionRuntimeObserver
    fun tuning(): SessionTuningEngine
    fun resources(): ResourceEfficiencyEngine
    fun monitor(): SystemMonitor
    fun authorizationManager(): AuthorizationManager
    fun socket(): LocalSocketClientAdapter
}
