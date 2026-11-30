package com.thapp.gamebooster.monitor.diagnostics

import com.thapp.gamebooster.R

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.thapp.gamebooster.monitor.SystemMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DiagnosticsCollector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val systemMonitor: SystemMonitor,
) {

    fun collect(): DiagnosticsReport {
        val snapshot = systemMonitor.captureSnapshot()
        val sections = buildList {
            add(deviceSection())
            add(runtimeSection())
            add(snapshotSection(snapshot))
        }
        val rawText = buildRawText(sections)

        return DiagnosticsReport(
            generatedAtMillis = snapshot.capturedAtMillis,
            sections = sections,
            rawText = rawText,
        )
    }

    private fun deviceSection(): DiagnosticsReport.Section {
        return DiagnosticsReport.Section(
            title = context.getString(R.string.diagnostics_message_device_0),
            lines = listOf(
                context.getString(R.string.diagnostics_message_manufacturer_1_s_1,
                    Build.MANUFACTURER.orEmpty().ifBlank { context.getString(
                        R.string.diagnostics_message_unknown_42) }),
                context.getString(R.string.diagnostics_message_brand_1_s_2, Build.BRAND.orEmpty(
                    ).ifBlank { context.getString(R.string.diagnostics_message_unknown_42) }),
                context.getString(R.string.diagnostics_message_model_1_s_3, Build.MODEL.orEmpty(
                    ).ifBlank { context.getString(R.string.diagnostics_message_unknown_42) }),
                context.getString(R.string.diagnostics_message_product_1_s_4, Build.PRODUCT.orEmpty(
                    ).ifBlank { context.getString(R.string.diagnostics_message_unknown_42) }),
                context.getString(R.string.diagnostics_message_device_1_s_5, Build.DEVICE.orEmpty(
                    ).ifBlank { context.getString(R.string.diagnostics_message_unknown_42) }),
                context.getString(R.string.diagnostics_message_android_1_s_api_2_s_6, Build.VERSION.RELEASE,
                    (Build.VERSION.SDK_INT).toString()),
                context.getString(R.string.diagnostics_message_abis_1_s_7, Build.SUPPORTED_ABIS.joinToString()),
            ),
        )
    }

    private fun runtimeSection(): DiagnosticsReport.Section {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memoryInfo = ActivityManager.MemoryInfo().also { info ->
            activityManager?.getMemoryInfo(info)
        }

        return DiagnosticsReport.Section(
            title = context.getString(R.string.diagnostics_message_runtime_8),
            lines = listOf(
                context.getString(R.string.diagnostics_message_total_ram_1_s_9, formatBytes(memoryInfo.totalMem)),
                context.getString(R.string.diagnostics_message_available_ram_1_s_10, formatBytes(memoryInfo.availMem)),
                context.getString(R.string.diagnostics_message_low_ram_device_1_s_11,
                    (activityManager?.isLowRamDevice == true).toString()),
                context.getString(R.string.diagnostics_message_low_memory_flag_1_s_12,
                    (memoryInfo.lowMemory).toString()),
            ),
        )
    }

    private fun snapshotSection(
        snapshot: com.thapp.gamebooster.monitor.MonitorSnapshot,
    ): DiagnosticsReport.Section {
        val lines = buildList {
            snapshot.frameRate?.let { frameRate ->
                if (frameRate.isReliable) {
                    add(context.getString(R.string.diagnostics_message_current_fps_1_s_13, "%.1f".format(
                        frameRate.framesPerSecond)))
                    add(context.getString(R.string.diagnostics_message_average_frame_time_1_s_ms_14,
                        "%.2f".format(frameRate.averageFrameTimeMillis)))
                    add(context.getString(R.string.diagnostics_message_maximum_frame_time_1_s_ms_15,
                        (frameRate.maximumFrameTimeMillis).toString()))
                } else {
                    add(context.getString(R.string.diagnostics_message_fps_insufficient_sample_1_s_frames_16,
                        (frameRate.sampleCount).toString()))
                }
            } ?: add(context.getString(R.string.diagnostics_message_fps_unmeasured_17))

            snapshot.battery?.let { battery ->
                battery.levelPercent?.let { level -> add(context.getString(
                    R.string.diagnostics_message_battery_1_s_18, (level).toString())) }
                battery.temperatureCelsius?.let { temp -> add(context.getString(
                    R.string.diagnostics_message_battery_temperature_1_s_c_19, (temp).toString())) }
                battery.voltageMilliVolts?.let { voltage -> add(context.getString(
                    R.string.diagnostics_message_voltage_1_s_mv_20, (voltage).toString())) }
                battery.currentMicroAmps?.let { current -> add(context.getString(
                    R.string.diagnostics_message_current_1_s_a_21, (current).toString())) }
                add(context.getString(R.string.diagnostics_message_status_1_s_22, battery.statusLabel))
            } ?: add(context.getString(R.string.diagnostics_message_battery_unavailable_23))

            snapshot.memory?.let { memory ->
                add(context.getString(R.string.diagnostics_message_used_ram_1_s_24, (memory.usedPercent).toString()))
                add(context.getString(R.string.diagnostics_message_used_ram_bytes_1_s_25,
                    (memory.usedBytes).toString()))
            } ?: add(context.getString(R.string.diagnostics_message_memory_unavailable_26))
        }

        return DiagnosticsReport.Section(
            title = context.getString(R.string.diagnostics_message_live_snapshot_27),
            lines = lines,
        )
    }

    private fun buildRawText(
        sections: List<DiagnosticsReport.Section>,
    ): String {
        val builder = StringBuilder(1024)
        sections.forEachIndexed { index, section ->
            if (index > 0) builder.append('\n')
            builder.append("== ").append(section.title).append(" ==\n")
            section.lines.forEach { line ->
                builder.append("- ").append(line).append('\n')
            }
        }
        return builder.toString()
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var index = 0
        while (value >= 1024.0 && index < units.lastIndex) {
            value /= 1024.0
            index++
        }
        return "%.1f %s".format(value, units[index])
    }
}
