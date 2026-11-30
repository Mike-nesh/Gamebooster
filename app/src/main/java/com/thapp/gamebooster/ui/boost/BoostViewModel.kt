package com.thapp.gamebooster.ui.boost

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.thapp.gamebooster.R
import com.thapp.gamebooster.ads.vip.VipManager
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.mvi.MviViewModel
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.engines.authorization.AuthorizationInteractor
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelOrchestrator
import com.thapp.gamebooster.engines.boost.BoostActionDispatcher
import com.thapp.gamebooster.engines.session.AbMeasurementEngine
import com.thapp.gamebooster.engines.session.GameFrameSampler
import com.thapp.gamebooster.engines.session.SessionTuningEngine
import com.thapp.gamebooster.monitor.SystemMonitor
import com.thapp.gamebooster.session.SessionCoordinator
import com.thapp.gamebooster.session.extras.GameSessionExtras
import com.thapp.gamebooster.session.detection.UsageStatsReader
import com.thapp.gamebooster.ui.profiles.ActiveProfileBus
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@HiltViewModel
@Suppress("LongParameterList")
class BoostViewModel @Inject constructor(
    @ApplicationContext internal val context: Context,
    internal val coordinator: SessionCoordinator,
    internal val tuning: SessionTuningEngine,
    internal val actions: BoostActionDispatcher,
    internal val authorization: AuthorizationInteractor,
    internal val adbTunnel: AdbTunnelOrchestrator,
    internal val vip: VipManager,
    internal val monitor: SystemMonitor,
    internal val usage: UsageStatsReader,
    internal val frames: GameFrameSampler,
    internal val abEngine: AbMeasurementEngine,
    internal val gameExtras: GameSessionExtras,
) : MviViewModel<BoostContract.State, BoostContract.Intent, BoostContract.Effect>(BoostContract.State(
    gameLabel = context.getString(R.string.ui_choose_game),
    statusMessage = context.getString(R.string.boost_choose_game_and_mode),
)) {
    init {
        setState { copy(autoShieldEnabled = gameExtras.autoShieldEnabled, focusEnabled = gameExtras.focusEnabled) }
        viewModelScope.launch {
            frames.state.collectLatest { sample ->
                setState {
                    copy(
                        frameTest = if (sample.packageName == packageName) sample else GameFrameSampler.State(),
                    )
                }
            }
        }
        viewModelScope.launch {
            ActiveProfileBus.selectedProfile.collectLatest { profile ->
                setState {
                    copy(
                        packageName = profile.packageName,
                        gameLabel = profile.displayName,
                        frameTest = if (frames.state.value.packageName == profile.packageName) {
                            frames.state.value
                        } else {
                            GameFrameSampler.State()
                        },
                        actionReportsByNumber = if (packageName != profile.packageName) emptyMap(
                            ) else actionReportsByNumber,
                        abReportsByNumber = if (packageName != profile.packageName) emptyMap() else abReportsByNumber,
                        baselineSample = if (packageName != profile.packageName) null else baselineSample,
                        autoProfileEnabled = tuning.autoEnabled(profile.packageName),
                    )
                }
            }
        }
        viewModelScope.launch {
            tuning.reports.collectLatest { reports ->
                setState { copy(reports = reports, hasActiveSnapshot = tuning.pending() || actions
                    .hasPendingNormalControls()) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            uiSubscriptionCount.collectLatest { subscribers ->
                if (subscribers > 0) {
                    while (isActive) {
                        try {
                            val auth = authorization.refresh(
                                probeRoot = tuning.selectedMode == AuthorizationMode.ROOT_DIRECT,
                            )
                            val state = vip.refreshFromMemoryClock()
                            val sample = monitor.captureSnapshot()
                            setState {
                                copy(
                                    vipUnlocked = state.isUnlocked,
                                    vipRemainingFormatted = state.remainingFormatted,
                                    rootReady = auth.isRootAvailable,
                                    shellReady = auth.isShellAvailable,
                                    activeAuthorizationMode = tuning.selectedMode,
                                    supportedRefreshRates = tuning.supportedRates().map { kotlin.math.round(it)
                                        .toInt() }.distinct(),
                                    liveTempCelsius = sample.battery?.temperatureCelsius,
                                    liveRamFreeMb = sample.memory?.availableBytes?.div(1024L * 1024L),
                                    hasActiveSnapshot = tuning.pending() || actions.hasPendingNormalControls(),
                                    autoProfileEnabled = tuning.autoEnabled(packageName),
                                    actionReportsByNumber = if (!isWorking && reportGeneration >= 0 &&
                                        (reportGeneration != coordinator.generation.value ||
                                            reportRevision != tuning.revision.value))
                                        emptyMap() else actionReportsByNumber,
                                )
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            setState {
                                copy(
                                    liveTempCelsius = null,
                                    liveRamFreeMb = null,
                                    statusMessage = context.getString(R.string
                                        .message_could_not_update_telemetry_will_retry_1_s_19, error.message),
                                )
                            }
                        }
                        delay(5000)
                    }
                }
            }
        }
    }

    override fun onIntent(intent: BoostContract.Intent) {
        when (intent) {
            is BoostContract.Intent.SetAutoShield -> {
                if (currentState.isWorking) return
                if (intent.enabled && !vip.isVipEffectiveForCurrentSession) {
                    setState { copy(statusMessage = context.getString(R.string.gb3_shield_vip_required)) }
                    return
                }
                gameExtras.autoShieldEnabled = intent.enabled
                setState { copy(autoShieldEnabled = intent.enabled) }
            }
            is BoostContract.Intent.SetFocus -> {
                if (currentState.isWorking) return
                gameExtras.focusEnabled = intent.enabled
                setState { copy(focusEnabled = intent.enabled) }
            }
            else -> handleBoostIntent(intent)
        }
    }

    internal fun publishAction(number: Int, pkg: String, report: OperationReport) {
        val generation = coordinator.generation.value
        val revision = tuning.revision.value
        setState {
            if (packageName != pkg) {
                this
            } else {
                copy(
                    actionReportsByNumber = actionReportsByNumber + (number to report),
                    reportGeneration = generation,
                    reportRevision = revision,
                    statusMessage = report.newState,
                    reports = listOf(report) + reports.take(19),
                    hasActiveSnapshot = tuning.pending() || actions.hasPendingNormalControls(),
                )
            }
        }
    }

    internal fun requireUsage() {
        check(usage.hasUsageAccess()) {
            context.getString(R.string.message_grant_usage_access_in_permissions_to_detect_when_the_ga_20)
        }
    }
}
