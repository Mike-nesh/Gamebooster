// RUTA EXACTA: app/src/main/java/com/thapp/gamebooster/core/command/FrameWindow.kt
package com.thapp.gamebooster.core.command

import kotlin.math.ceil

data class FrameWindow(
    val fps: Double,
    val p95Millis: Double,
    val frames: Int,
    val seconds: Double,
    val longestGapMillis: Double = 0.0,
    val p99Millis: Double = 0.0,
)

object SurfaceFrameParser {
    fun timestamps(output: String): List<Long> = output.lineSequence().drop(1).mapNotNull { line ->
        val columns = line.trim().split(Regex("\\s+"))
        if (columns.size != 3) null else columns[1].toLongOrNull()?.takeIf { it > 0 && it != Long.MAX_VALUE }
    }.distinct().sorted().toList()

    /** Explicit CLOCK_MONOTONIC boundaries include pauses at both ends of the window. */
    fun summarize(timestamps: Collection<Long>, startNanos: Long, endNanos: Long): FrameWindow? {
        if (startNanos <= 0L || endNanos <= startNanos) return null
        val seconds = (endNanos - startNanos) / 1e9
        if (seconds < 10.0) return null
        val ordered = timestamps.filter { it > startNanos && it <= endNanos }.distinct().sorted()
        val boundaries = listOf(startNanos) + ordered + endNanos
        val gaps = boundaries.zipWithNext { a, b -> (b - a) / 1e6 }
        val sorted = gaps.sorted()
        val p95 = sorted[(ceil(sorted.size * 0.95).toInt() - 1).coerceAtLeast(0)]
        val p99 = sorted[(ceil(sorted.size * 0.99).toInt() - 1).coerceAtLeast(0)]
        return FrameWindow(ordered.size / seconds, p95, ordered.size, seconds, gaps.maxOrNull() ?: 0.0, p99)
    }

    // Compatibility for old callers. The timed benchmark always supplies its real bounds.
    fun summarize(timestamps: Collection<Long>): FrameWindow? {
        val ordered = timestamps.distinct().sorted()
        if (ordered.size < 120) return null
        return summarize(ordered, ordered.first(), ordered.last())
    }

    /**
     * Filtra y prioriza las capas SurfaceView de un paquete en Android 12+ (BLASTBufferQueue).
     * Devuelve las capas candidatas ordenadas priorizando `(BLAST)` y `BBQ` sobre contenedores vacíos.
     */
    fun candidateLayersForPackage(listOutput: String, packageName: String): List<String> {
        val matching = listOutput.lineSequence()
            .map(String::trim)
            .filter { validLayer(it) && (it.contains("$packageName/") || it.contains("[$packageName]")) }
            .distinct()
            .toList()
        if (matching.size <= 1) return matching
        val blastLayers = matching.filter { it.contains("(BLAST)") || it.contains("BLAST") }
        return if (blastLayers.isNotEmpty()) {
            blastLayers + matching.filterNot { it in blastLayers }
        } else {
            matching
        }
    }

    fun validLayer(layer: String): Boolean = layer.startsWith("SurfaceView") && layer.length in 1..512 &&
            layer.all { it.isLetterOrDigit() || it in " ._:/[]()#@+-=" }

    fun latencyCommand(layer: String): String {
        require(validLayer(layer))
        return "dumpsys SurfaceFlinger --latency '$layer'"
    }

    fun allows(command: String): Boolean = command == "dumpsys SurfaceFlinger --list" ||
            command.startsWith("dumpsys SurfaceFlinger --latency '") && command.endsWith("'") &&
            validLayer(command.removePrefix("dumpsys SurfaceFlinger --latency '").removeSuffix("'"))
}
