package com.thapp.gamebooster.engines.thermal

import com.thapp.gamebooster.R

import com.thapp.gamebooster.core.shell.ShellRunner
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class ThermalZone(
    val zoneId: Int,
    val type: String,
    val temperatureMilliCelsius: Long,
    val isPlausible: Boolean,
) {
    val temperatureCelsius: Float
        get() = temperatureMilliCelsius / 1000f
}

data class ThermalZoneReport(
    val readable: Boolean,
    val reason: String,
    val zones: List<ThermalZone>,
    val hottestZone: ThermalZone?,
    val timestampMillis: Long,
)

@Singleton
class ThermalZoneReader @Inject constructor(@ApplicationContext private val context: Context) {

    suspend fun readZones(runner: ShellRunner?): ThermalZoneReport {
        val now = System.currentTimeMillis()

        if (runner == null) {
            return ThermalZoneReport(
                readable = false,
                reason = context.getString(R.string
                    .legacy_message_reading_raw_thermal_zones_requires_root_42),
                zones = emptyList(),
                hottestZone = null,
                timestampMillis = now,
            )
        }

        val listingOutput = runner.run(
            "ls -1 /sys/class/thermal/",
            PROBE_TIMEOUT_MILLIS,
        )

        if (!listingOutput.isSuccess || listingOutput.stdout.isBlank()) {
            return ThermalZoneReport(
                readable = false,
                reason = context.getString(R.string
                    .legacy_message_the_kernel_does_not_expose_thermal_zones_in_sys_class_t_44),
                zones = emptyList(),
                hottestZone = null,
                timestampMillis = now,
            )
        }

        val zoneIds = listingOutput.stdout
            .lineSequence()
            .mapNotNull { line ->
                ZONE_REGEX.find(line.trim())?.groupValues?.get(1)?.toIntOrNull()
            }
            .distinct()
            .sorted()
            .take(MAX_ZONES)
            .toList()

        if (zoneIds.isEmpty()) {
            return ThermalZoneReport(
                readable = false,
                reason = context.getString(R.string.legacy_message_no_valid_thermal_zones_found_45),
                zones = emptyList(),
                hottestZone = null,
                timestampMillis = now,
            )
        }

        val zones = mutableListOf<ThermalZone>()
        for (zoneId in zoneIds) {
            val zone = readZone(runner, zoneId)
            if (zone != null) {
                zones += zone
            }
        }

        if (zones.isEmpty()) {
            return ThermalZoneReport(
                readable = false,
                reason = context.getString(R.string
                    .legacy_message_the_zones_exist_but_their_values_could_not_be_read_46),
                zones = emptyList(),
                hottestZone = null,
                timestampMillis = now,
            )
        }

        val hottest = zones.filter { it.isPlausible }.maxByOrNull { it.temperatureMilliCelsius }

        return ThermalZoneReport(
            readable = hottest != null,
            reason = if (hottest == null) context.getString(R.string
                .legacy_message_nodes_were_read_but_none_reported_a_valid_temperature_47)
                else context.getString(R.string.legacy_message_zones_read_1_s_hottest_2_s_3_s_c_48, (zones.size)
                    .toString(), hottest.type, (hottest.temperatureCelsius).toString()),
            zones = zones,
            hottestZone = hottest,
            timestampMillis = now,
        )
    }

    private suspend fun readZone(
        runner: ShellRunner,
        zoneId: Int,
    ): ThermalZone? {
        val basePath = "/sys/class/thermal/thermal_zone$zoneId"

        val typeOutput = runner.run(
            "cat $basePath/type",
            PROBE_TIMEOUT_MILLIS,
        )
        if (!typeOutput.isSuccess) return null
        val type = typeOutput.stdout.trim().ifBlank { "zone$zoneId" }

        val tempOutput = runner.run(
            "cat $basePath/temp",
            PROBE_TIMEOUT_MILLIS,
        )
        if (!tempOutput.isSuccess) return null
        val milliCelsius = tempOutput.stdout.trim().toLongOrNull() ?: return null

        val plausible = milliCelsius in MIN_PLAUSIBLE_MILLI_C..MAX_PLAUSIBLE_MILLI_C

        return ThermalZone(
            zoneId = zoneId,
            type = type,
            temperatureMilliCelsius = milliCelsius,
            isPlausible = plausible,
        )
    }

    private companion object {
        const val PROBE_TIMEOUT_MILLIS = 3000L
        const val MAX_ZONES = 40
        const val MIN_PLAUSIBLE_MILLI_C = -30_000L
        const val MAX_PLAUSIBLE_MILLI_C = 120_000L
        val ZONE_REGEX = Regex("""^thermal_zone(\d+)$""")
    }
}
