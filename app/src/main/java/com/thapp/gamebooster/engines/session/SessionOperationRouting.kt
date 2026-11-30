package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.R

import android.app.NotificationManager

internal suspend fun SessionTuningEngine.dispatchOperation(number: Int, pkg: String,
    value: String?): TuningOutcome = when (val operation = OperationId.fromLegacyNumber(number)) {
    OperationId.AUTO_DND_AL_DETECTAR_JUEGO -> dnd.enable(if (value == "alarms") NotificationManager
        .INTERRUPTION_FILTER_ALARMS else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
    OperationId.MODO_CONCENTRACION_DND_SILENCIAR_MENSAJERIA -> dnd.enable(
        NotificationManager.INTERRUPTION_FILTER_ALARMS)
    OperationId.PERFILES_AUTOMATICOS_POR_JUEGO -> {
        setAuto(pkg, !autoEnabled(pkg))
        TuningOutcome(
            true,
            false,
            if (autoEnabled(pkg)) context.getString(R.string
                .session_message_automatic_profile_enabled_when_launching_from_games_26) else context.getString(
                R.string.session_message_automatic_profile_disabled_27),
        )
    }
    OperationId.FORZAR_120HZ_PEAK_MIN_REFRESH_RATE, OperationId.FORZAR_90HZ_EQUILIBRADO,
        OperationId.FORZAR_60HZ_AHORRO_TERMICO -> refreshRate(
        value?.toFloatOrNull() ?: when (operation) {
            OperationId.FORZAR_120HZ_PEAK_MIN_REFRESH_RATE -> 120f
            OperationId.FORZAR_90HZ_EQUILIBRADO -> 90f
            else -> 60f
        },
    )
    OperationId.REDUCCION_DE_RESOLUCION_AL_85_SAFE_TEST,
        OperationId.REDUCCION_DE_RESOLUCION_AL_75_SAFE_TEST -> intervention(pkg, when (value) {
        "100" -> "1.0"
        "85" -> "0.85"
        "75" -> "0.75"
        else -> if (operation == OperationId.REDUCCION_DE_RESOLUCION_AL_85_SAFE_TEST) "0.85" else "0.75"
    }, null)
    OperationId.TARGET_FPS -> intervention(pkg, null, requireNotNull(value?.toIntOrNull()))
    OperationId.ADAPTIVE_FPS, OperationId.FRAME_STABILITY, OperationId.PREVENTIVE_THERMAL_PROFILE ->
        startAdaptive(number, pkg, requireNotNull(value?.toIntOrNull()))
    OperationId.APP_STANDBY_BUCKET_WORKING_SET -> transaction.apply(
        listOf("standby:${currentUser()}:$pkg" to "20"), boot())
    OperationId.DESACTIVAR_BLUETOOTH_CON_CONFIRMACION -> transaction.apply(listOf("radio:bluetooth" to "0"), boot())
    OperationId.DESACTIVAR_NFC_DURANTE_LA_SESION -> transaction.apply(listOf("radio:nfc" to "0"), boot())
    OperationId.DNS_PRIVADO_CLOUDFLARE_1_1_1_1 -> when (value) {
        "google" -> applyDns("dns.google")
        "quad9" -> applyDns("dns.quad9.net")
        "opportunistic" -> transaction.apply(listOf("private_dns_mode" to "opportunistic"), boot())
        else -> applyDns("one.one.one.one")
    }
    OperationId.DNS_PRIVADO_GOOGLE_8_8_8_8 -> applyDns("dns.google")
    OperationId.DNS_PRIVADO_QUAD9_9_9_9_9 -> applyDns("dns.quad9.net")
    OperationId.DNS_PRIVADO_MODO_OPORTUNISTA_DOT -> transaction.apply(
        listOf("private_dns_mode" to "opportunistic"), boot())
    OperationId.GAME_MODE_API_MODO_PERFORMANCE, OperationId.GAME_MODE_API_MODO_BATTERY -> gameMode(pkg,
        value?.toIntOrNull() ?: if (operation == OperationId.GAME_MODE_API_MODO_PERFORMANCE) 2 else 3)
    OperationId.GAME_INTERVENTION_DOWNSCALE_0_85_120_FPS -> {
        val profile = requireNotNull(profiles.getProfile(pkg)) {
            context.getString(R.string.session_message_no_profile_is_saved_for_this_game_28)
        }
        intervention(
            pkg = pkg,
            scale = when (profile.preferredResolution) {
                "85%" -> "0.85"
                "75%" -> "0.75"
                else -> "1.0"
            },
            fps = profile.targetFps,
            desiredMode = profile.gameMode.systemValue,
            clearFps = profile.targetFps == null,
        )
    }
    OperationId.SUPRIMIR_HEADS_UP_NOTIFICATIONS_BANNERS -> transaction.apply(
        listOf("heads_up_notifications_enabled" to "0"), boot())
    OperationId.DESACTIVAR_SONIDOS_TACTILES_DEL_SISTEMA -> transaction.apply(
        listOf("sound_effects_enabled" to "0"), boot())
    OperationId.DESACTIVAR_VIBRACION_HAPTICA_EN_PARTIDA -> transaction.apply(
        listOf("haptic_feedback_enabled" to "0"), boot())
    OperationId.GOBERNADOR_CPU_A_PERFORMANCE_EN_TODOS_LOS_CLUSTERES -> cpuGovernor(value ?: "performance")
    OperationId.GOBERNADOR_CPU_A_SCHEDUTIL_BALANCE_TERMICO -> cpuGovernor("schedutil")
    OperationId.LIMITAR_FRECUENCIA_MAXIMA_AL_85_ANTI_THROTTLING -> cpuFrequencyCap()
    OperationId.ACTIVAR_EAS_SCHEDTUNE_UCLAMP_BOOST -> {
        val max = readHardware("/dev/cpuctl/top-app/cpu.uclamp.max")
        require(max == "max" || max?.toDoubleOrNull()?.let { it >= 60.0 } == true) { context.getString(R.string
            .session_message_the_uclamp_limit_does_not_allow_60_29) }
        transaction.apply(listOf("/dev/cpuctl/top-app/cpu.uclamp.min" to "60.00"), boot())
    }
    OperationId.CPU_PROFILE -> transaction.apply(cpuPresetChanges(requireNotNull(value)), boot())
    OperationId.LIMITAR_CORRIENTE_DE_CARGA_MIENTRAS_SE_JUEGA_1_5A -> transaction.apply(chargingChanges(), boot())
    OperationId.CHARGING_PROFILE -> transaction.apply(chargingChanges() + cpuPresetChanges("equilibrado"), boot())
    OperationId.GOBERNADOR_GPU_DEVFREQ_A_PERFORMANCE -> gpuProfile()
    OperationId.ADRENO_MANTENER_RAILES_DE_ENERGIA_GPU_ACTIVOS,
        OperationId.ADRENO_DESACTIVAR_GPU_NAP_THROTTLING_PREMATURO,
            OperationId.ADRENO_ACTIVAR_BUS_SPLIT_PARA_ANCHO_DE_BANDA,
                OperationId.FIJAR_FRECUENCIA_MINIMA_DE_GPU_AL_ESCALON_MEDIO, OperationId.GPU_PROFILE ->
                    gpuControls(number, value)
    else -> TuningOutcome(false, false, context.getString(R.string
        .session_message_operation_1_s_is_not_enabled_on_this_device_30, (number).toString()))
}
