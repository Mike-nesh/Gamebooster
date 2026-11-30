package com.thapp.gamebooster.ui.permissions

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.os.Process
import android.provider.Settings
import androidx.lifecycle.viewModelScope
import com.thapp.gamebooster.R
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import com.thapp.gamebooster.core.mvi.MviViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PermissionsUiState(
    val items: List<PermissionUiModel> = emptyList(),
) : com.thapp.gamebooster.core.mvi.UiState

sealed interface PermissionsIntent : com.thapp.gamebooster.core.mvi.UiIntent {
    data object Refresh : PermissionsIntent
    data class OpenSystemSettings(val permissionId: PermissionId) : PermissionsIntent
}

sealed interface PermissionsEffect : com.thapp.gamebooster.core.mvi.UiEffect {
    data class LaunchSystemSettings(val permissionId: PermissionId) : PermissionsEffect
}

@HiltViewModel
class PermissionsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatcherProvider: DispatcherProvider,
) : MviViewModel<PermissionsUiState, PermissionsIntent, PermissionsEffect>(
    initialState = PermissionsUiState(),
) {

    init {
        onIntent(PermissionsIntent.Refresh)
    }

    override fun onIntent(intent: PermissionsIntent) {
        when (intent) {
            PermissionsIntent.Refresh -> refresh()
            is PermissionsIntent.OpenSystemSettings -> {
                emitEffect(PermissionsEffect.LaunchSystemSettings(intent.permissionId))
            }
        }
    }

    private fun refresh() {
        viewModelScope.launch {
            val items = withContext(dispatcherProvider.io) {
                buildPermissionItems()
            }
            setState { copy(items = items) }
        }
    }

    private fun buildPermissionItems(): List<PermissionUiModel> {
        return listOf(
            PermissionUiModel(
                id = PermissionId.OVERLAY,
                titleRes = R.string.permission_overlay_title,
                descriptionRes = R.string.permission_overlay_description,
                status = if (Settings.canDrawOverlays(context)) {
                    PermissionStatus.GRANTED
                } else {
                    PermissionStatus.NOT_GRANTED
                },
                canOpenSystemSettings = true,
            ),
            PermissionUiModel(
                id = PermissionId.USAGE_ACCESS,
                titleRes = R.string.permission_usage_access_title,
                descriptionRes = R.string.permission_usage_access_description,
                status = if (hasUsageAccess()) {
                    PermissionStatus.GRANTED
                } else {
                    PermissionStatus.NOT_GRANTED
                },
                canOpenSystemSettings = true,
            ),
            PermissionUiModel(
                id = PermissionId.DO_NOT_DISTURB,
                titleRes = R.string.permission_dnd_title,
                descriptionRes = R.string.permission_dnd_description,
                status = if (hasDoNotDisturbAccess()) {
                    PermissionStatus.GRANTED
                } else {
                    PermissionStatus.NOT_GRANTED
                },
                canOpenSystemSettings = true,
            ),
        )
    }

    private fun hasUsageAccess(): Boolean {
        val appOpsManager = context.getSystemService(AppOpsManager::class.java)
            ?: return false

        val mode = appOpsManager.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )

        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun hasDoNotDisturbAccess(): Boolean {
        val notificationManager = context.getSystemService(
            NotificationManager::class.java,
        ) ?: return false

        return notificationManager.isNotificationPolicyAccessGranted
    }
}
