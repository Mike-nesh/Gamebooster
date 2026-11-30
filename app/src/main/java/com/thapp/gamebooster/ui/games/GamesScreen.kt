// RUTA EXACTA: app/src/main/java/com/thapp/gamebooster/ui/games/GamesScreen.kt
package com.thapp.gamebooster.ui.games

import androidx.compose.ui.res.pluralStringResource

import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.AdaptivePair
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterGlyph
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.design.GlyphIcon
import com.thapp.gamebooster.ui.design.HeroPanel
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.ScreenHeading
import com.thapp.gamebooster.ui.design.SectionHeading
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope

@Composable
@Suppress("FunctionNaming")
fun GamesRoute(
    onOpenBoostForPackage: (String) -> Unit,
    onOpenProfiles: () -> Unit,
    viewModel: GamesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    GamesScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onOpenBoostForPackage = { packageName ->
            val label = state.displayedGames.firstOrNull { it.packageName == packageName }?.label ?: packageName
            scope.launch {
                if (viewModel.selectForBoost(packageName, label)) onOpenBoostForPackage(packageName)
            }
        },
        onOpenProfiles = onOpenProfiles,
    )
}

@Composable
@Suppress("FunctionNaming")
fun GamesScreen(
    state: GamesContract.State,
    onIntent: (GamesContract.Intent) -> Unit,
    onOpenBoostForPackage: (String) -> Unit,
    onOpenProfiles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.showAddHiddenAppDialog) AddGameDialog(state, onIntent)
    BoosterFeed(modifier, minCardWidth = 240.dp) {
        fullItem("heading") {
            ScreenHeading(
                stringResource(R.string.ui_action_your_collection_bab724),
                stringResource(R.string.ui_action_game_library_f9743a),
                stringResource(R.string.ui_action_choose_a_game_and_prepare_your_settings_se_51ea77),
            )
        }
        fullItem("search") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = { onIntent(GamesContract.Intent.UpdateSearchQuery(it)) },
                    label = { Text(stringResource(R.string.ui_search_game)) },
                    singleLine = true,
                    leadingIcon = { GlyphIcon(BoosterGlyph.SEARCH) },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                AdaptivePair(
                    first = {
                        ActionButton(
                            stringResource(R.string.ui_action_add_manually_71ac5f),
                            { onIntent(GamesContract.Intent.OpenAddHiddenAppDialog) },
                        )
                    },
                    second = {
                        ActionButton(stringResource(R.string.ui_action_profile_manager_4a107c), onOpenProfiles,
                            secondary = true)
                    },
                )
                if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                ChoiceFlow {
                    StatusPill(pluralStringResource(R.plurals.ui_action_1_s_installed_titles_411eff, state
                        .displayedGames.size, state.displayedGames.size))
                    TextButton(
                        onClick = { onIntent(GamesContract.Intent.Refresh) },
                        enabled = !state.isLoading,
                    ) {
                        Text(stringResource(R.string.ui_refresh_library), color = BoosterCyan)
                    }
                }
            }
        }
        if (state.activeSessionPackage != null) {
            fullItem("active") {
                HeroPanel {
                    ChoiceFlow {
                        StatusPill(stringResource(R.string.ui_action_active_session_c8e62b), BoosterGreen)
                    }
                    Text(
                        state.displayedGames.firstOrNull { it.packageName == state.activeSessionPackage }?.label
                            ?: state.activeSessionPackage,
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    ActionButton(
                        stringResource(R.string.ui_action_end_session_and_restore_settings_f812f1),
                        { onIntent(GamesContract.Intent.StopActiveSession) },
                        secondary = true,
                    )
                }
            }
        }
        state.statusMessage?.let { fullItem("status") { Notice(it) } }
        if (state.displayedGames.isEmpty() && !state.isLoading) {
            fullItem("empty") {
                BoosterPanel {
                    GlyphIcon(BoosterGlyph.GAME, Modifier.size(40.dp))
                    SectionHeading(
                        if (state.searchQuery.isBlank()) stringResource(R.string
                            .screen_collection_empty) else stringResource(R.string.screen_no_matches),
                        if (state.searchQuery.isBlank()) {
                            stringResource(R.string.screen_collection_hint)
                        } else {
                            stringResource(R.string.screen_search_hint)
                        },
                    )
                    ActionButton(
                        stringResource(R.string.ui_action_select_a_game_45b066),
                        { onIntent(GamesContract.Intent.OpenAddHiddenAppDialog) },
                    )
                }
            }
        }
        items(state.displayedGames, key = { it.packageName }) { game ->
            GameCard(
                game = game,
                busy = state.isLoading,
                active = state.activeSessionPackage == game.packageName,
                actions = GameCardActions(
                    onPlay = { onIntent(GamesContract.Intent.StartSessionAndLaunch(game)) },
                    onConfigure = { onOpenBoostForPackage(game.packageName) },
                    onRemove = {
                        onIntent(GamesContract.Intent.RemoveManualGamePackage(game.packageName))
                    },
                ),
            )
        }
    }
}

