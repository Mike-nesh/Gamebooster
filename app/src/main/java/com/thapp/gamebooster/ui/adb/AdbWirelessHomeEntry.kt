package com.thapp.gamebooster.ui.adb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.SectionHeading
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.TextSecondary

@Composable
@Suppress("FunctionNaming")
fun AdbWirelessHomeEntry(
    rootReady: Boolean,
    onOpenAdbWireless: () -> Unit,
) {
    BoosterPanel(accent = BoosterCyan) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "NUEVO  /  CENTRO DE CONEXIONES",
                color = BoosterCyan,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            StatusPill("USB · ROOT · ADB", BoosterCyan)
        }
        SectionHeading(
            "Conectar ADB inalámbrico",
            "Configura la conexión desde Gamebooster. Ya no está escondida en las opciones avanzadas.",
        )
        ActionButton(
            label = "ABRIR CONEXIÓN ADB",
            onClick = onOpenAdbWireless,
        )
        Text(
            if (rootReady) "ROOT detectado. Puedes usar las funciones ROOT sin emparejar ADB."
            else "¿Tienes Magisk ROOT? También puedes seleccionar ROOT en las opciones avanzadas.",
            color = if (rootReady) BoosterGreen else TextSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
