@file:Suppress("MagicNumber") // Fixed neon palette for the selected UI concept.

package com.thapp.gamebooster.ui.more

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterGlyph
import com.thapp.gamebooster.ui.design.GlyphIcon
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGold
import com.thapp.gamebooster.ui.theme.TextSecondary

private data class HubLink(
    val title: String,
    val description: String,
    val glyph: BoosterGlyph,
    val accent: Color,
    val onClick: () -> Unit,
)

/** Every tile opens an existing, permission-aware destination. */
data class MoreHubActions(
    val onVip: () -> Unit = {},
    val onPermissions: () -> Unit = {},
    val onProfiles: () -> Unit = {},
    val onPreferences: () -> Unit = {},
    val onDiagnostics: () -> Unit = {},
    val onAdbWireless: () -> Unit = {},
    val onVpn: () -> Unit = {},
    val onGames: () -> Unit = {},
    val onMonitoring: () -> Unit = {},
    val onAdvancedCatalog: () -> Unit = {},
)

@Composable
@Suppress("FunctionNaming")
fun MoreRoute(actions: MoreHubActions) {
    val purple = Color(0xFFB56EFF)
    val green = Color(0xFF26E0A6)
    val items = listOf(
        HubLink("Juegos instalados", "Biblioteca y selección", BoosterGlyph.GAME, BoosterCyan, actions.onGames),
        HubLink("Optimización", "Boost, modos y ajustes", BoosterGlyph.BOOST, green, actions.onAdvancedCatalog),
        HubLink("Sesiones", "Monitoreo y restauración", BoosterGlyph.LAYERS, purple, actions.onMonitoring),
        HubLink("VPN / Firewall", "Bloqueo, red y reglas", BoosterGlyph.SHIELD, green, actions.onVpn),
        HubLink("ADB inalámbrico", "Emparejamiento seguro", BoosterGlyph.TERMINAL, BoosterCyan, actions.onAdbWireless),
        HubLink("ROOT", "Permisos y acceso avanzado", BoosterGlyph.HASH, BoosterGold, actions.onPermissions),
        HubLink("Benchmark", "Diagnósticos y mediciones", BoosterGlyph.CHART, purple, actions.onDiagnostics),
        HubLink("Suspender apps", "Ver catálogo avanzado", BoosterGlyph.SETTINGS, green, actions.onAdvancedCatalog),
        HubLink("Keymapper", "Ver controles disponibles", BoosterGlyph.GAME, purple, actions.onAdvancedCatalog),
        HubLink("Perfiles", "Configuración por juego", BoosterGlyph.GAME, BoosterCyan, actions.onProfiles),
        HubLink("Recompensas VIP", "Anuncios y saldo real", BoosterGlyph.GIFT, BoosterGold, actions.onVip),
        HubLink("Compatibilidad", "Permisos y diagnóstico", BoosterGlyph.SHIELD, green, actions.onDiagnostics),
        HubLink("Ajustes", "Preferencias de la app", BoosterGlyph.SETTINGS, BoosterCyan, actions.onPreferences),
        HubLink("Permisos", "Verificar autorizaciones", BoosterGlyph.SHIELD, purple, actions.onPermissions),
        HubLink("Registros", "Estado y reportes", BoosterGlyph.CHART, BoosterCyan, actions.onDiagnostics),
        HubLink("Catálogo completo", "Operaciones disponibles", BoosterGlyph.PLUS, green, actions.onAdvancedCatalog),
    )
    BoosterFeed(singleColumn = true) {
        fullItem("neon_tools_hub") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Herramientas", style = MaterialTheme.typography.headlineMedium,
                    color = Color.White, fontWeight = FontWeight.Black)
                Text("Todas las funciones de GameBooster, organizadas en un solo lugar.",
                    color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth < 310.dp) 1 else 2
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items.chunked(columns).forEach { group ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                group.forEach { item -> HubTile(item, Modifier.weight(1f)) }
                                repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFF141A34),
                    border = BorderStroke(1.dp, Color(0xFF35426F))) {
                    Text("Los modos ROOT, ADB, VPN y VIP solo se activan si el dispositivo y los permisos " +
                        "lo permiten. El catálogo avanzado muestra las operaciones verificadas.",
                        Modifier.padding(15.dp), color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun HubTile(item: HubLink, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier = modifier.heightIn(min = 122.dp)
        .background(Brush.verticalGradient(listOf(
            item.accent.copy(alpha = .19f), Color(0xFF10152D),
        )), shape)
        .clickable(onClick = item.onClick)
        .padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.Start) {
        GlyphIcon(item.glyph, tint = item.accent)
        Text(item.title, color = Color.White, style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold)
        Text(item.description, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}
