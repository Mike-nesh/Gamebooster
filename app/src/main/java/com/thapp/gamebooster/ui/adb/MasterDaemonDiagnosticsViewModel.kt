package com.thapp.gamebooster.ui.adb

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.thapp.gamebooster.infrastructure.adb_wireless.DaemonProcessLauncher
import com.thapp.gamebooster.infrastructure.adb_wireless.MasterDaemonStart
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class MasterDaemonDiagnosticsViewModel @Inject constructor(
    private val daemon: DaemonProcessLauncher,
) : ViewModel() {
    private val mutableStatus = MutableStateFlow("Daemon sin verificar.")
    val status = mutableStatus.asStateFlow()
    private val mutableWorking = MutableStateFlow(false)
    val working = mutableWorking.asStateFlow()

    fun inspect() {
        viewModelScope.launch {
            mutableWorking.value = true
            try {
                mutableStatus.value = daemon.status()
            } finally {
                mutableWorking.value = false
            }
        }
    }

    fun inspectGbmd() {
        viewModelScope.launch {
            mutableWorking.value = true
            try {
                mutableStatus.value = daemon.inspectGbmdProtocol()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableStatus.value =
                    "GBMD no disponible: ${error.javaClass.simpleName}"
            } finally {
                mutableWorking.value = false
            }
        }
    }

    fun installAndStartConfirmed() {
        viewModelScope.launch {
            mutableWorking.value = true
            mutableStatus.value = "Verificando binario y autorización Magisk..."
            try {
                mutableStatus.value = when (val result = daemon.installAndStartByUserAction(true)) {
                    MasterDaemonStart.ConsentRequired -> "Se requiere una confirmación explícita."
                    MasterDaemonStart.BinaryMissing -> "No se encontró el daemon dentro del APK."
                    MasterDaemonStart.BinaryUntrusted -> "El hash SHA-256 no coincide. Instalación cancelada."
                    is MasterDaemonStart.Spawned -> "Daemon iniciado: ${result.details}"
                    is MasterDaemonStart.Failure -> "No se pudo iniciar: ${result.reason}"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableStatus.value = "Error al instalar: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                mutableWorking.value = false
            }
        }
    }

    fun installAndStartAdbConfirmed() {
        viewModelScope.launch {
            mutableWorking.value = true
            mutableStatus.value = "Verificando binario y canal ADB inalámbrico TLS..."
            try {
                mutableStatus.value = when (
                    val result = daemon.installAndStartViaAdbByUserAction(true)
                ) {
                    MasterDaemonStart.ConsentRequired -> "Se requiere confirmación explícita."
                    MasterDaemonStart.BinaryMissing -> "El APK no incluye el daemon del ABI actual."
                    MasterDaemonStart.BinaryUntrusted -> "La integridad SHA-256 falló. Instalación cancelada."
                    is MasterDaemonStart.Spawned -> "Daemon ADB iniciado: ${result.details}"
                    is MasterDaemonStart.Failure -> "No se pudo iniciar por ADB: ${result.reason}"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableStatus.value = "Fallo ADB: ${error.javaClass.simpleName}"
            } finally {
                mutableWorking.value = false
            }
        }
    }

    fun shutdownConfirmed() {
        viewModelScope.launch {
            mutableWorking.value = true
            try {
                val stopped = daemon.shutdownByUserAction(true)
                mutableStatus.value = if (stopped) "Apagado del daemon solicitado."
                else "No se pudo apagar; comprueba si estaba iniciado."
            } finally {
                mutableWorking.value = false
            }
        }
    }
}
