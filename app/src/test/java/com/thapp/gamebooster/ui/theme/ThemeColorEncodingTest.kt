package com.thapp.gamebooster.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.toArgb
import com.thapp.gamebooster.ui.design.OemBrand
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeColorEncodingTest {
    @Test
    fun darkAndLightThemeColorsHaveValidSrgbEncoding() {
        listOf(GamerDarkColorScheme, GamerLightColorScheme)
            .flatMap(::themeColors)
            .forEach { color ->
                assertEquals(ColorSpaces.Srgb, color.colorSpace)
                color.toArgb()
            }

        assertEquals(0xFFE2E8F0UL.toInt(), GamerDarkColorScheme.onBackground.toArgb())
        assertEquals(0xFF0F172AUL.toInt(), GamerLightColorScheme.onBackground.toArgb())
    }

    @Test
    fun manufacturerAccentColorsHaveValidSrgbEncoding() {
        OemBrand.entries.forEach { brand ->
            assertEquals(brand.name, ColorSpaces.Srgb, brand.accent.colorSpace)
            brand.accent.toArgb()
        }
        assertEquals(0xFFFF4D6DUL.toInt(), OemBrand.ALCATEL.accent.toArgb())
    }

    private fun themeColors(scheme: ColorScheme): List<Color> = listOf(
        scheme.primary, scheme.onPrimary, scheme.primaryContainer, scheme.onPrimaryContainer,
        scheme.secondary, scheme.onSecondary, scheme.secondaryContainer,
        scheme.onSecondaryContainer, scheme.tertiary, scheme.onTertiary,
        scheme.background, scheme.onBackground, scheme.surface, scheme.onSurface,
        scheme.surfaceVariant, scheme.onSurfaceVariant, scheme.outline,
        scheme.surfaceContainer, scheme.surfaceContainerHigh, scheme.error, scheme.onError,
    )
}
