package com.thapp.gamebooster.infrastructure.services

import android.content.Context
import com.thapp.gamebooster.session.GameSessionService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GameSessionOrchestratorService @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun start(): Boolean = GameSessionService.start(context)

    fun stop() {
        GameSessionService.stop(context)
    }
}
