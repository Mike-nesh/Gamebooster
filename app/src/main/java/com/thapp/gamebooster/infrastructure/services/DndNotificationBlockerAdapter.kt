package com.thapp.gamebooster.infrastructure.services

import com.thapp.gamebooster.engines.dnd.DndEngine
import com.thapp.gamebooster.engines.dnd.DndMode
import com.thapp.gamebooster.engines.dnd.DndResult
import com.thapp.gamebooster.engines.dnd.DndState
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DndNotificationBlockerAdapter @Inject constructor(
    private val engine: DndEngine,
) {
    fun readState(): DndState = engine.readState()

    suspend fun apply(mode: DndMode): DndResult = engine.enable(mode)

    suspend fun restore(filter: Int): DndResult = engine.restore(filter)
}
