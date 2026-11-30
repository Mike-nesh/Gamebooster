package com.thapp.gamebooster.ui.diagnostics

import com.thapp.gamebooster.compat.report.CompatibilityFormatter

import android.content.Context
import android.content.Intent
import com.thapp.gamebooster.R

internal fun shareDiagnosticSummary(
    context: Context,
    uiState: DiagnosticsUiState.Success,
) {
    val formatter = CompatibilityFormatter(context)
    val profile = uiState.deviceProfile
    val auth = uiState.authorizationState
    val oem = uiState.oemCompatibility

    val reportText = buildString(1536) {
        val networkFormatter = com.thapp.gamebooster.compat.report.NetworkBackendFormatter(context)
        appendLine(networkFormatter.authorization(auth))
        uiState.networkBackend?.let { appendLine(networkFormatter.network(it)) }
        appendLine(com.thapp.gamebooster.compat.report.HardwareTopologyFormatter(context).format(profile))
        appendLine(context.getString(R.string.diagnostic_report_header))
        appendLine(context.getString(R.string.diagnostic_report_device, formatter.deviceName(profile)))
        appendLine(context.getString(R.string.diagnostic_report_android, formatter.androidVersion(profile)))
        appendLine(context.getString(R.string.diagnostic_report_rom, formatter.romName(profile)))
        appendLine(context.getString(R.string.diagnostic_report_soc, formatter.socName(profile)))
        appendLine(context.getString(R.string.diagnostic_report_gpu, formatter.gpuRenderer(profile)))
        appendLine(context.getString(R.string.diagnostic_report_ram, formatter.totalMemory(profile)))
        appendLine(context.getString(R.string.diagnostic_report_kernel, formatter.kernelVersion(profile)))
        appendLine(context.getString(R.string.diagnostic_report_auth, formatter.authorizationMode(auth.mode),
            auth.details))
        appendLine(context.getString(R.string.diagnostic_report_adapter, oem.displayName))
        appendLine()
        appendLine(context.getString(R.string.diagnostic_report_notes))
        oem.notes.forEach { appendLine(context.getString(R.string.diagnostic_report_note, it)) }
        appendLine()
        appendLine(context.getString(R.string.diagnostic_report_matrix))
        oem.supportedFeatures.values.forEach { f ->
            appendLine(context.getString(R.string.diagnostic_report_feature,
                formatter.featureName(f.featureId), formatter.featureSupport(f.support), f.reason))
        }
    }

    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.diagnostic_report_subject))
        putExtra(Intent.EXTRA_TEXT, reportText)
    }
    runCatching {
        context.startActivity(
            Intent.createChooser(sendIntent, context.getString(R.string.diagnostic_report_export))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
