package com.thapp.gamebooster.infrastructure.services

import android.content.Context
import com.thapp.gamebooster.session.GameSessionManager
import com.thapp.gamebooster.session.GameSessionService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GameDetectorWatcherService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val manager: GameSessionManager,
) {
    val sessionState get() = manager.sessionState

    suspend fun startWatching(): Boolean = GameSessionService.start(context)

    fun stopWatching() {
        GameSessionService.stop(context)
    }
}
