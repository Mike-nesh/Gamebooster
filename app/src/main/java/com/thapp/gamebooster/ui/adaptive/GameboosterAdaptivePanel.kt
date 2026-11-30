@file:Suppress("FunctionNaming")

package com.thapp.gamebooster.ui.adaptive

import android.app.Activity
import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity

private const val SIDEBAR_WEIGHT = 0.35f
private const val ACTIONS_WEIGHT = 0.65f

/** Isolated adaptive template: wire to real NavHost only after acceptance tests. */
@Composable
fun GameboosterAdaptivePanel(
    sizeClass: WindowSizeClass,
    openGames: () -> Unit,
    openAdb: () -> Unit,
    openVpn: () -> Unit,
) {
    val actions = listOf(
        PanelAction("Mis juegos", "Gestiona perfiles y sesiones.", "games_action", openGames),
        PanelAction("ADB inalámbrico", "Empareja por TLS y comprueba el estado.", "adb_action", openAdb),
        PanelAction("Protección VPN", "Consulta las reglas de red local.", "vpn_action", openVpn),
    )
    if (sizeClass.widthSizeClass == WindowWidthSizeClass.Compact) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Header() }
            items(actions) { PanelActionCard(it) }
        }
    } else {
        Row(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(SIDEBAR_WEIGHT).padding(20.dp)) { Header() }
            LazyColumn(
                modifier = Modifier.weight(ACTIONS_WEIGHT),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(actions) { PanelActionCard(it) }
            }
        }
    }
}

private data class PanelAction(
    val title: String,
    val detail: String,
    val tag: String,
    val action: () -> Unit,
)

@Composable
private fun Header() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Gamebooster", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Panel adaptable para teléfonos, tablets y ventanas redimensionables.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun PanelActionCard(item: PanelAction) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            Text(item.detail, style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = item.action,
                modifier = Modifier.fillMaxWidth().testTag(item.tag),
            ) { Text("Abrir") }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
fun GameboosterAdaptiveRoute(
    activity: Activity,
    openGames: () -> Unit,
    openAdb: () -> Unit,
    openVpn: () -> Unit,
) = GameboosterAdaptivePanel(
    sizeClass = calculateWindowSizeClass(activity),
    openGames = openGames, openAdb = openAdb, openVpn = openVpn,
)

@Preview(name = "Compacto", widthDp = 320, heightDp = 640)
@Preview(name = "Estandar", widthDp = 393, heightDp = 852)
@Preview(name = "Tablet", widthDp = 900, heightDp = 1100)
@Preview(name = "Plegable", widthDp = 760, heightDp = 500)
@Preview(name = "Oscuro / letra 1.5x", widthDp = 360, heightDp = 640,
    fontScale = 1.5f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Suppress("UnusedPrivateMember")
private fun GameboosterPanelPreview() {
    val classForPreview = WindowSizeClass.calculateFromSize(
        DpSize(
            with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() },
            with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() },
        ),
    )
    MaterialTheme {
        GameboosterAdaptivePanel(classForPreview, {}, {}, {})
    }
}
