package com.thapp.gamebooster.ui.boost

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.measurement.AbComparisonReport
import com.thapp.gamebooster.core.measurement.TelemetrySample
import com.thapp.gamebooster.core.mvi.UiEffect
import com.thapp.gamebooster.core.mvi.UiIntent
import com.thapp.gamebooster.core.mvi.UiState
import com.thapp.gamebooster.core.result.OperationReport

object BoostContract {
    data class State(
        val packageName: String = "com.thapp.gamebooster.default",
        val gameLabel: String = "",
        val activeAuthorizationMode: AuthorizationMode = AuthorizationMode.NORMAL,
        val shellReady: Boolean = false,
        val rootReady: Boolean = false,
        val vipUnlocked: Boolean = false,
        val vipRemainingFormatted: String = "0s",
        val liveTempCelsius: Float? = null,
        val liveRamFreeMb: Long? = null,
        val frameTest: com.thapp.gamebooster.engines.session.GameFrameSampler.State = com.thapp.gamebooster
            .engines.session.GameFrameSampler.State(),
        val supportedRefreshRates: List<Int> = emptyList(),
        val autoProfileEnabled: Boolean = false,
        val autoShieldEnabled: Boolean = false,
        val focusEnabled: Boolean = false,
        val isWorking: Boolean = false,
        val workingActionNumber: Int? = null,
        val hasActiveSnapshot: Boolean = false,
        val statusMessage: String = "",
        val reportGeneration: Long = -1L,
        val reportRevision: Long = -1L,
        val actionReportsByNumber: Map<Int, OperationReport> = emptyMap(),
        val baselineSample: TelemetrySample? = null,
        val abReportsByNumber: Map<Int, AbComparisonReport> = emptyMap(),
        val reports: List<OperationReport> = emptyList(),
    ) : UiState

    sealed interface Intent : UiIntent {
        data class SelectAuthorizationMode(val mode: AuthorizationMode) : Intent
        data class ExecuteCatalogAction(val actionNumber: Int, val value: String? = null,
            val manualConfirmed: Boolean = false) : Intent
        data object CaptureBaselineSample : Intent
        data class EvaluateAbForAction(val actionNumber: Int) : Intent
        data class TurnOffAction(val actionNumber: Int) : Intent
        data object MeasureFrames : Intent
        data class SetAutoShield(val enabled: Boolean) : Intent
        data class SetFocus(val enabled: Boolean) : Intent
        data object OptimizeGameNow : Intent
        data object RestoreSnapshotNow : Intent
    }
    sealed interface Effect : UiEffect
}
