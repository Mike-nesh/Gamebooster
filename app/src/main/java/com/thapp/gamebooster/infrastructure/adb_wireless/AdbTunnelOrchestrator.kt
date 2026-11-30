package com.thapp.gamebooster.infrastructure.adb_wireless

import android.os.Build
import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import com.thapp.gamebooster.ads.vip.VipManager
import com.thapp.gamebooster.infrastructure.adb_wireless.handoff.AdbShellBridgeRegistry
import com.thapp.gamebooster.privileged.adb.AdbShellBootstrapper
import com.thapp.gamebooster.privileged.adb.IAdbPrivilegedService
import com.thapp.gamebooster.session.GameSessionManager
import com.thapp.gamebooster.session.SessionState
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

// ADB pairing and shell Binder constraints are stable transport policy.
private const val MIN_ADB_TCP_PORT = 1_024
private const val MAX_ADB_TCP_PORT = 65_535
private const val CONNECTED_POLL_INTERVAL_MS = 4_000L
private const val IDLE_POLL_INTERVAL_MS = 15_000L
private const val SHELL_TOKEN_BYTES = 32
private const val SHELL_BINDER_HANDSHAKE_TIMEOUT_MS = 12_000L
private const val ANDROID_SHELL_UID = 2_000
private const val MAX_SHELL_CAPABILITIES = 32
private const val MAX_BOOTSTRAP_RETRIES = 4
private const val MAX_BOOTSTRAP_BACKOFF_MS = 20_000L
private const val BASE_BOOTSTRAP_BACKOFF_MS = 800L


sealed interface AdbTunnelState {
    data object Inactive : AdbTunnelState
    data object VipRequired : AdbTunnelState
    data object PairingRequired : AdbTunnelState
    data class Starting(val port: Int) : AdbTunnelState
    data class Ready(val port: Int, val generation: Long, val capabilities: List<String>) : AdbTunnelState
    data class VipGrace(val gamePackage: String) : AdbTunnelState
    data class Recovering(val attempt: Int) : AdbTunnelState
    data class RestorationPending(val reason: String) : AdbTunnelState
    data class Failed(val reason: String) : AdbTunnelState
}

/**
 * An app-scoped ADB -> app_process -> shell Binder owner.
 *
 * No privilege is obtained by this class: user-verified ADB TLS connectivity
 * and a valid VIP grant are prerequisites. Runtime settings are not changed
 * when establishing a tunnel. Binder death is observed through linkToDeath
 * inside AdbShellBridgeRegistry, then recovery is bounded and backoff-limited.
 */
@Singleton
class AdbTunnelOrchestrator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val pairing: RemoteInputPairingService,
    private val discovery: AdbMdnsDiscoveryManager,
    private val bootstrapper: AdbShellBootstrapper,
    private val vip: VipManager,
    private val sessions: GameSessionManager,
    private val applicationScope: CoroutineScope,
) {
    private val mutex = Mutex()
    private val stateMutable = MutableStateFlow<AdbTunnelState>(AdbTunnelState.Inactive)
    val state = stateMutable.asStateFlow()
    private val random = SecureRandom()
    @Volatile private var requested = false
    @Volatile private var desiredPort: Int? = null
    @Volatile private var bootstrapping = false
    @Volatile private var retryAttempt = 0
    private var retryJob: Job? = null
    private var graceGame: String? = null
    private var optimizationSession = -1L
    private var optimizedGame: String? = null

    init {
        applicationScope.launch(Dispatchers.IO) {
            AdbShellBridgeRegistry.service.collect { binder ->
                if (binder == null && requested && !bootstrapping) scheduleRecovery()
            }
        }
        applicationScope.launch(Dispatchers.IO) {
            sessions.sessionState.collect {
                if (requested) reconcileSessionAndVip()
            }
        }
        applicationScope.launch(Dispatchers.IO) {
            discovery.services.collect { services ->
                if (!requested || bootstrapping ||
                    AdbShellBridgeRegistry.service.value != null) return@collect
                val available = services.asSequence()
                    .filterNot { it.pairing }
                    .map { it.port }
                    .filter { it in MIN_ADB_TCP_PORT..MAX_ADB_TCP_PORT }
                    .firstOrNull { it != desiredPort } ?: return@collect
                applicationScope.launch(Dispatchers.IO) {
                    mutex.withLock {
                        if (!requested || bootstrapping ||
                            AdbShellBridgeRegistry.service.value != null ||
                            !hasVipOrActiveGrace()) return@withLock
                        if (reconnectAdb(available)) {
                            desiredPort = available
                            retryAttempt = 0
                            bootstrapLocked(available)
                        }
                    }
                }
            }
        }
        applicationScope.launch(Dispatchers.IO) {
            while (isActive) {
                if (requested || stateMutable.value is AdbTunnelState.RestorationPending) {
                    reconcileSessionAndVip()
                    delay(CONNECTED_POLL_INTERVAL_MS)
                } else delay(IDLE_POLL_INTERVAL_MS)
            }
        }
    }

    /**
     * Explicit user action after Android's own ADB pairing/authorization UI.
     * The ADB transport has already confirmed "id -u == 2000".
     */
    suspend fun connectAfterVerifiedPairing(port: Int): Boolean = mutex.withLock {
        require(port in MIN_ADB_TCP_PORT..MAX_ADB_TCP_PORT)
        if (!vip.refreshFromMemoryClock().isUnlocked) {
            stateMutable.value = AdbTunnelState.VipRequired
            return@withLock false
        }
        val paired = pairing.pairingState.value as? AdbPairingState.Connected
        if (paired?.port != port) {
            stateMutable.value = AdbTunnelState.PairingRequired
            return@withLock false
        }
        if (AdbShellBridgeRegistry.service.value?.asBinder()?.isBinderAlive == true) {
            requested = true
            desiredPort = port
            return@withLock true
        }
        requested = true
        desiredPort = port
        retryAttempt = 0
        when (val active = sessions.sessionState.value) {
            is SessionState.Active -> graceGame = active.packageName
            is SessionState.Ending -> graceGame = active.packageName
            SessionState.Idle -> Unit
        }
        discovery.start()
        bootstrapLocked(port)
    }

    private suspend fun bootstrapLocked(port: Int): Boolean {
        if (!requested || bootstrapping || !hasVipOrActiveGrace()) return false
        bootstrapping = true
        stateMutable.value = AdbTunnelState.Starting(port)
        val tokenBytes = ByteArray(SHELL_TOKEN_BYTES)
        random.nextBytes(tokenBytes)
        val token = try {
            Base64.encodeToString(tokenBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        } finally {
            tokenBytes.fill(0)
        }
        val generation = AdbShellBridgeRegistry.expect(token)
        return try {
            val apk = context.applicationInfo.sourceDir
                ?: error("Installed APK path is unavailable")
            val started = bootstrapper.launch(
                port, apk, Process.myUid(), generation, token,
            )
            check(started) { "ADB rejected the shell bootstrap" }
            val connected = withTimeoutOrNull(SHELL_BINDER_HANDSHAKE_TIMEOUT_MS) {
                AdbShellBridgeRegistry.service.filterNotNull().first {
                    it.sessionGeneration == generation && it.serverUid == ANDROID_SHELL_UID &&
                        it.ping(generation)
                }
            } ?: error("Timed out awaiting authenticated shell Binder")
            val capabilities = connected.capabilities.toList().take(MAX_SHELL_CAPABILITIES)
            retryAttempt = 0
            optimizationSession = -1L
            optimizedGame = null
            stateMutable.value = AdbTunnelState.Ready(port, generation, capabilities)
            true
        } catch (cancelled: CancellationException) {
            AdbShellBridgeRegistry.revoke()
            throw cancelled
        } catch (error: Exception) {
            AdbShellBridgeRegistry.revoke()
            stateMutable.value = AdbTunnelState.Failed(
                "No se pudo iniciar el servidor shell: " + error.javaClass.simpleName,
            )
            false
        } finally {
            bootstrapping = false
        }
    }

    /**
     * User-requested game mode, never applied on connect. Only the firmware's
     * supported, journaled operation is used; all failures trigger rollback.
     */
    suspend fun applyGamePerformanceMode(packageName: String): Boolean = mutex.withLock {
        if (!requested || !hasVipOrActiveGrace() || !packageName.matches(
                Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
            )) return@withLock false
        val active = sessions.sessionState.value
        val current = (active as? SessionState.Active)?.packageName
            ?: (active as? SessionState.Ending)?.packageName
        if (current != packageName) return@withLock false
        val service = AdbShellBridgeRegistry.service.value ?: return@withLock false
        if (optimizationSession > 0) return@withLock false
        try {
            if (!service.isSupported("read-game-mode")) return@withLock false
            val id = service.beginOptimizationSession(packageName, service.sessionGeneration)
            if (id <= 0) return@withLock false
            optimizationSession = id
            if (service.setGamePerformanceMode(packageName, 2)) {
                optimizedGame = packageName
                return@withLock true
            }
            val restored = service.rollbackSession(id)
            if (restored) {
                optimizationSession = -1L
                optimizedGame = null
            }
            if (!restored) stateMutable.value = AdbTunnelState.RestorationPending(
                "No se pudo restaurar el modo de juego",
            )
            false
        } catch (_: Exception) {
            val restored = runCatching { service.rollbackAll() }.getOrDefault(false)
            if (restored) {
                optimizationSession = -1L
                optimizedGame = null
            } else stateMutable.value = AdbTunnelState.RestorationPending(
                "El rollback ADB está pendiente",
            )
            false
        }
    }

    /** Explicit disconnect always restores before releasing the shell process. */
    suspend fun disconnect(): Boolean = mutex.withLock {
        requested = false
        retryJob?.cancel()
        retryJob = null
        desiredPort = null
        graceGame = null
        discovery.stop()
        val result = restoreAndShutdownLocked()
        if (result) stateMutable.value = AdbTunnelState.Inactive
        result
    }

    /** GameSessionService can request restoration during its own teardown. */
    suspend fun onGameSessionServiceFinished() = mutex.withLock {
        rollbackLocked()
        if (!vip.refreshFromMemoryClock().isUnlocked && sessions.isSessionIdle()) {
            requested = false
            desiredPort = null
            discovery.stop()
            if (restoreAndShutdownLocked()) stateMutable.value = AdbTunnelState.Inactive
        }
    }

    private suspend fun reconcileSessionAndVip() = mutex.withLock {
        val game = when (val session = sessions.sessionState.value) {
            is SessionState.Active -> session.packageName
            is SessionState.Ending -> session.packageName
            SessionState.Idle -> null
        }
        val unlocked = vip.refreshFromMemoryClock().isUnlocked
        if (unlocked && game != null) graceGame = game
        val allowedGrace = !unlocked && game != null && game == graceGame
        if (optimizationSession > 0 && game != optimizedGame) rollbackLocked()
        if (!unlocked && !allowedGrace) {
            requested = false
            desiredPort = null
            retryJob?.cancel()
            retryJob = null
            discovery.stop()
            if (restoreAndShutdownLocked()) {
                stateMutable.value = AdbTunnelState.VipRequired
            }
            graceGame = null
        } else if (allowedGrace && AdbShellBridgeRegistry.service.value != null) {
            stateMutable.value = AdbTunnelState.VipGrace(game)
        } else if (unlocked && game == null) {
            graceGame = null
        }
    }

    private fun hasVipOrActiveGrace(): Boolean {
        if (vip.refreshFromMemoryClock().isUnlocked) return true
        val game = when (val current = sessions.sessionState.value) {
            is SessionState.Active -> current.packageName
            is SessionState.Ending -> current.packageName
            SessionState.Idle -> null
        }
        return game != null && game == graceGame
    }

    private fun rollbackLocked(): Boolean {
        val binder = AdbShellBridgeRegistry.service.value ?: return optimizationSession <= 0
        val success = runCatching { binder.rollbackAll() }.getOrDefault(false)
        if (success) {
            optimizationSession = -1L
            optimizedGame = null
        }
        else stateMutable.value = AdbTunnelState.RestorationPending(
            "El servidor no confirmó la restauración; journal conservado",
        )
        return success
    }

    private fun restoreAndShutdownLocked(): Boolean {
        val binder = AdbShellBridgeRegistry.service.value
        if (binder == null) {
            AdbShellBridgeRegistry.revoke()
            return optimizationSession <= 0L
        }
        if (!rollbackLocked()) return false
        val stopped = runCatching {
            binder.shutdownServer(binder.sessionGeneration)
        }.getOrDefault(false)
        if (stopped) {
            AdbShellBridgeRegistry.revoke()
            optimizationSession = -1L
            optimizedGame = null
            return true
        }
        stateMutable.value = AdbTunnelState.RestorationPending(
            "El proceso shell no confirmó el apagado",
        )
        return false
    }

    private fun scheduleRecovery() {
        if (!requested || bootstrapping || retryJob?.isActive == true) return
        retryJob = applicationScope.launch(Dispatchers.IO) {
            while (isActive && requested &&
                AdbShellBridgeRegistry.service.value == null && retryAttempt < MAX_BOOTSTRAP_RETRIES) {
                val attempt = ++retryAttempt
                stateMutable.value = AdbTunnelState.Recovering(attempt)
                delay(minOf(MAX_BOOTSTRAP_BACKOFF_MS, BASE_BOOTSTRAP_BACKOFF_MS shl (attempt - 1)))
                val recovered: Boolean? = mutex.withLock {
                    if (!requested || bootstrapping ||
                        AdbShellBridgeRegistry.service.value != null ||
                        !hasVipOrActiveGrace()) return@withLock null
                    val port = desiredPort ?: return@withLock null
                    val verified = runCatching {
                        reconnectAdb(port)
                    }.getOrDefault(false)
                    if (!verified) {
                        stateMutable.value = AdbTunnelState.PairingRequired
                        return@withLock null
                    }
                    bootstrapLocked(port)
                }
                if (recovered == null || recovered) return@launch
            }
            if (requested && AdbShellBridgeRegistry.service.value == null &&
                retryAttempt >= MAX_BOOTSTRAP_RETRIES) {
                stateMutable.value = AdbTunnelState.Failed(
                    "Recuperación ADB detenida tras 4 intentos; reconecta desde la app",
                )
            }

        }
    }

    private suspend fun reconnectAdb(port: Int): Boolean =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            pairing.connectLegacyExplicitly(port)
        } else {
            pairing.connectExplicitly(port)
        }
}
