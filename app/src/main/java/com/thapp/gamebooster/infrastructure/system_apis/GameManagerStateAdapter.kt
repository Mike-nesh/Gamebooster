package com.thapp.gamebooster.infrastructure.system_apis

import android.app.GameManager
import android.app.GameState
import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GameManagerStateAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun getOwnGameMode(): Int? {
        if (!isSupported) return null
        return runCatching {
            context.getSystemService(GameManager::class.java)?.gameMode
        }.getOrNull()?.takeIf { it != GameManager.GAME_MODE_UNSUPPORTED }
    }

    fun reportOwnGameState(isLoading: Boolean, mode: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || getOwnGameMode() == null) return false
        if (mode !in 0..4) return false
        return runCatching {
            val manager = context.getSystemService(GameManager::class.java) ?: return false
            manager.setGameState(GameState(isLoading, mode))
            true
        }.getOrDefault(false)
    }
}
