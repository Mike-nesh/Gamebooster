package com.thapp.gamebooster.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Theme color tokens are 32-bit packed ARGB values.
private const val DARK_ON_PRIMARY_ARGB = 0xFF001F26UL
private const val DARK_PRIMARY_CONTAINER_ARGB = 0xFF003642UL
private const val DARK_ON_PRIMARY_CONTAINER_ARGB = 0xFFB8EAFFUL
private const val DARK_ON_SECONDARY_ARGB = 0xFF24124CUL
private const val DARK_SECONDARY_CONTAINER_ARGB = 0xFF2E1A68UL
private const val DARK_ON_SECONDARY_CONTAINER_ARGB = 0xFFEADDFFUL
private const val DARK_ON_TERTIARY_ARGB = 0xFF00210EUL
private const val DARK_ON_BACKGROUND_ARGB = 0xFFE2E8F0UL
private const val DARK_ON_SURFACE_ARGB = 0xFFF1F5F9UL
private const val DARK_ERROR_ARGB = 0xFFFF8585UL
private const val DARK_ON_ERROR_ARGB = 0xFF370007UL
private const val LIGHT_ON_BACKGROUND_AND_SURFACE_ARGB = 0xFF0F172AUL
private const val LIGHT_ON_SURFACE_VARIANT_ARGB = 0xFF475569UL

internal val GamerDarkColorScheme = darkColorScheme(
    primary = CyberPrimaryCyan,
    onPrimary = Color(DARK_ON_PRIMARY_ARGB.toInt()),
    primaryContainer = Color(DARK_PRIMARY_CONTAINER_ARGB.toInt()),
    onPrimaryContainer = Color(DARK_ON_PRIMARY_CONTAINER_ARGB.toInt()),
    secondary = CyberSecondaryPurple,
    onSecondary = Color(DARK_ON_SECONDARY_ARGB.toInt()),
    secondaryContainer = Color(DARK_SECONDARY_CONTAINER_ARGB.toInt()),
    onSecondaryContainer = Color(DARK_ON_SECONDARY_CONTAINER_ARGB.toInt()),
    tertiary = CyberTertiaryEmerald,
    onTertiary = Color(DARK_ON_TERTIARY_ARGB.toInt()),
    background = CyberBackgroundDark,
    onBackground = Color(DARK_ON_BACKGROUND_ARGB.toInt()),
    surface = CyberSurfaceDark,
    onSurface = Color(DARK_ON_SURFACE_ARGB.toInt()),
    surfaceVariant = CyberSurfaceVariantDark,
    onSurfaceVariant = TextSecondary,
    outline = CyberCardBorder,
    surfaceContainer = CyberCardBg,
    surfaceContainerHigh = CyberCardElevated,
    error = Color(DARK_ERROR_ARGB.toInt()),
    onError = Color(DARK_ON_ERROR_ARGB.toInt()),
)

internal val GamerLightColorScheme = lightColorScheme(
    primary = CyberPrimaryBlueLight,
    onPrimary = Color.White,
    secondary = CyberSecondaryIndigoLight,
    onSecondary = Color.White,
    tertiary = CyberTertiaryGreenLight,
    onTertiary = Color.White,
    background = CyberBackgroundLight,
    onBackground = Color(LIGHT_ON_BACKGROUND_AND_SURFACE_ARGB.toInt()),
    surface = CyberSurfaceLight,
    onSurface = Color(LIGHT_ON_BACKGROUND_AND_SURFACE_ARGB.toInt()),
    surfaceVariant = CyberSurfaceVariantLight,
    onSurfaceVariant = Color(LIGHT_ON_SURFACE_VARIANT_ARGB.toInt()),
)

@Composable
@Suppress("FunctionNaming")
fun GameBoosterTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) GamerDarkColorScheme else GamerLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = GameBoosterTypography,
        shapes = androidx.compose.material3.Shapes(
            small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        ),
        content = content,
    )
}
