package com.thapp.gamebooster.ui.boost

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.thapp.gamebooster.ui.design.BoosterGlyph
import com.thapp.gamebooster.ui.design.GlyphIcon
import com.thapp.gamebooster.ui.games.InstalledGame
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.CyberCardBorder
import com.thapp.gamebooster.ui.theme.CyberCardElevated
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
@Suppress("FunctionNaming")
internal fun NeonGameShortcut(game: InstalledGame, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(initialValue = null, game.packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(game.packageName)
                    .toBitmap(width = 96, height = 96).asImageBitmap()
            }.getOrNull()
        }
    }
    Column(Modifier.width(66.dp).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Surface(modifier = Modifier.size(56.dp), shape = RoundedCornerShape(13.dp),
            color = CyberCardElevated, border = BorderStroke(1.dp, CyberCardBorder)) {
            if (icon != null) {
                Image(icon as ImageBitmap, contentDescription = game.label,
                    modifier = Modifier.size(56.dp), contentScale = ContentScale.Fit)
            } else {
                Box(contentAlignment = Alignment.Center) {
                    GlyphIcon(BoosterGlyph.GAME, tint = BoosterCyan)
                }
            }
        }
        Text(game.label, color = Color.White, fontSize = 10.sp, textAlign = TextAlign.Center,
            maxLines = 2, lineHeight = 12.sp, overflow = TextOverflow.Ellipsis)
    }
}
