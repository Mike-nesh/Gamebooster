// Named typography slots define their font and line-height scales.
@file:Suppress("MagicNumber")

package com.thapp.gamebooster.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp,
)

val GameBoosterTypography = Typography(
    headlineLarge = type(28, 34, FontWeight.Bold),
    headlineMedium = type(24, 30, FontWeight.Bold),
    headlineSmall = type(22, 28, FontWeight.Bold),
    titleLarge = type(18, 26, FontWeight.Bold),
    titleMedium = type(16, 24, FontWeight.SemiBold),
    titleSmall = type(14, 20, FontWeight.SemiBold),
    bodyLarge = type(16, 24),
    bodyMedium = type(14, 20),
    bodySmall = type(12, 18),
    labelLarge = type(14, 20, FontWeight.SemiBold),
    labelMedium = type(12, 16, FontWeight.Bold), // Hice las etiquetas (labels) bold para más nitidez
    labelSmall = type(11, 16, FontWeight.Medium),
)
