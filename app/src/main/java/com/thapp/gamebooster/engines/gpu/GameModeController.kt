package com.thapp.gamebooster.engines.gpu

import com.thapp.gamebooster.infrastructure.system_apis.GameManagerStateAdapter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GameModeController @Inject constructor(
    private val adapter: GameManagerStateAdapter,
) {
    val isSupported: Boolean get() = adapter.isSupported

    fun getOwnGameMode(): Int = adapter.getOwnGameMode() ?: GAME_MODE_UNSUPPORTED

    companion object {
        const val GAME_MODE_UNSUPPORTED = 0
        const val GAME_MODE_STANDARD = 1
        const val GAME_MODE_PERFORMANCE = 2
        const val GAME_MODE_BATTERY = 3
    }
}
