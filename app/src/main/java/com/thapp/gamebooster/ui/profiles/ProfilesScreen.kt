package com.thapp.gamebooster.ui.profiles

import androidx.compose.ui.res.pluralStringResource

import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.ScreenHeading
import com.thapp.gamebooster.ui.design.SectionHeading
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterPurple
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.foundation.layout.heightIn

@Composable
@Suppress("FunctionNaming")
fun ProfilesScreen(
    state: ProfilesContract.State,
    onIntent: (ProfilesContract.Intent) -> Unit,
    onNavigateToBoost: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.showRecoveryConfirmation) {
        AlertDialog(
            onDismissRequest = { onIntent(ProfilesContract.Intent.CancelStorageRecovery) },
            title = { Text(stringResource(R.string.ui_recover_profiles)) },
            text = {
                Text(stringResource(R.string.ui_recover_profiles_explanation))
            },
            confirmButton = {
                TextButton({ onIntent(ProfilesContract.Intent.ConfirmStorageRecovery) }) {
                    Text(stringResource(R.string.ui_backup_and_reset))
                }
            },
            dismissButton = {
                TextButton({ onIntent(ProfilesContract.Intent.CancelStorageRecovery) }) {
                    Text(stringResource(R.string.ui_cancel))
                }
            },
        )
    }

    val profile = state.selectedProfile
    BoosterFeed(modifier) {
        fullItem("heading") {
            ScreenHeading(
                stringResource(R.string.ui_action_your_preferences_50a748),
                stringResource(R.string.ui_action_game_profiles_e022d8),
                stringResource(R.string.ui_action_save_your_preferences_they_apply_when_star_fa5a18),
            )
        }
        state.statusMessage?.let { fullItem("status") { Notice(it) } }
        state.storageError?.let { error ->
            fullItem("recovery") {
                BoosterPanel {
                    Text(error)
                    ActionButton(
                        stringResource(R.string.ui_action_recover_profile_file_c3a152),
                        { onIntent(ProfilesContract.Intent.RequestStorageRecovery) },
                        secondary = true,
                    )
                }
            }
        }
        item(key = "identity") {
            BoosterPanel {
                StatusPill(stringResource(R.string.ui_action_01_game_c7324b))
                Text(profile.displayName, style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    state.displayNameInput,
                    { onIntent(ProfilesContract.Intent.UpdateDisplayNameInput(it)) },
                    label = { Text(stringResource(R.string.ui_profile_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    state.packageNameInput,
                    { onIntent(ProfilesContract.Intent.UpdatePackageInput(it)) },
                    label = { Text(stringResource(R.string.ui_game_package)) },
                    supportingText = { Text(stringResource(R.string.ui_package_from_game)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ActionButton(stringResource(R.string.ui_action_save_name_and_package_1a1ec7), { onIntent(
                    ProfilesContract.Intent.SaveCurrentProfile) })
                Text(
                    stringResource(R.string.ui_profile_autosave),
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
                ActionButton(stringResource(R.string.ui_action_go_to_boost_fa0304), onNavigateToBoost, secondary = true)
            }
        }
        item(key = "presets") {
            BoosterPanel {
                StatusPill(stringResource(R.string.ui_action_02_starting_point_b68488), BoosterPurple)
                SectionHeading(stringResource(R.string.ui_action_a_starting_point_for_your_profile_b55bf2),
                    stringResource(R.string.ui_action_you_can_adjust_each_option_afterward_a0a64d))
                ActionButton(
                    stringResource(R.string.ui_action_competitive_120_fps_85_dns_e18fe1),
                    { onIntent(ProfilesContract.Intent.ApplyCompetitivePreset(120f)) },
                    secondary = true,
                )
                Text(
                    stringResource(R.string.ui_competitive_profile_request),
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                ActionButton(
                    stringResource(R.string.ui_action_battery_saver_60_fps_75_507511),
                    { onIntent(ProfilesContract.Intent.ApplyBatterySaverPreset) },
                    secondary = true,
                )
                Text(
                    stringResource(R.string.ui_low_load_profile_request),
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        profileGraphics(profile, onIntent)
        item(key = "focus") {
            BoosterPanel {
                Text(stringResource(R.string.ui_network_focus), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.ui_profile_private_dns), style = MaterialTheme.typography.titleSmall)
                val dnsOptions = listOf(
                    stringResource(R.string.screen_no_changes) to null,
                    "Cloudflare" to "one.one.one.one",
                    "Google" to "dns.google",
                    "Quad9" to "dns.quad9.net",
                )
                ChoiceFlow {
                    dnsOptions.forEach { (label, value) ->
                        FilterChip(
                            selected = profile.preferredDns == value,
                            onClick = { onIntent(ProfilesContract.Intent.SetPreferredDns(value)) },
                            label = { Text(label) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = profile.doNotDisturbEnabled,
                            role = Role.Checkbox,
                            onValueChange = { onIntent(ProfilesContract.Intent.ToggleDnd(it)) },
                        )
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(profile.doNotDisturbEnabled, onCheckedChange = null)
                    Text(stringResource(R.string.ui_dnd_session), Modifier.weight(1f))
                }
                Text(
                    stringResource(R.string.ui_dnd_permission_explanation),
                    color = TextSecondary,
                )
                ActionButton(
                    stringResource(R.string.ui_action_reset_default_profile_262504),
                    { onIntent(ProfilesContract.Intent.ResetToDefault) },
                    secondary = true,
                )
            }
        }
        if (state.savedProfiles.isNotEmpty()) {
            fullItem("saved_heading") { SectionHeading(stringResource(R.string.ui_action_your_profiles_ef700f),
                pluralStringResource(R.plurals.ui_action_1_s_saved_a8e3f1, state.savedProfiles.size, state
                .savedProfiles.size)) }
            items(state.savedProfiles, key = { "saved_${it.packageName}" }) { saved ->
                BoosterPanel {
                    Text(saved.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(saved.packageName, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                    ChoiceFlow {
                        StatusPill(saved.targetFps?.let { stringResource(R.string.screen_fps_value, it) } ?:
                            stringResource(R.string.screen_game_fps))
                        saved.preferredRefreshRateHz?.let { StatusPill(stringResource(R.string
                            .ui_action_1_s_hz_648ee5, it.toInt()), BoosterCyan) }
                        StatusPill(saved.preferredResolution ?: stringResource(R.string
                            .screen_original_resolution), BoosterPurple)
                    }
                    ActionButton(
                        if (profile.packageName == saved.packageName) stringResource(R.string
                            .screen_selected) else stringResource(R.string.screen_use_profile),
                        { onIntent(ProfilesContract.Intent.SelectSavedProfile(saved)) },
                        secondary = true,
                    )
                }
            }
        }
    }
}
