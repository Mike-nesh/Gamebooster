package com.thapp.gamebooster.ui.diagnostics

import com.thapp.gamebooster.compat.model.AuthorizationState
import com.thapp.gamebooster.compat.model.DeviceProfile
import com.thapp.gamebooster.compat.model.OemCompatibility
import com.thapp.gamebooster.core.mvi.UiEffect
import com.thapp.gamebooster.core.mvi.UiIntent
import com.thapp.gamebooster.core.mvi.UiState

sealed interface DiagnosticsUiState : UiState {

    data object Loading : DiagnosticsUiState

    data class Success(
        val deviceProfile: DeviceProfile,
        val authorizationState: AuthorizationState,
        val oemCompatibility: OemCompatibility,
        val networkBackend: com.thapp.gamebooster.compat.model.NetworkBackendStatus? = null,
    ) : DiagnosticsUiState

    data class Error(
        val message: String,
    ) : DiagnosticsUiState
}

sealed interface DiagnosticsIntent : UiIntent {
    data object Load : DiagnosticsIntent
    data object Retry : DiagnosticsIntent
}

sealed interface DiagnosticsEffect : UiEffect {
    data class ShowMessage(val message: String) : DiagnosticsEffect
}
