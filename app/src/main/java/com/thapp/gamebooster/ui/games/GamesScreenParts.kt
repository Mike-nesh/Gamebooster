package com.thapp.gamebooster.ui.games

import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.OutlinedCard
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterGlyph
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.GlyphIcon
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.CyberCardElevated
import com.thapp.gamebooster.ui.theme.CyberSurface
import com.thapp.gamebooster.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue

@Composable
@Suppress("FunctionNaming")
internal fun GameCard(
    game: InstalledGame,
    busy: Boolean,
    active: Boolean,
    actions: GameCardActions,
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, game.packageName) {
        value = withContext(Dispatchers.IO) { loadAppIconBitmap(context, game.packageName) }
    }
    BoosterPanel {
        Surface(shape = MaterialTheme.shapes.medium, color = CyberCardElevated) {
            Box(
                Modifier.fillMaxWidth().background(
                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                        listOf(CyberCardElevated, BoosterCyan.copy(alpha = .12f), CyberCardElevated),
                    ),
                ).padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                bitmap?.let {
                    Image(
                        it,
                        contentDescription = game.label,
                        modifier = Modifier.size(60.dp),
                        contentScale = ContentScale.Fit,
                    )
                } ?: GlyphIcon(BoosterGlyph.GAME, Modifier.size(32.dp))
            }
        }
        Text(game.label, style = MaterialTheme.typography.titleLarge)
        if (active) {
            com.thapp.gamebooster.ui.design.StatusPill(
                stringResource(R.string.ui_action_active_session_c8e62b),
                BoosterCyan,
            )
        }
        Text(
            if (game.isManuallyAdded) stringResource(R.string.screen_added_manually) else stringResource(R
                .string.screen_installed_game),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        ActionButton(
            stringResource(R.string.ui_action_configure_boost_58bcd3),
            actions.onConfigure,
            enabled = !busy,
        )
        ActionButton(
            stringResource(R.string.ui_action_play_06d92a),
            actions.onPlay,
            enabled = !busy,
            secondary = true,
        )
        if (game.isManuallyAdded) {
            TextButton(actions.onRemove, enabled = !busy) {
                Text(stringResource(R.string.ui_remove_from_collection), color = TextSecondary)
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
internal fun AddGameDialog(state: GamesContract.State, onIntent: (GamesContract.Intent) -> Unit) {
    var manual by rememberSaveable { mutableStateOf(false) }
    val close = { onIntent(GamesContract.Intent.DismissAddHiddenAppDialog) }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .padding(12.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .fillMaxHeight(.94f),
            shape = MaterialTheme.shapes.large,
            color = CyberSurface,
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "title") { Text(stringResource(R.string.ui_add_game), style = MaterialTheme
                    .typography.titleLarge) }
                item(key = "close") { ActionButton(stringResource(R.string.ui_action_close_selector_20c0e2),
                    close, secondary = true) }
                item(key = "search") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.ui_choose_installed_app), color = TextSecondary)
                        OutlinedTextField(
                            value = state.hiddenAppSearchQuery,
                            onValueChange = { onIntent(GamesContract.Intent.UpdateHiddenAppSearchQuery(it)) },
                            label = { Text(stringResource(R.string.ui_search_app)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton({ manual = !manual }) {
                            Text(if (manual) stringResource(R.string.ui_hide_manual_entry) else stringResource(R
                                .string.ui_add_package))
                        }
                    }
                }
                if (manual) {
                    item(key = "manual") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = state.customPackageInput,
                                onValueChange = { onIntent(GamesContract.Intent.UpdateCustomPackageInput(it)) },
                                label = { Text(stringResource(R.string.ui_package_name)) },
                                placeholder = { Text(stringResource(R.string.ui_example_game_package)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            ActionButton(
                                stringResource(R.string.ui_action_add_this_package_7b7d44),
                                { onIntent(GamesContract.Intent.AddHiddenAppPackage(state.customPackageInput)) },
                                enabled = state.customPackageInput.contains("."),
                            )
                        }
                    }
                }
                if (state.hiddenNonGameApps.isEmpty()) {
                    item(key = "empty") {
                        Notice(stringResource(R.string.ui_action_no_apps_found_change_the_search_or_enter_a_24aa6c))
                    }
                }
                items(state.hiddenNonGameApps, key = { it.packageName }) { app ->
                    OutlinedCard(
                        onClick = { onIntent(GamesContract.Intent.AddHiddenAppPackage(app.packageName)) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(app.label, style = MaterialTheme.typography.titleSmall)
                            Text(app.packageName, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.ui_add_to_collection), color = BoosterCyan, style =
                                MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

private fun loadAppIconBitmap(
    context: Context,
    packageName: String,
): ImageBitmap? {
    return runCatching {
        val drawable: Drawable = context.packageManager.getApplicationIcon(packageName)
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return@runCatching drawable.bitmap.asImageBitmap()
        }
        val width = 128
        val height = 128
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        bitmap.asImageBitmap()
    }.getOrNull()
}
