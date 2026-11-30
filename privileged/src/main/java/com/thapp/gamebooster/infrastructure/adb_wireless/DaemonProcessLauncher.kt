package com.thapp.gamebooster.infrastructure.adb_wireless

import android.os.Build
import android.os.Process
import com.thapp.gamebooster.privileged.adb.AdbShellV2
import com.thapp.gamebooster.privileged.adb.AdbSyncClient
import com.thapp.gamebooster.privileged.command.SystemCommand
import com.thapp.gamebooster.infrastructure.ipc.LocalSocketClientAdapter
import com.thapp.gamebooster.infrastructure.ipc.NativeProtocolSupport
import com.thapp.gamebooster.privileged.root.RootEngine
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface MasterDaemonStart {
    data object ConsentRequired : MasterDaemonStart
    data object BinaryMissing : MasterDaemonStart
    data object BinaryUntrusted : MasterDaemonStart
    data class Spawned(val processId: Long?, val details: String) : MasterDaemonStart
    data class Failure(val reason: String) : MasterDaemonStart
}

private sealed interface ExistingDaemon {
    data object Absent : ExistingDaemon
    data class Present(val owner: DaemonOwner, val status: String) : ExistingDaemon
    data class Blocked(val reason: String) : ExistingDaemon
}

/**
 * Explicit deployment of the APK-signed, ABI-correct PIE executable.
 * Never executes from writable app-private storage (targetSdk 35 W^X).
 *
 * ROOT and shell use distinct directories. The user must explicitly select
 * one channel; AUTO does not silently invoke su or activate wireless debug.
 */
@Singleton
class DaemonProcessLauncher @Inject constructor(
    private val socket: LocalSocketClientAdapter,
    private val rootEngine: RootEngine,
    private val bundle: VerifiedDaemonBundle,
    private val pairing: RemoteInputPairingService,
    private val tls: AdbTls13Handshake,
    private val sync: AdbSyncClient,
) {
    private val deploymentMutex = Mutex()

    suspend fun isRunning(): Boolean = runCatching {
        socket.ping().successful
    }.getOrDefault(false)

    suspend fun status(): String = withContext(Dispatchers.IO) {
        runCatching {
            val reply = socket.status()
            if (reply.successful) reply.message else "Daemon rechazó la consulta."
        }.getOrElse { "Daemon no disponible: ${it.javaClass.simpleName}" }
    }

    /** Pure read-only transport probe; does not deploy or start anything. */
    suspend fun inspectGbmdProtocol(): String = withContext(Dispatchers.IO) {
        when (val result = socket.probeProtocol()) {
            is NativeProtocolSupport.GbmdV2 -> {
                val telemetry = result.telemetry
                val details = if (telemetry.successful) {
                    "; estado=${telemetry.state}; " +
                        "ciclos=${telemetry.cycles}; errores=${telemetry.errors}"
                } else {
                    "; sin acceso a la capacidad actual"
                }
                "GBMD/v2 autenticado; Telemetry (11): " +
                    telemetry.statusText + details
            }
            NativeProtocolSupport.LegacyV1Only ->
                "Daemon anterior: solo protocolo GB/v1 confirmado."
            NativeProtocolSupport.Unavailable ->
                "El daemon no respondió a GBMD/v2 ni a GB/v1."
        }
    }

    /** ROOT is used only after explicit consent, never for normal fallback. */
    suspend fun installAndStartByUserAction(userConfirmed: Boolean): MasterDaemonStart =
        deploymentMutex.withLock { installAndStartRoot(userConfirmed) }

    private suspend fun installAndStartRoot(userConfirmed: Boolean): MasterDaemonStart =
        withContext(Dispatchers.IO) {
            if (!userConfirmed) return@withContext MasterDaemonStart.ConsentRequired
            when (val current = inspectExistingDaemon()) {
                is ExistingDaemon.Present -> return@withContext if (
                    current.owner == DaemonOwner.ROOT
                ) MasterDaemonStart.Spawned(null, current.status) else MasterDaemonStart.Failure(
                    "El daemon existente no acredita identidad ROOT; no se reutilizará.",
                )
                is ExistingDaemon.Blocked ->
                    return@withContext MasterDaemonStart.Failure(current.reason)
                ExistingDaemon.Absent -> Unit
            }
            val uid = Process.myUid()
            if (uid < 10000) return@withContext MasterDaemonStart.Failure("UID inválido.")
            val root = rootEngine.probe(forceRefresh = true)
            if (!root.available || root.uid != 0)
                return@withContext MasterDaemonStart.Failure(
                    "Root no autorizado para Gamebooster.")
            try {
                val started = rootEngine.execute(
                    SystemCommand.StartNativeDaemon(
                        Build.SUPPORTED_ABIS.firstOrNull {
                            it in SUPPORTED_DAEMON_ABIS
                        } ?: return@withContext MasterDaemonStart.BinaryMissing,
                        uid,
                    ),
                    timeoutMillis = 30_000L,
                )
                if (!started.isSuccess) return@withContext MasterDaemonStart.Failure(
                    started.failureReason ?: started.stderr.take(512).ifBlank {
                        "Root no pudo desplegar e iniciar el daemon."
                    },
                )
                val ready = waitUntilReady(DaemonOwner.ROOT)
                if (ready != null) MasterDaemonStart.Spawned(null, ready.status)
                else MasterDaemonStart.Failure(
                    "El daemon ROOT no confirmó su identidad en el socket autorizado.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MasterDaemonStart.Failure(
                    "Despliegue Root no disponible: ${e.javaClass.simpleName}")
            }
        }

    /**
     * Own direct TLS ADB connection, without Shizuku or root.
     * Requires pairing already verified and an explicit user action.
     * The ADB SYNC push carries binary bytes (not shell/base64 commands).
     */
    suspend fun installAndStartViaAdbByUserAction(
        userConfirmed: Boolean,
    ): MasterDaemonStart = deploymentMutex.withLock { installAndStartAdb(userConfirmed) }

    private suspend fun installAndStartAdb(
        userConfirmed: Boolean,
    ): MasterDaemonStart = withContext(Dispatchers.IO) {
        if (!userConfirmed) return@withContext MasterDaemonStart.ConsentRequired
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            return@withContext MasterDaemonStart.Failure(
                "El ADB inalámbrico requiere Android 11 o posterior.")
        val connected = pairing.pairingState.value as? AdbPairingState.Connected
            ?: return@withContext MasterDaemonStart.Failure(
                "Primero conecta el puente ADB TLS de Gamebooster.")
        if (connected.port !in 1024..65535)
            return@withContext MasterDaemonStart.Failure("Puerto ADB inválido.")
        when (val current = inspectExistingDaemon()) {
            is ExistingDaemon.Present -> return@withContext if (
                current.owner == DaemonOwner.SHELL
            ) MasterDaemonStart.Spawned(null, current.status) else MasterDaemonStart.Failure(
                "El daemon existente no acredita identidad shell 2000; " +
                    "no se puede atribuir ni reemplazar como daemon ADB.",
            )
            is ExistingDaemon.Blocked ->
                return@withContext MasterDaemonStart.Failure(current.reason)
            ExistingDaemon.Absent -> Unit
        }
        val uid = Process.myUid()
        if (uid < 10000) return@withContext MasterDaemonStart.Failure("UID inválido.")
        val verified = try {
            bundle.extractForDevice()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            return@withContext MasterDaemonStart.BinaryUntrusted
        } catch (_: Exception) {
            return@withContext MasterDaemonStart.BinaryMissing
        }

        val directory = "/data/local/tmp/gamebooster_adb_$uid"
        val executable = "$directory/gb_masterd_${verified.abi}"
        val temp = "$directory/.gb_masterd_${verified.sha256.take(16)}.pending"
        try {
            tls.connectSession(connected.port).use { adb ->
                val identity = AdbShellV2.execute(adb, "id -u", 5_000L)
                if (identity.exitCode != 0 || identity.stdout.trim() != "2000") {
                    pairing.invalidateVerifiedConnection(connected.port,
                        "El transporte ADB perdió la identidad uid=2000.",
                        authorizationRevoked = true)
                    return@withContext MasterDaemonStart.Failure(
                        "El transporte ADB no está autenticado como shell.")
                }
                val prepared = AdbShellV2.execute(adb,
                    "umask 077 && test ! -L ${quote(directory)} && " +
                    "mkdir -p ${quote(directory)} && " +
                    "chmod 700 ${quote(directory)}", 10_000L)
                if (prepared.exitCode != 0)
                    return@withContext MasterDaemonStart.Failure(
                        "El shell no pudo crear un directorio privado.")
                sync.push(adb, verified.file, temp)
                val staged = AdbShellV2.execute(adb,
                    "chmod 700 ${quote(temp)} && sha256sum ${quote(temp)}",
                    10_000L)
                if (staged.exitCode != 0 ||
                    !matchesSha(staged.stdout, verified.sha256, temp))
                    return@withContext MasterDaemonStart.Failure(
                        "La transferencia ADB no pasó SHA-256.")
                val installed = AdbShellV2.execute(adb,
                    "mv -f ${quote(temp)} ${quote(executable)} && " +
                    "chmod 700 ${quote(executable)} && " +
                    "sha256sum ${quote(executable)}", 10_000L)
                if (installed.exitCode != 0 ||
                    !matchesSha(installed.stdout, verified.sha256, executable))
                    return@withContext MasterDaemonStart.Failure(
                        "No se pudo validar el binario instalado por ADB.")
                val started = AdbShellV2.execute(adb,
                    "nohup ${quote(executable)} --client-uid $uid " +
                    "</dev/null >/dev/null 2>&1 &", 10_000L)
                if (started.exitCode != 0)
                    return@withContext MasterDaemonStart.Failure(
                        "El shell no inició el daemon.")
                val ready = waitUntilReady(DaemonOwner.SHELL)
                if (ready != null) MasterDaemonStart.Spawned(null, ready.status)
                else MasterDaemonStart.Failure(
                    "El daemon ADB no confirmó su identidad en el socket autorizado.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pairing.invalidateVerifiedConnection(connected.port,
                "La sesión ADB dejó de estar verificada.")
            MasterDaemonStart.Failure(
                "Fallo en la conexión ADB: ${e.javaClass.simpleName}")
        }
    }

    suspend fun shutdownByUserAction(userConfirmed: Boolean): Boolean =
        deploymentMutex.withLock {
            if (!userConfirmed) false else try {
                socket.shutdownByUserAction().successful
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }

    private suspend fun inspectExistingDaemon(): ExistingDaemon = try {
        val reply = socket.status()
        if (!reply.successful) {
            ExistingDaemon.Blocked("El socket del daemon rechazó la consulta de identidad.")
        } else {
            when (val owner = DaemonEndpointContract.owner(reply.message)) {
                DaemonOwner.UNKNOWN -> ExistingDaemon.Blocked(
                    "El daemon no confirmó una identidad ROOT o shell verificable.",
                )
                else -> ExistingDaemon.Present(owner, reply.message)
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        when (DaemonEndpointContract.socketFailure(failure)) {
            DaemonSocketFailure.NOT_RUNNING -> ExistingDaemon.Absent
            DaemonSocketFailure.ACCESS_DENIED -> ExistingDaemon.Blocked(
                "Android/SELinux denegó acceso al socket del daemon. " +
                    "No se intentará iniciar otro proceso ni cambiar permisos.",
            )
            DaemonSocketFailure.UNVERIFIED -> ExistingDaemon.Blocked(
                "No se pudo verificar el daemon: ${failure.javaClass.simpleName}",
            )
        }
    }

    private suspend fun waitUntilReady(expectedOwner: DaemonOwner): ExistingDaemon.Present? {
        repeat(12) {
            delay(250)
            when (val current = inspectExistingDaemon()) {
                is ExistingDaemon.Present -> if (current.owner == expectedOwner) return current
                is ExistingDaemon.Blocked -> return null
                ExistingDaemon.Absent -> Unit
            }
        }
        return null
    }

    private fun matchesSha(output: String, expected: String, path: String): Boolean {
        val line = output.trim().lineSequence().lastOrNull()?.trim() ?: return false
        val digest = line.take(64)
        val rest = line.drop(64).trimStart().removePrefix("*")
        return digest.equals(expected, ignoreCase = true) && rest == path
    }

    private fun quote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    private companion object {
        val SUPPORTED_DAEMON_ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
    }
}
