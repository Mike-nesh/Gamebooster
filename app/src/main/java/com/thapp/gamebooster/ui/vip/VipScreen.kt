// RUTA EXACTA: app/src/main/java/com/thapp/gamebooster/ui/vip/VipScreen.kt
package com.thapp.gamebooster.ui.vip


import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.ads.PrivacyConsentStatus
import com.thapp.gamebooster.ads.vip.VipStatus
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.AdaptivePair
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterGlyph
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.GlyphIcon
import com.thapp.gamebooster.ui.design.HeroPanel
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.ScreenHeading
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.BoosterGold
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.BoosterPurple
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.getValue

@Composable
@Suppress("FunctionNaming")
fun VipRoute(viewModel: VipViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    VipScreen(state, viewModel::onIntent)
}

@Composable
@Suppress("FunctionNaming")
fun VipScreen(
    state: VipContract.State,
    onIntent: (VipContract.Intent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val vip = state.vipState
    BoosterFeed(modifier) {
        fullItem("heading") {
            ScreenHeading(
                stringResource(R.string.ui_action_more_controls_4646cc),
                stringResource(R.string.ui_action_vip_pass_074ece),
                stringResource(R.string.ui_action_access_advanced_settings_supported_by_your_8a4173),
            )
        }
        item(key = "balance") {
            HeroPanel {
                GlyphIcon(BoosterGlyph.VIP, Modifier.size(40.dp), BoosterGold)
                StatusPill(
                    when {
                        vip.isUnlocked -> stringResource(R.string.screen_vip_active)
                        vip.status == VipStatus.EXPIRED -> stringResource(R.string.gb3_vip_expired_label)
                        else -> stringResource(R.string.screen_no_active_time)
                    },
                    if (vip.isUnlocked) BoosterGreen else BoosterGold,
                )
                Text(stringResource(R.string.ui_available_time), style = MaterialTheme.typography.titleMedium)
                Text(vip.remainingFormatted, style = MaterialTheme.typography.headlineLarge)
                LinearProgressIndicator(
                    progress = { vip.progressFraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = BoosterGold,
                )
                Text(stringResource(R.string.gb3_vip_max_24h), color = TextSecondary)
                Text(
                    stringResource(R.string.ui_action_today_s_quota_1_s_2_s_2dd7ab, vip.adsWatchedToday, vip
                        .maxAdsPerDay),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.ui_reward_history_explanation),
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                when {
                    state.isGameSessionActive -> Notice(stringResource(R.string
                        .ui_action_end_the_game_session_to_watch_an_ad_e9b81a))
                    vip.cooldownRemainingSeconds > 0 ->
                        Notice(stringResource(R.string.ui_action_you_can_watch_another_ad_in_1_s_s_68fb36, vip
                            .cooldownRemainingSeconds))
                    else -> ActionButton(
                        if (state.isAdLoadingOrShowing) stringResource(R.string
                            .screen_preparing_ad) else stringResource(R.string.gb3_vip_watch_2h),
                        { onIntent(VipContract.Intent.WatchRewardedAdForTwoHours) },
                        enabled = !state.isAdLoadingOrShowing && state.canShowWatchAdButton,
                    )
                }
                if (!state.canShowWatchAdButton && !state.isGameSessionActive && vip.cooldownRemainingSeconds <= 0) {
                    Text(vip.statusMessage, color = TextSecondary)
                }
                if (BuildConfig.DEBUG) {
                    Text(
                        stringResource(R.string.gb3_vip_debug_notice),
                        color = BoosterGold,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                state.feedbackMessage?.let { Notice(it) }
                ActionButton(
                    stringResource(R.string.ui_action_refresh_balance_2b9851),
                    { onIntent(VipContract.Intent.Refresh) },
                    secondary = true,
                    enabled = !state.isAdLoadingOrShowing,
                )
            }
        }
        item(key = "benefits") {
            BoosterPanel {
                Text(stringResource(R.string.ui_more_game_options), style = MaterialTheme.typography.titleLarge)
                StatusPill(stringResource(R.string.ui_action_shell_root_9de0d4), BoosterPurple)
                Text(stringResource(R.string.ui_device_options_explanation))
                Text(
                    stringResource(R.string.ui_vip_not_permission),
                    color = TextSecondary,
                )
                HorizontalDivider()
                Text(stringResource(R.string.ui_reward_confirmation), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.gb3_vip_description, vip.maxAdsPerDay),
                    color = TextSecondary,
                )
                Text(
                    stringResource(R.string.ui_reward_pending_explanation),
                    color = TextSecondary,
                )
            }
        }
        fullItem("privacy") {
            BoosterPanel {
                Text(stringResource(R.string.ui_ads_privacy), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.ui_reward_ads_opt_in), color = TextSecondary)
                ActionButton(
                    if (state.showPrivacyOptionsSheet) stringResource(R.string
                        .screen_hide_options) else stringResource(R.string.screen_manage_preferences),
                    { onIntent(VipContract.Intent.TogglePrivacyOptions) },
                    secondary = true,
                )
                if (state.showPrivacyOptionsSheet) {
                    if (state.consentStatus == PrivacyConsentStatus.DECLINED) {
                        ActionButton(
                            stringResource(R.string.ui_action_enable_optional_ads_d2d596),
                            { onIntent(VipContract.Intent.EnableRewardedAds) },
                            enabled = !state.isAdLoadingOrShowing,
                        )
                        Text(
                            stringResource(R.string.ui_consent_not_automatic),
                            color = TextSecondary,
                        )
                    }
                    AdaptivePair(
                        first = {
                            ActionButton(
                                stringResource(R.string.ui_action_review_privacy_773346),
                                { onIntent(VipContract.Intent.ReviewPrivacyOptions) },
                                enabled = !state.isAdLoadingOrShowing,
                            )
                        },
                        second = {
                            ActionButton(
                                stringResource(R.string.ui_action_disable_ads_9acc64),
                                { onIntent(VipContract.Intent.RevokePrivacyConsent) },
                                enabled = !state.isAdLoadingOrShowing && state
                                    .consentStatus != PrivacyConsentStatus.DECLINED,
                                secondary = true,
                            )
                        },
                    )
                }
            }
        }
    }
}
