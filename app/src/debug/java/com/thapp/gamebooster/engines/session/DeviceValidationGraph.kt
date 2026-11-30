package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.ads.vip.VipManager
import com.thapp.gamebooster.privileged.root.RootEngine
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** In-process test access only; no exported component and absent from release builds. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface DeviceValidationGraph {
    fun root(): RootEngine
    fun tuning(): SessionTuningEngine
    fun vip(): VipManager
}
