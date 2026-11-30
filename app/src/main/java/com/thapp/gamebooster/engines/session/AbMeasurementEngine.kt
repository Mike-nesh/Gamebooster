package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.measurement.AbBenchmarkEvaluator
import com.thapp.gamebooster.core.measurement.AbComparisonReport
import com.thapp.gamebooster.core.measurement.TelemetrySample
import com.thapp.gamebooster.monitor.SystemMonitor
import com.thapp.gamebooster.privileged.root.RootEngine
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.infrastructure.adb_wireless.RemoteInputPairingService
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AbMeasurementEngine @Inject constructor(
    private val monitor: SystemMonitor,
    private val frames: GameFrameSampler,
    private val tuning: SessionTuningEngine,
    private val directAdb: RemoteInputPairingService,
    private val root: RootEngine,
) {
    suspend fun hasFrameTimePrivilege(): Boolean = when (tuning.selectedMode) {
        AuthorizationMode.SHELL_LEGACY, AuthorizationMode.SHELL_TLS ->
            directAdb.pairingState.value is AdbPairingState.Connected
        AuthorizationMode.ROOT_DIRECT -> root.isAvailable()
        else -> false
    }

    suspend fun captureSample(pkg: String): TelemetrySample {
        val privileged = hasFrameTimePrivilege()
        val snapshot = monitor.captureSnapshot()
        val samplerState = frames.state.value
        val matchingCompletedSession = !samplerState.running && samplerState.packageName == pkg
        val latestWindow = if (privileged && matchingCompletedSession &&
            samplerState.measuredAtMillis != null) {
            samplerState.samples.lastOrNull()
        } else null
        // A monitor maximum is not a p95/p99 percentile. Use only an actual
        // SurfaceFlinger measurement window; missing windows remain unavailable.
        return AbBenchmarkEvaluator.fromFrameWindow(
            window = latestWindow,
            temperatureCelsius = snapshot.battery?.temperatureCelsius,
            batteryCurrentUa = snapshot.battery?.currentMicroAmps,
            batteryLevelPercent = snapshot.battery?.levelPercent,
            hasFrameTimePrivilege = privileged,
            capturedAtMillis = if (latestWindow != null) {
                samplerState.measuredAtMillis ?: snapshot.capturedAtMillis
            } else snapshot.capturedAtMillis,
        )
    }

    suspend fun evaluateAction(
        actionNumber: Int,
        actionTitle: String,
        pkg: String,
        baseline: TelemetrySample?,
    ): AbComparisonReport {
        val current = captureSample(pkg)
        // Two historical windows are not necessarily before/after this action.
        // Without an explicit baseline, evaluating the same reading twice must
        // stay inconclusive rather than manufacturing a timestamp or improvement.
        return AbBenchmarkEvaluator.evaluate(
            actionNumber, actionTitle, baseline ?: current, current,
        )
    }
}
