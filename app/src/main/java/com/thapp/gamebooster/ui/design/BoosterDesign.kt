@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.thapp.gamebooster.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.R
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGold
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.CyberBlack
import com.thapp.gamebooster.ui.theme.CyberCardBg
import com.thapp.gamebooster.ui.theme.CyberCardBorder
import com.thapp.gamebooster.ui.theme.CyberCardElevated
import com.thapp.gamebooster.ui.theme.TextPrimaryDark
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SwitchDefaults
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan

@Composable
@Suppress("FunctionNaming")
fun BoosterFeed(
modifier: Modifier = Modifier,
minCardWidth: Dp = 320.dp,
singleColumn: Boolean = false,
content: LazyGridScope.() -> Unit,
) {
val density = LocalDensity.current
val fontScale = density.fontScale.coerceIn(0.85f, 1.45f)
val screenWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
val compact = screenWidth < 360.dp
val gutter = when {
compact -> 10.dp
screenWidth < 600.dp -> 16.dp
else -> 24.dp
}
val useSingle = singleColumn || screenWidth < 580.dp

Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyVerticalGrid(
        columns = if (useSingle) GridCells.Fixed(1) else GridCells.Adaptive(minCardWidth * fontScale),
        modifier = Modifier.widthIn(max = if (useSingle) 840.dp else 1280.dp).fillMaxSize(),
        contentPadding = PaddingValues(start = gutter, end = gutter, top = 14.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
        content = content,
    )
}
}

fun LazyGridScope.fullItem(key: String, content: @Composable () -> Unit) {
item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }
}

@Composable
@Suppress("FunctionNaming")
fun BoosterPanel(
modifier: Modifier = Modifier,
accent: Color? = null,
content: @Composable ColumnScope.() -> Unit,
) {
val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() < 360.dp }
Surface(
modifier = modifier.fillMaxWidth(),
shape = CutCornerShape(topEnd = 16.dp, bottomStart = 6.dp),
color = CyberCardBg,
border = BorderStroke(if (accent != null) 1.5.dp else 1.dp, accent?.copy(alpha = .45f) ?: CyberCardBorder),
) {
Column(
Modifier.padding(if (compact) 14.dp else 18.dp),
verticalArrangement = Arrangement.spacedBy(10.dp),
content = content,
)
}
}

@Composable
@Suppress("FunctionNaming")
fun PowerSwitch(
checked: Boolean,
onCheckedChange: (Boolean) -> Unit,
modifier: Modifier = Modifier,
enabled: Boolean = true,
activeColor: Color = BoosterGreen,
) {
val stateLabel = stringResource(if (checked) R.string.switch_state_on else R.string.switch_state_off)
Surface(
onClick = { if (enabled) onCheckedChange(!checked) },
enabled = enabled,
shape = RoundedCornerShape(14.dp),
color = if (checked) activeColor.copy(alpha = 0.18f) else CyberCardElevated,
border = BorderStroke(1.5.dp, if (checked) activeColor else CyberCardBorder),
modifier = modifier,
) {
Row(
Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
verticalAlignment = Alignment.CenterVertically,
horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
Text(
text = stateLabel,
color = if (checked) activeColor else TextSecondary,
style = MaterialTheme.typography.labelLarge,
fontWeight = FontWeight.Bold,
)
Switch(
checked = checked,
onCheckedChange = null,
enabled = enabled,
thumbContent = {
Text(
text = if (checked) "ON" else "OFF",
style = MaterialTheme.typography.labelSmall,
fontWeight = FontWeight.Bold,
)
},
colors = SwitchDefaults.colors(
checkedTrackColor = activeColor,
checkedThumbColor = CyberBlack,
checkedBorderColor = activeColor,
uncheckedTrackColor = CyberBlack,
uncheckedThumbColor = TextPrimaryDark,
uncheckedBorderColor = TextSecondary,
),
)
}
}
}

@Composable
@Suppress("FunctionNaming")
fun ScreenHeading(eyebrow: String, title: String, subtitle: String) {
Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
Text(eyebrow.uppercase(), color = BoosterCyan, style = MaterialTheme.typography.labelMedium)
Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
Text(subtitle, color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
}
}

@Composable
@Suppress("FunctionNaming")
fun SectionHeading(title: String, subtitle: String? = null) {
Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
subtitle?.let { Text(it, color = TextSecondary, style = MaterialTheme.typography.bodyMedium) }
}
}

@Composable
@Suppress("FunctionNaming")
fun HeroPanel(content: @Composable ColumnScope.() -> Unit) {
val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() < 360.dp }
Surface(shape = RoundedCornerShape(16.dp), color = CyberCardBg, border = BorderStroke(1.5.dp, BoosterGold.copy(
    alpha = 0.4f))) {
Column(
Modifier.fillMaxWidth().padding(if (compact) 16.dp else 20.dp),
verticalArrangement = Arrangement.spacedBy(12.dp),
content = content,
)
}
}

@Composable
@Suppress("FunctionNaming")
fun ActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    secondary: Boolean = false,
) {
    val size = modifier.fillMaxWidth().heightIn(min = 48.dp)
    val shape = CutCornerShape(topEnd = 10.dp, bottomStart = 5.dp)
    val padding = PaddingValues(14.dp, 12.dp)
    if (secondary) {
        OutlinedButton(onClick, size, enabled = enabled, shape = shape, contentPadding = padding) {
            Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
        }
    } else {
        Button(onClick, size, enabled = enabled, shape = shape, contentPadding = padding) {
            Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
@Suppress("FunctionNaming")
fun ChoiceFlow(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
@Suppress("FunctionNaming")
fun StatusPill(label: String, color: Color = BoosterCyan) {
Surface(color = color.copy(alpha = .16f), border = BorderStroke(1.dp, color.copy(alpha = .5f)), shape =
    RoundedCornerShape(10.dp)) {
Text(label, Modifier.padding(horizontal = 10.dp, vertical = 5.dp), color = color, style = MaterialTheme
    .typography.labelMedium)
}
}

@Composable
@Suppress("FunctionNaming")
fun Notice(text: String, color: Color = BoosterCyan) {
Surface(color = color.copy(alpha = .12f), border = BorderStroke(1.dp, color.copy(alpha = .35f)), shape =
    RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
Text(text, Modifier.padding(14.dp), color = TextPrimaryDark, style = MaterialTheme.typography.bodyMedium)
}
}

@Composable
@Suppress("FunctionNaming")
fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
Surface(modifier, shape = RoundedCornerShape(14.dp), color = CyberCardElevated) {
Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
Text(label, style = MaterialTheme.typography.labelMedium, color = TextSecondary)
Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
}
}
}

@Composable
@Suppress("FunctionNaming")
fun AdaptivePair(first: @Composable () -> Unit, second: @Composable () -> Unit) {
val fontScale = LocalDensity.current.fontScale
BoxWithConstraints(Modifier.fillMaxWidth()) {
if (maxWidth >= 420.dp * fontScale.coerceAtLeast(1f)) {
Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
Box(Modifier.weight(1f)) { first() }
Box(Modifier.weight(1f)) { second() }
}
} else {
Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { first(); second() }
}
}
}
