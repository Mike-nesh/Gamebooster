// RUTA EXACTA: app/src/main/java/com/thapp/gamebooster/engines/session/GameFrameSampler.kt
package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.R

import com.thapp.gamebooster.ads.vip.VipManager
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.command.FrameWindow
import com.thapp.gamebooster.core.command.SurfaceFrameParser
import com.thapp.gamebooster.monitor.FrameProbeGate
import com.thapp.gamebooster.privileged.command.CommandParser
import com.thapp.gamebooster.privileged.root.RootEngine
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbLocalTransport
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.infrastructure.adb_wireless.RemoteInputPairingService
import com.thapp.gamebooster.session.GameSessionManager
import com.thapp.gamebooster.session.SessionCoordinator
import com.thapp.gamebooster.session.SessionState
import com.thapp.gamebooster.session.detection.UsageStatsReader
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Singleton
class GameFrameSampler @Inject constructor(
    @param:dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val scope: CoroutineScope,
    private val tuning: SessionTuningEngine,
    private val root: RootEngine,
    private val adb: AdbLocalTransport,
    private val adbPairing: RemoteInputPairingService,
    private val usage: UsageStatsReader,
    private val vip: VipManager,
    private val probes: FrameProbeGate,
    private val coordinator: SessionCoordinator,
    private val sessions: GameSessionManager,
) {
    data class State(
        val running: Boolean = false,
        val message: String = "",
        val packageName: String? = null,
        val samples: List<FrameWindow> = emptyList(),
        val measuredAtMillis: Long? = null,
    )

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var epoch = 0L

    @Synchronized
    private fun publish(owner: Long, value: State) {
        if (owner == epoch) mutableState.value = value
    }

    suspend fun requireAvailable() {
        check(vip.isVipEffectiveForCurrentSession) { context.getString(R.string
            .measurement_message_an_active_vip_session_is_required_to_start_measuring_1) }
        when (tuning.selectedMode) {
            AuthorizationMode.ROOT_DIRECT -> check(root.isAvailable()) { context.getString(R.string
                .measurement_message_root_is_unavailable_2) }
            AuthorizationMode.SHELL_LEGACY, AuthorizationMode.SHELL_TLS ->
                check(adbPairing.pairingState.value is AdbPairingState.Connected) {
                context.getString(R.string.measurement_message_authorize_shell_or_root_before_measuring_3)
            }
            else -> error(context.getString(R.string
                .measurement_message_select_shell_or_root_for_game_frames_4))
        }
        check(usage.hasUsageAccess()) { context.getString(R.string
            .measurement_message_grant_usage_access_before_measuring_5) }
    }

    @Synchronized
    fun start(pkg: String) {
        if (job?.isActive == true) return
        val owner = ++epoch
        val previous = mutableState.value.samples.takeIf { mutableState.value.packageName == pkg }.orEmpty()
        val mode = tuning.selectedMode
        val generation = coordinator.generation.value
        val revision = tuning.revision.value
        val started = (sessions.sessionState.value as? SessionState.Active)?.startedAtMillis
        publish(owner, State(true, context.getString(R.string
            .measurement_message_preparing_for_4_seconds_the_full_window_lasts_about_20_6), pkg, previous))
        job = scope.launch(Dispatchers.IO) {
            try {
                requireAvailable()
                fun validSession(): Boolean {
                    val session = sessions.sessionState.value as? SessionState.Active
                    return coordinator.generation.value == generation &&
                            tuning.revision.value == revision &&
                            tuning.selectedMode == mode &&
                            session != null &&
                            session.packageName == pkg &&
                            session.startedAtMillis == started
                }
                check(validSession()) { context.getString(R.string
                    .measurement_message_no_stable_session_is_available_for_this_test_7) }
                coroutineScope {
                    val measurementScope = this
                    val watcher = launch {
                        combine(coordinator.generation, tuning.revision, sessions.sessionState) { _, _, _ ->
                            validSession() }
                            .first { !it }
                        measurementScope.cancel(CancellationException(context.getString(R.string
                            .measurement_message_the_session_changed_or_ended_sample_discarded_8)))
                    }
                    try {
                        probes.measurement {
                            suspend fun read(command: String): String {
                                check(validSession()) { context.getString(R.string
                                    .measurement_message_the_session_or_its_settings_changed_9) }
                                val typed = requireNotNull(CommandParser.parse(command))
                                val result = if (mode == AuthorizationMode.ROOT_DIRECT) {
                                    val report = root.execute(typed, 2000L)
                                    report.isSuccess to report.stdout
                                } else {
                                    val connected = adbPairing.pairingState.value as? AdbPairingState.Connected
                                        ?: error("ADB TLS no está conectado.")
                                    val report = adb.executeReadOnly(connected.port, typed, 2000L)
                                    (report.exitCode == 0) to report.output
                                }
                                check(result.first) { context.getString(R.string
                                    .measurement_message_could_not_query_surfaceflinger_frames_10) }
                                check(validSession()) { context.getString(R.string
                                    .measurement_message_the_session_changed_during_the_reading_11) }
                                return result.second
                            }
                            delay(4000)
                            val candidates = SurfaceFrameParser.candidateLayersForPackage(
                                read("dumpsys SurfaceFlinger --list"),
                                pkg,
                            ).take(4)
                            check(candidates.isNotEmpty()) { context.getString(R.string
                                .measurement_message_no_surfaceview_surface_was_found_for_the_game_13) }

                            var selectedCommand: String? = null
                            var last = 0L
                            for (layer in candidates) {
                                val cmd = SurfaceFrameParser.latencyCommand(layer)
                                val ts = SurfaceFrameParser.timestamps(read(cmd)).lastOrNull()
                                if (ts != null) {
                                    selectedCommand = cmd
                                    last = ts
                                    break
                                }
                            }
                            val command = selectedCommand ?: error(context.getString(R.string
                                .measurement_message_no_valid_timestamps_on_the_game_surface_14))
                            val start = System.nanoTime()
                            check(last in (start - 5_000_000_000L)..start) {
                                context.getString(R.string
                                    .measurement_message_initial_timestamps_are_stale_or_use_a_different_clock_m_15)
                            }
                            val frames = sortedSetOf<Long>()
                            do {
                                delay(500)
                                val foreground = usage.readForegroundPackage() as? UsageStatsReader
                                    .ForegroundAppResult.Found
                                val stillVisible = foreground?.packageName == pkg || usage.isPackageVisible(pkg)
                                check(stillVisible) { context.getString(R.string
                                    .measurement_message_the_game_left_the_foreground_sample_discarded_16) }
                                val batch = SurfaceFrameParser.timestamps(read(command))
                                check(batch.size < 120 || batch.first() <= last) { context.getString(R.string
                                    .measurement_message_incomplete_buffer_sample_discarded_17) }
                                frames.addAll(batch.filter { it > start })
                                batch.lastOrNull()?.let { last = it }
                            } while (System.nanoTime() - start < 20_000_000_000L)
                            val end = System.nanoTime()
                            check(validSession()) { context.getString(R.string
                                .measurement_message_the_session_changed_sample_discarded_18) }
                            val result = SurfaceFrameParser.summarize(frames, start, end) ?: error(context
                                .getString(R.string.measurement_message_invalid_measurement_window_19))
                            publish(
                                owner,
                                State(
                                    false,
                                    context.getString(R.string
                                        .measurement_message_fps_covers_the_entire_window_including_intervals_withou_20),
                                    pkg,
                                    (previous + result).takeLast(2),
                                    measuredAtMillis = System.currentTimeMillis(),
                                ),
                            )
                        }
                    } finally {
                        watcher.cancel()
                    }
                }
            } catch (cancelled: CancellationException) {
                publish(owner, State(false, cancelled.message ?: context.getString(R.string
                    .measurement_message_measurement_invalidated_21), pkg, previous))
                throw cancelled
            } catch (error: Exception) {
                publish(owner, State(false, error.message ?: context.getString(R.string
                    .measurement_message_measurement_unavailable_22), pkg, previous))
            }
        }
    }
}
