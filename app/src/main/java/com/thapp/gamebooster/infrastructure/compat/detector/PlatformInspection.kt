package com.thapp.gamebooster.infrastructure.compat.detector

import com.thapp.gamebooster.compat.model.HardwareTopology
import com.thapp.gamebooster.compat.model.PlatformCapabilities

data class PlatformInspection(
    val capabilities: PlatformCapabilities,
    val topology: HardwareTopology?,
)
