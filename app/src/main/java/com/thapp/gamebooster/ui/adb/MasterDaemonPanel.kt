package com.thapp.gamebooster.ui.adb

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.SectionHeading
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.TextSecondary

@Composable
@Suppress("FunctionNaming")
fun MasterDaemonPanel(
    viewModel: MasterDaemonDiagnosticsViewModel = hiltViewModel(),
) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val working by viewModel.working.collectAsStateWithLifecycle()
    var askStart by remember { mutableStateOf(false) }
    var askAdb by remember { mutableStateOf(false) }
    var askStop by remember { mutableStateOf(false) }

    BoosterPanel(accent = BoosterGreen) {
        SectionHeading(
            "Master Daemon · ROOT / ADB",
            "Ejecutable ARMv7 o ARM64 del APK, verificado con SHA-256 e IPC local.",
        )
        Text(status, style = MaterialTheme.typography.bodyMedium)
        ActionButton("VERIFICAR ESTADO DEL DAEMON", viewModel::inspect, enabled = !working, secondary = true)
        ActionButton(
            "CONSULTAR GBMD/V2 · TELEMETRÍA",
            viewModel::inspectGbmd,
            enabled = !working,
            secondary = true,
        )
        ActionButton(
            "INSTALAR Y ARRANCAR DAEMON ROOT",
            { askStart = true },
            enabled = !working,
        )
        ActionButton(
            "INSTALAR Y ARRANCAR DAEMON ADB",
            { askAdb = true },
            enabled = !working,
            secondary = true,
        )
        ActionButton(
            "APAGAR DAEMON",
            { askStop = true },
            enabled = !working,
            secondary = true,
        )
        Text(
            "GB/v1 conserva PING, STATUS y apagado. GBMD/v2 permite solo lectura autorizada de " +
                "diagnósticos; nunca ejecuta ajustes de hardware.",
            color = TextSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
    }

    if (askStart) {
        AlertDialog(
            onDismissRequest = { askStart = false },
            title = { Text("Confirmar daemon ROOT") },
            text = {
                Text(
                    "Instalará el ejecutable nativo correspondiente al ABI del equipo desde el APK firmado " +
                        "en /data/adb/gamebooster y lo iniciará con permiso Root ya autorizado. No habilita " +
                            "cambios de hardware: el socket actual solo admite PING, STATUS y apagado.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askStart = false
                    viewModel.installAndStartConfirmed()
                }) { Text("CONFIRMAR E INICIAR") }
            },
            dismissButton = {
                TextButton(onClick = { askStart = false }) { Text("CANCELAR") }
            },
        )
    }

    if (askAdb) {
        AlertDialog(
            onDismissRequest = { askAdb = false },
            title = { Text("Confirmar daemon ADB inalámbrico") },
            text = {
                Text(
                    "Requiere Android 11+ y haber conectado previamente la depuración inalámbrica propia con " +
                        "UID shell=2000. Se transferirá el ejecutable verificado al directorio privado del shell " +
                            "y se iniciará sin Root. Este paso no cambia parámetros de optimización.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askAdb = false
                    viewModel.installAndStartAdbConfirmed()
                }) { Text("CONFIRMAR E INICIAR") }
            },
            dismissButton = {
                TextButton(onClick = { askAdb = false }) { Text("CANCELAR") }
            },
        )
    }

    if (askStop) {
        AlertDialog(
            onDismissRequest = { askStop = false },
            title = { Text("Apagar Master Daemon") },
            text = { Text("Se enviará una orden de apagado al daemon local autenticado.") },
            confirmButton = {
                TextButton(onClick = {
                    askStop = false
                    viewModel.shutdownConfirmed()
                }) { Text("APAGAR") }
            },
            dismissButton = {
                TextButton(onClick = { askStop = false }) { Text("CANCELAR") }
            },
        )
    }
}
