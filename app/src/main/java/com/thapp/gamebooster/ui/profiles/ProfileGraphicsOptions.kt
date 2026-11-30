package com.thapp.gamebooster.ui.profiles

import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.session.profile.GameProfile
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.theme.BoosterPurple
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.foundation.layout.heightIn

// Profile choices shown in the UI, not dynamic device measurements.
private const val REFRESH_LOW_HZ = 60f
private const val REFRESH_BALANCED_HZ = 90f
private const val REFRESH_HIGH_HZ = 120f
private const val FPS_LOW = 30
private const val FPS_BALANCED = 60
private const val FPS_HIGH = 90
private const val FPS_ULTRA = 120
private const val RESOLUTION_NATIVE = 100
private const val RESOLUTION_BALANCED = 85
private const val RESOLUTION_PERFORMANCE = 75


internal fun androidx.compose.foundation.lazy.grid.LazyGridScope.profileGraphics(
    profile: GameProfile, onIntent: (ProfilesContract.Intent) -> Unit,
) {
item(key = "graphics") {
    BoosterPanel {
        Text(stringResource(R.string.ui_frames_resolution), style = MaterialTheme.typography.titleLarge)
        StatusPill(stringResource(R.string.ui_action_requires_shell_or_root_vip_93d821), BoosterPurple)

        Text(stringResource(R.string.ui_requested_game_mode), style = MaterialTheme.typography.titleSmall)
        ChoiceFlow {
            GameProfile.GameMode.entries.forEach { mode ->
                FilterChip(
                    selected = profile.gameMode == mode,
                    onClick = { onIntent(ProfilesContract.Intent.SetGameMode(mode)) },
                    label = {
                        Text(if (mode == GameProfile.GameMode.BATTERY) stringResource(R.string
                            .ui_battery_mode) else stringResource(R.string.ui_performance_mode))
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        Text(stringResource(R.string.ui_preferred_refresh_hz), style = MaterialTheme.typography.titleSmall)
        ChoiceFlow {
            FilterChip(
                selected = profile.preferredRefreshRateHz == null,
                onClick = { onIntent(ProfilesContract.Intent.SetPreferredRefreshRate(null)) },
                label = { Text(stringResource(R.string.ui_unchanged)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            listOf(REFRESH_LOW_HZ, REFRESH_BALANCED_HZ, REFRESH_HIGH_HZ).forEach { hz ->
                FilterChip(
                    selected = profile.preferredRefreshRateHz == hz,
                    onClick = { onIntent(ProfilesContract.Intent.SetPreferredRefreshRate(hz)) },
                    label = { Text(stringResource(R.string.ui_action_1_s_hz_648ee5, hz.toInt())) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        Text(stringResource(R.string.ui_requested_fps_limit), style = MaterialTheme.typography.titleSmall)
        ChoiceFlow {
            FilterChip(
                selected = profile.targetFps == null,
                onClick = { onIntent(ProfilesContract.Intent.SetTargetFps(null)) },
                label = { Text(stringResource(R.string.ui_no_extra_limit)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            listOf(FPS_LOW, FPS_BALANCED, FPS_HIGH, FPS_ULTRA).forEach { fps ->
                FilterChip(
                    selected = profile.targetFps == fps,
                    onClick = { onIntent(ProfilesContract.Intent.SetTargetFps(fps)) },
                    label = { Text(stringResource(R.string.ui_action_1_s_fps_1e285c, fps)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        Text(stringResource(R.string.ui_game_resolution), style = MaterialTheme.typography.titleSmall)
        ChoiceFlow {
            listOf(RESOLUTION_NATIVE, RESOLUTION_BALANCED, RESOLUTION_PERFORMANCE).forEach { scale ->
                FilterChip(
                    selected = (profile.preferredResolution ?: "100%") == "$scale%",
                    onClick = {
                        onIntent(ProfilesContract.Intent.SetResolutionScale(
                            if (scale == RESOLUTION_NATIVE) null else scale))
                    },
                    label = { Text(if (scale == RESOLUTION_NATIVE) stringResource(R.string
                        .ui_original_scale) else stringResource(R.string.ui_scale_percent, scale)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        Text(
            stringResource(R.string.ui_resolution_tradeoff),
            color = TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
}
