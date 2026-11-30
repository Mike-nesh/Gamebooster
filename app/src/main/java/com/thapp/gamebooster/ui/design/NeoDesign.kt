// Visual animation, spacing and opacity tokens are UI design data.
@file:Suppress("MagicNumber")

package com.thapp.gamebooster.ui.design

import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.ui.theme.BoosterPurple
import com.thapp.gamebooster.ui.theme.CyberBlack
import com.thapp.gamebooster.ui.theme.CyberCardBg
import com.thapp.gamebooster.ui.theme.CyberCardBorder
import com.thapp.gamebooster.ui.theme.CyberCardElevated
import com.thapp.gamebooster.ui.theme.TextSecondary
import java.text.NumberFormat

/**
 * Fondo "aurora": degradados de luz suave. En equipos ULTRA los focos se desplazan despacio; en
 * BALANCED es estático; en LITE se reduce a un degradado simple (cero animaciones, mínimo coste).
 */
@Composable
@Suppress("FunctionNaming")
fun NeoBackground(
    modifier: Modifier = Modifier,
    accent: Color = Color(0xFF82B1FF),
    content: @Composable BoxScope.() -> Unit,
) {
    val tier = LocalDeviceProfile.current.tier
    val drift = if (tier == PerformanceTier.ULTRA) {
        rememberInfiniteTransition(label = "aurora").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(16_000, easing = LinearEasing), RepeatMode.Reverse),
            label = "drift",
        )
    } else {
        null
    }
    Box(
        modifier
            .fillMaxSize()
            .background(CyberBlack)
            .drawBehind {
                val d = drift?.value ?: 0f   // se lee en la fase de dibujo: no recompone cada fotograma
                if (tier == PerformanceTier.LITE) {
                    drawRect(Brush.verticalGradient(listOf(accent.copy(alpha = .08f), Color.Transparent), endY =
                        size.height * .35f))
                } else {
                    drawRect(
                        Brush.radialGradient(
                            listOf(accent.copy(alpha = .22f), Color.Transparent),
                            center = Offset(size.width * (.15f + .30f * d), size.height * .04f),
                            radius = size.width * .95f,
                        ),
                    )
                    drawRect(
                        Brush.radialGradient(
                            listOf(BoosterPurple.copy(alpha = .16f), Color.Transparent),
                            center = Offset(size.width * (.95f - .25f * d), size.height * .50f),
                            radius = size.width * .85f,
                        ),
                    )
                }
            },
        content = content,
    )
}

/** Tarjeta con borde degradado y, en equipos ULTRA, un resplandor del color de acento. */
@Composable
@Suppress("FunctionNaming")
fun NeoCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tier = LocalDeviceProfile.current.tier
    val shape = RoundedCornerShape(22.dp)
    val glowAccent = if (tier == PerformanceTier.ULTRA && Build.VERSION.SDK_INT >= Build.VERSION_CODES
        .P) accent else null
    val borderBrush = if (accent != null) {
        Brush.linearGradient(listOf(accent.copy(alpha = .8f), accent.copy(alpha = .12f)))
    } else {
        Brush.linearGradient(listOf(CyberCardBorder, CyberCardBorder))
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(glowAccent?.let { Modifier.shadow(14.dp, shape, ambientColor = it, spotColor = it) } ?: Modifier)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(CyberCardElevated, CyberCardBg)))
            .border(1.dp, borderBrush, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** Escudo animado: anillos que laten cuando la VPN está activa (estático en equipos LITE). */
@Composable
@Suppress("FunctionNaming")
fun ShieldHero(active: Boolean, accent: Color, modifier: Modifier = Modifier) {
    val tier = LocalDeviceProfile.current.tier
    val pulse = if (active && tier != PerformanceTier.LITE) {
        rememberInfiniteTransition(label = "shield").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2_400, easing = LinearEasing), RepeatMode.Restart),
            label = "pulse",
        )
    } else {
        null
    }
    Canvas(modifier.size(176.dp)) {
        val c = center
        val base = size.minDimension / 2f
        val p = pulse?.value ?: 0f
        if (pulse != null) {
            for (i in 0..1) {
                val q = (p + i * .5f) % 1f
                drawCircle(accent.copy(alpha = (1f - q) * .35f), radius = base * (.62f + .38f * q), center = c,
                    style = Stroke(2.5f))
            }
        }
        drawCircle(
            Brush.radialGradient(listOf(accent.copy(alpha = if (active) .30f else .10f), Color.Transparent),
                center = c, radius = base),
            radius = base,
            center = c,
        )
        drawCircle(accent.copy(alpha = if (active) .9f else .45f), radius = base * .62f, center = c, style = Stroke(5f))
        val s = base * 0.62f
        val shield = Path().apply {
            moveTo(c.x, c.y - .5f * s)
            lineTo(c.x + .42f * s, c.y - .34f * s)
            cubicTo(c.x + .42f * s, c.y + .10f * s, c.x + .30f * s, c.y + .32f * s, c.x, c.y + .50f * s)
            cubicTo(c.x - .30f * s, c.y + .32f * s, c.x - .42f * s, c.y + .10f * s, c.x - .42f * s, c.y - .34f * s)
            close()
        }
        drawPath(shield, accent.copy(alpha = if (active) .22f else .08f))
        drawPath(shield, accent, style = Stroke(4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val mark = Path().apply {
            if (active) {
                moveTo(c.x - .18f * s, c.y + .02f * s)
                lineTo(c.x - .04f * s, c.y + .17f * s)
                lineTo(c.x + .20f * s, c.y - .14f * s)
            } else {
                moveTo(c.x - .16f * s, c.y + .02f * s)
                lineTo(c.x + .16f * s, c.y + .02f * s)
            }
        }
        drawPath(mark, accent, style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Número grande que "cuenta" hasta el valor nuevo (sin animación en equipos LITE). */
@Composable
@Suppress("FunctionNaming")
fun NeoCounter(value: Long, label: String, color: Color, modifier: Modifier = Modifier) {
    val tier = LocalDeviceProfile.current.tier
    val shown by animateIntAsState(
        targetValue = value.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        animationSpec = if (tier == PerformanceTier.LITE) snap() else tween(600),
        label = "counter",
    )
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            NumberFormat.getIntegerInstance().format(shown),
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            color = color,
        )
        Text(label, style = MaterialTheme.typography.labelLarge, color = TextSecondary, textAlign = TextAlign.Center)
    }
}

/** Dato corto con etiqueta, para filas de estadísticas. */
@Composable
@Suppress("FunctionNaming")
fun NeoStat(label: String, value: String, modifier: Modifier = Modifier, accent: Color = Color(0xFF82B1FF)) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(accent.copy(alpha = .10f))
            .border(1.dp, accent.copy(alpha = .30f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}

/** Avatar ligero (inicial sobre un color derivado del paquete): no carga iconos, ahorra RAM. */
@Composable
@Suppress("FunctionNaming")
fun NeoAvatar(label: String, seed: String, modifier: Modifier = Modifier) {
    val hues = floatArrayOf(205f, 265f, 160f, 25f, 330f, 45f)
    val hue = hues[(seed.hashCode() and Int.MAX_VALUE) % hues.size]
    val color = Color.hsv(hue, .55f, .95f)
    Box(
        modifier.size(40.dp).clip(CircleShape).background(color.copy(alpha = .18f)).border(1.dp, color.copy(
            alpha = .5f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(label.trim().take(1).uppercase(), color = color, fontWeight = FontWeight.Bold)
    }
}
