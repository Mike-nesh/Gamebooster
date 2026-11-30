package com.thapp.gamebooster.ui.tools

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.monitor.overlay.OverlayPermissionHelper
import com.thapp.gamebooster.ui.design.PowerSwitch
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.runtime.getValue

@Composable
@Suppress("FunctionNaming")
fun WorkspaceSettingsRoute(
viewModel: ToolsViewModel = hiltViewModel(),
) {
val context = LocalContext.current
val uiState by viewModel.uiState.collectAsStateWithLifecycle()
val lifecycleOwner = LocalLifecycleOwner.current

DisposableEffect(lifecycleOwner, viewModel) {
    val observer = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
            viewModel.onIntent(ToolsIntent.Refresh)
        }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
}

LaunchedEffect(viewModel) {
    viewModel.uiEffect.collect { effect ->
        when (effect) {
            ToolsEffect.OpenOverlayPermissionSettings ->
                OverlayPermissionHelper.openPermissionSettings(context)
            ToolsEffect.OpenNotificationSettings -> {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
                }
                try {
                    context.startActivity(intent)
                } catch (_: Exception) {
                    viewModel.onIntent(ToolsIntent.Refresh)
                }
            }
        }
    }
}

WorkspaceSettingsScreen(uiState, viewModel::onIntent)
}

@Composable
@Suppress("FunctionNaming")
internal fun SettingToggle(
title: String,
description: String,
checked: Boolean,
onChange: (Boolean) -> Unit,
) {
Row(
Modifier
.fillMaxWidth()
.toggleable(checked, role = Role.Switch, onValueChange = onChange)
.padding(vertical = 8.dp),
verticalAlignment = Alignment.CenterVertically,
horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
Text(title, style = MaterialTheme.typography.titleMedium)
Text(description, color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
}
PowerSwitch(checked = checked, onCheckedChange = onChange)
}
}
