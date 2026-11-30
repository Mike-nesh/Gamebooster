package com.thapp.gamebooster.monitor.diagnostics

data class DiagnosticsReport(
    val generatedAtMillis: Long,
    val sections: List<Section>,
    val rawText: String,
) {
    data class Section(
        val title: String,
        val lines: List<String>,
    )
}
