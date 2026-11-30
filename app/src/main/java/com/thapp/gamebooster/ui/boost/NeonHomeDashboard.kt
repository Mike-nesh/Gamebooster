@file:Suppress("MagicNumber") // Fixed ARGB palette and visual density of the chosen mockup.

package com.thapp.gamebooster.ui.boost

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.R
import com.thapp.gamebooster.engines.vpn.NetBlockerVpnService
import com.thapp.gamebooster.ui.design.BoosterGlyph
import com.thapp.gamebooster.ui.design.GlyphIcon
import com.thapp.gamebooster.ui.games.InstalledGame
import com.thapp.gamebooster.ui.profiles.DEFAULT_PROFILE_PACKAGE_NAME
import com.thapp.gamebooster.ui.theme.BoosterGold
import com.thapp.gamebooster.ui.theme.TextSecondary

private val NeonCyan = Color(0xFF32D6FF)
private val NeonPurple = Color(0xFF9C4DFF)
private val NeonPink = Color(0xFFE63CF3)
private val NeonGreen = Color(0xFF24DCA6)
private val NeonBlueBlack = Color(0xFF10152D)
private val NeonBorder = Color(0xFF373F73)

internal data class NeonDashboardActions(
    val games: () -> Unit,
    val vpn: () -> Unit,
    val vip: () -> Unit,
    val adb: () -> Unit,
    val settings: () -> Unit,
    val profiles: () -> Unit,
    val monitoring: () -> Unit,
    val diagnostics: () -> Unit,
    val advanced: () -> Unit,
    val sessions: () -> Unit,
)

private data class NeonFeature(
    val title: String,
    val detail: String,
    val glyph: BoosterGlyph,
    val tint: Color,
    val onClick: () -> Unit,
)

/** The chosen visual concept, backed only by real application states. */
@Composable
@Suppress("FunctionNaming")
internal fun NeonHomeDashboard(
    state: BoostContract.State,
    games: List<InstalledGame>,
    onIntent: (BoostContract.Intent) -> Unit,
    actions: NeonDashboardActions,
) {
    val vpn by NetBlockerVpnService.status.collectAsStateWithLifecycle()
    val hasGame = state.packageName != DEFAULT_PROFILE_PACKAGE_NAME
    val measuredFps = state.frameTest.samples.lastOrNull()?.fps?.takeIf { it.isFinite() && it >= 0.0 }
    val functions = dashboardFeatures(actions)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        NeonBrandHeader(actions.settings)
        NeonVipBanner(state.vipUnlocked, state.vipRemainingFormatted, actions.vip)
        NeonBoostHero(
            gameLabel = state.gameLabel,
            hasGame = hasGame,
            working = state.isWorking,
            onBoost = {
                if (hasGame) onIntent(BoostContract.Intent.OptimizeGameNow) else actions.games()
            },
            onAdvanced = actions.profiles,
        )
        NeonLiveStatus(state, measuredFps, vpn.running, actions)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(BoosterGlyph.SETTINGS, Modifier.size(21.dp), tint = NeonCyan)
            Spacer(Modifier.width(7.dp))
            Text("Catálogo de funciones", Modifier.weight(1f), color = Color.White,
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            TextButton(onClick = actions.advanced) {
                Text("Ver todo ›", color = NeonCyan, style = MaterialTheme.typography.labelMedium)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < 300.dp) 2 else 4
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                functions.chunked(columns).forEach { items ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.forEach { item -> NeonFeatureTile(item, Modifier.weight(1f)) }
                        repeat(columns - items.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        NeonGamesShelf(games, actions.games)
        if (state.statusMessage.isNotBlank()) {
            Surface(shape = RoundedCornerShape(14.dp), color = NeonBlueBlack,
                border = BorderStroke(1.dp, NeonBorder)) {
                Text(state.statusMessage, Modifier.fillMaxWidth().padding(12.dp),
                    color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun dashboardFeatures(actions: NeonDashboardActions): List<NeonFeature> = listOf(
    NeonFeature("Juegos", "Catálogo y perfiles", BoosterGlyph.GAME, NeonCyan, actions.games),
    NeonFeature("Optimización", "Ajustes del juego", BoosterGlyph.BOOST, NeonGreen, actions.advanced),
    NeonFeature("Sesiones", "Control y registro", BoosterGlyph.LAYERS, NeonPurple, actions.sessions),
    NeonFeature("VPN / Firewall", "Bloqueo y reglas", BoosterGlyph.SHIELD, NeonGreen, actions.vpn),
    NeonFeature("ADB inalámbrico", "Emparejar y conectar", BoosterGlyph.TERMINAL, NeonCyan, actions.adb),
    NeonFeature("ROOT", "Acceso privilegiado", BoosterGlyph.HASH, BoosterGold, actions.advanced),
    NeonFeature("Benchmark", "Mediciones reales", BoosterGlyph.CHART, NeonPink, actions.diagnostics),
    NeonFeature("Recompensas VIP", "Anuncios y saldo", BoosterGlyph.GIFT, Color(0xFFFFA85A), actions.vip),
)

@Composable
@Suppress("FunctionNaming")
private fun NeonLiveStatus(
    state: BoostContract.State,
    measuredFps: Double?,
    vpnRunning: Boolean,
    actions: NeonDashboardActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeonMetric("FPS medidos", measuredFps?.let { it.toInt().toString() + " FPS" } ?: "Sin medir",
                NeonCyan, Modifier.weight(1f))
            NeonMetric("RAM libre", state.liveRamFreeMb?.let { it.toString() + " MB" } ?: "Sin datos",
                NeonGreen, Modifier.weight(1f))
            NeonMetric("Temperatura", state.liveTempCelsius?.let { it.toInt().toString() + " °C" }
                ?: "Sin datos", Color(0xFFFF746E), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeonStateChip("VPN", if (vpnRunning) "Activa" else "Inactiva", vpnRunning,
                Modifier.weight(1f), actions.vpn)
            NeonStateChip("ADB", if (state.shellReady) "Disponible" else "Sin acceso",
                state.shellReady, Modifier.weight(1f), actions.adb)
            NeonStateChip("ROOT", if (state.rootReady) "Disponible" else "Sin acceso",
                state.rootReady, Modifier.weight(1f), actions.advanced)
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun NeonBrandHeader(onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painter = painterResource(R.drawable.deck_controller), contentDescription = null,
            modifier = Modifier.size(51.dp, 40.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text("Game", fontSize = 22.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text("Booster", fontSize = 22.sp, fontWeight = FontWeight.Black, color = NeonPink)
            }
            Text("Rendimiento · Estabilidad · Control total", color = TextSecondary,
                fontSize = 10.sp, maxLines = 1)
        }
        Surface(onClick = onSettings, modifier = Modifier.size(42.dp),
            shape = RoundedCornerShape(13.dp), color = NeonBlueBlack,
            border = BorderStroke(1.dp, NeonBorder)) {
            Box(contentAlignment = Alignment.Center) {
                GlyphIcon(BoosterGlyph.SETTINGS, tint = Color.White)
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun NeonVipBanner(active: Boolean, remaining: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(19.dp)
    Row(
        modifier = Modifier.fillMaxWidth().clip(shape).border(1.dp, NeonPurple.copy(alpha = .8f), shape)
            .background(Brush.horizontalGradient(
                listOf(Color(0xFF242052), Color(0xFF412078), Color(0xFF141631)),
            )).clickable(onClick = onClick).padding(15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlyphIcon(BoosterGlyph.VIP, Modifier.size(35.dp), tint = BoosterGold)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Modo VIP", color = Color.White, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(8.dp))
                Text(if (active) "Activo" else "Disponible",
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(BoosterGold.copy(alpha = .16f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    color = BoosterGold, style = MaterialTheme.typography.labelSmall)
            }
            Text(if (active) "Tiempo restante: " + remaining
                else "Recompensas y beneficios disponibles", color = Color(0xFFE5DDFC),
                style = MaterialTheme.typography.bodySmall)
        }
        GlyphIcon(BoosterGlyph.ARROW, tint = Color.White)
    }
}

@Composable
@Suppress("FunctionNaming")
private fun NeonBoostHero(
    gameLabel: String, hasGame: Boolean, working: Boolean,
    onBoost: () -> Unit, onAdvanced: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Row(Modifier.fillMaxWidth().clip(shape)
        .background(Brush.linearGradient(listOf(
            Color(0xFF171D46), Color(0xFF10162E), Color(0xFF22204B),
        ))).border(1.dp, NeonBorder, shape).padding(15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        Box(Modifier.size(108.dp).border(7.dp,
            Brush.sweepGradient(listOf(NeonCyan, NeonPurple, NeonPink, NeonCyan)),
            CircleShape), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                GlyphIcon(BoosterGlyph.BOOST, Modifier.size(29.dp), tint = Color.White)
                Text(if (hasGame) "LISTO" else "JUEGO", fontWeight = FontWeight.Black,
                    fontSize = 16.sp, color = Color.White)
                Text("Boost", color = TextSecondary, fontSize = 11.sp)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Optimización Global", color = Color.White, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium)
            Text(if (hasGame) gameLabel.ifBlank { "Juego seleccionado" }
                else "Selecciona un juego para comenzar",
                color = TextSecondary, style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Button(onClick = onBoost, enabled = !working,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NeonPurple)) {
                Text(if (working) "Procesando..." else if (hasGame) "Iniciar Boost"
                    else "Elegir juego", fontWeight = FontWeight.Bold, maxLines = 1,
                    fontSize = 13.sp)
            }
            TextButton(onClick = onAdvanced, modifier = Modifier.align(Alignment.End)) {
                Text("Configurar ›", color = NeonCyan, fontSize = 12.sp)
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun NeonMetric(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(15.dp),
        color = NeonBlueBlack, border = BorderStroke(1.dp, NeonBorder)) {
        Column(Modifier.padding(horizontal = 9.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, color = tint, fontSize = 11.sp, maxLines = 1)
            Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun NeonStateChip(
    label: String, status: String, active: Boolean, modifier: Modifier, onClick: () -> Unit,
) {
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(12.dp),
        color = if (active) NeonGreen.copy(alpha = .11f) else NeonBlueBlack,
        border = BorderStroke(1.dp, if (active) NeonGreen.copy(alpha = .65f) else NeonBorder)) {
        Column(Modifier.padding(horizontal = 7.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(status, color = if (active) NeonGreen else TextSecondary, fontSize = 10.sp, maxLines = 1)
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun NeonFeatureTile(feature: NeonFeature, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(15.dp)
    Column(modifier = modifier.heightIn(min = 117.dp).clip(shape)
        .background(Brush.verticalGradient(listOf(feature.tint.copy(alpha = .19f), NeonBlueBlack)))
        .border(1.dp, feature.tint.copy(alpha = .64f), shape)
        .clickable(onClick = feature.onClick).padding(horizontal = 5.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GlyphIcon(feature.glyph, Modifier.size(30.dp), tint = feature.tint)
        Text(feature.title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, maxLines = 2, lineHeight = 13.sp)
        Text(feature.detail, color = TextSecondary, fontSize = 9.sp,
            textAlign = TextAlign.Center, maxLines = 2, lineHeight = 11.sp)
    }
}

@Composable
@Suppress("FunctionNaming")
private fun NeonGamesShelf(games: List<InstalledGame>, onGames: () -> Unit) {
    val shape = RoundedCornerShape(19.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(NeonBlueBlack)
        .border(1.dp, NeonBorder, shape).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(BoosterGlyph.GAME, tint = NeonCyan)
            Spacer(Modifier.width(6.dp))
            Text("Juegos instalados (" + games.size + ")", Modifier.weight(1f),
                color = Color.White, style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold)
            TextButton(onClick = onGames) { Text("Administrar ›", color = NeonCyan, fontSize = 12.sp) }
        }
        if (games.isEmpty()) {
            Text("Abre el catálogo para detectar o agregar tus juegos.",
                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                games.take(10).forEach { NeonGameShortcut(it, onGames) }
                Column(Modifier.width(63.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Surface(onClick = onGames, modifier = Modifier.size(56.dp),
                        shape = RoundedCornerShape(13.dp), color = Color(0xFF242945),
                        border = BorderStroke(1.dp, NeonBorder)) {
                        Box(contentAlignment = Alignment.Center) {
                            GlyphIcon(BoosterGlyph.PLUS, tint = Color.White)
                        }
                    }
                    Text("Agregar", color = Color.White, fontSize = 10.sp, maxLines = 1)
                }
            }
        }
    }
}
