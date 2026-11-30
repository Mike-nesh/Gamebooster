package com.thapp.gamebooster.engines.gpu

import com.thapp.gamebooster.R

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class GpuStatusReport(
    val gameModeSupported: Boolean,
    val currentGameMode: Int,
    val description: String
)

@Singleton
class GpuEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gameModeController: GameModeController
) {
    fun checkOwnAppStatus(): GpuStatusReport {
        val supported = gameModeController.isSupported

        val mode = if (supported) {
            gameModeController.getOwnGameMode()
        } else {
            GameModeController.GAME_MODE_UNSUPPORTED
        }

        return GpuStatusReport(
            gameModeSupported = supported,
            currentGameMode = mode,
            description = describeGameMode(mode)
        )
    }

    private fun describeGameMode(mode: Int): String {
        return when (mode) {
            GameModeController.GAME_MODE_STANDARD -> {
                context.getString(R.string.device_message_standard_gamebooster_game_mode_19)
            }

            GameModeController.GAME_MODE_PERFORMANCE -> {
                context.getString(R.string.device_message_gamebooster_performance_mode_20)
            }

            GameModeController.GAME_MODE_BATTERY -> {
                context.getString(R.string.device_message_gamebooster_battery_saver_mode_21)
            }

            GameModeController.GAME_MODE_UNSUPPORTED -> {
                context.getString(R.string.device_message_game_mode_is_unavailable_on_this_device_22)
            }

            else -> {
                context.getString(R.string.device_message_the_system_returned_an_unknown_game_mode_23)
            }
        }
    }
}
