package com.thapp.gamebooster.core.util

import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

fun Long.toReadableStorageSize(): String {
    if (this <= 0L) return "0 B"
    if (this < 1024L) return "$this B"

    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    val digitGroups = (ln(this.toDouble()) / ln(1024.0)).toInt()
        .coerceIn(0, units.lastIndex)
    val value = this / 1024.0.pow(digitGroups.toDouble())

    return String.format(Locale.getDefault(), "%.1f %s", value, units[digitGroups])
}

fun Long.toReadableDuration(): String {
    val totalSeconds = (this / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L

    return when {
        hours > 0L -> "${hours}h ${minutes}m ${seconds}s"
        minutes > 0L -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}

fun Int.coercePercentage(): Int = this.coerceIn(0, 100)
