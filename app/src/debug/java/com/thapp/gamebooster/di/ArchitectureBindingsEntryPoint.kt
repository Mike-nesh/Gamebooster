package com.thapp.gamebooster.di

import com.thapp.gamebooster.core.session.GameSessionGate
import com.thapp.gamebooster.core.resource.BackgroundWorkGate
import com.thapp.gamebooster.core.shell.ShellRunner
import com.thapp.gamebooster.compat.model.AuthorizationStatusReader
import com.thapp.gamebooster.engines.resource.ResourceEfficiencyEngine
import com.thapp.gamebooster.privileged.AuthorizationStateProvider
import com.thapp.gamebooster.privileged.PrivilegedExecutor
import com.thapp.gamebooster.session.GameSessionManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ArchitectureBindingsEntryPoint {
    fun sessionGate(): GameSessionGate
    fun sessions(): GameSessionManager
    fun workGate(): BackgroundWorkGate
    fun resources(): ResourceEfficiencyEngine
    fun authorization(): AuthorizationStatusReader
    fun shell(): ShellRunner
    fun executor(): PrivilegedExecutor
}

