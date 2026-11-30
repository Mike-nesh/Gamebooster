package com.thapp.gamebooster.infrastructure.services

import android.content.Context
import com.thapp.gamebooster.monitor.overlay.OverlayConfig
import com.thapp.gamebooster.monitor.overlay.OverlayService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FloatingOverlayService @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    val status get() = OverlayService.status

    fun start(config: OverlayConfig): Boolean = OverlayService.start(context, config)

    fun update(config: OverlayConfig): Boolean = OverlayService.updateConfig(context, config)

    fun stop(): Boolean = OverlayService.stop(context)
}
