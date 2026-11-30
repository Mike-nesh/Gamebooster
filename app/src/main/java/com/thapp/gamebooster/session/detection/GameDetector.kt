package com.thapp.gamebooster.session.detection

import com.thapp.gamebooster.R

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class GameDetector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usageStatsReader: UsageStatsReader,
    private val installedGamesRepository: InstalledGamesRepository,
    private val multiProfileScanner: MultiProfileScanner,
) {

    fun detectCurrentGame(): GameDetectionResult {
        val profileScope = multiProfileScanner.currentScope()

        return when (val foregroundApp = usageStatsReader.readForegroundPackage()) {
            UsageStatsReader.ForegroundAppResult.UsageAccessNotGranted -> {
                GameDetectionResult.UsageAccessRequired(
                    profileScope = profileScope,
                )
            }

            is UsageStatsReader.ForegroundAppResult.Unavailable -> {
                GameDetectionResult.Unavailable(
                    reason = foregroundApp.reason,
                    profileScope = profileScope,
                )
            }

            is UsageStatsReader.ForegroundAppResult.NoRecentApp -> {
                GameDetectionResult.NoGameDetected(
                    reason = foregroundApp.reason,
                    profileScope = profileScope,
                )
            }

            is UsageStatsReader.ForegroundAppResult.Found -> {
                val game = installedGamesRepository.findVisibleGame(
                    packageName = foregroundApp.packageName,
                )

                if (game == null) {
                    GameDetectionResult.NoGameDetected(
                        reason = context.getString(R.string
                            .detection_message_the_recently_used_app_is_not_classified_as_a_visible_ga_11),
                        profileScope = profileScope,
                    )
                } else {
                    GameDetectionResult.GameDetected(
                        game = game,
                        lastTimeUsedMillis = foregroundApp.lastTimeUsedMillis,
                        profileScope = profileScope,
                    )
                }
            }
        }
    }

    fun getVisibleGames(): VisibleGamesResult {
        val profileScope = multiProfileScanner.currentScope()
        val games = installedGamesRepository.getVisibleGames()

        return VisibleGamesResult(
            games = games,
            profileScope = profileScope,
            visibilityNote = if (games.isEmpty()) {
                context.getString(R.string.detection_message_no_visible_games_declare_category_game_results_depend_o_12)
            } else {
                context.getString(R.string.detection_message_only_visible_games_that_declare_category_game_are_liste_13)
            },
        )
    }

    sealed interface GameDetectionResult {

        data class GameDetected(
            val game: InstalledGamesRepository.InstalledGame,
            val lastTimeUsedMillis: Long,
            val profileScope: MultiProfileScanner.ProfileScanResult,
        ) : GameDetectionResult

        data class NoGameDetected(
            val reason: String,
            val profileScope: MultiProfileScanner.ProfileScanResult,
        ) : GameDetectionResult

        data class UsageAccessRequired(
            val profileScope: MultiProfileScanner.ProfileScanResult,
        ) : GameDetectionResult

        data class Unavailable(
            val reason: String,
            val profileScope: MultiProfileScanner.ProfileScanResult,
        ) : GameDetectionResult
    }

    data class VisibleGamesResult(
        val games: List<InstalledGamesRepository.InstalledGame>,
        val profileScope: MultiProfileScanner.ProfileScanResult,
        val visibilityNote: String,
    )
}
