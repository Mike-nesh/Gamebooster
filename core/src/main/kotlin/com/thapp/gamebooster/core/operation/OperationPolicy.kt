package com.thapp.gamebooster.core.operation

object OperationPolicy {

    private val automaticReadOnlyActions = setOf(21, 22, 25)

    private val selfOrGlobalNormalOperations = setOf(
        OperationId.AUTO_DND_AL_DETECTAR_JUEGO,
        OperationId.DND_TEMPORAL_CON_TEMPORIZADOR_30M_1H_2H,
        OperationId.MODO_CONCENTRACION_DND_SILENCIAR_MENSAJERIA,
        OperationId.MODO_POST_SESION_EXTENDER_DND_5_MIN,
        OperationId.BLOQUEO_DE_LLAMADAS_NO_PRIORITARIAS,
        OperationId.MODO_ESPEJO_PARA_STREAMERS_OCULTAR_POPUPS,
        OperationId.ESCALA_DE_ANIMACION_0_5X_PROPIA_APP,
        OperationId.FORCE_GPU_RENDERING_PROPIA_APP,
        OperationId.LIMITAR_PROCESOS_EN_CACHE_NIVEL_NORMAL,
        OperationId.CONSULTAR_GAMEMANAGER_ANDROID_12,
        OperationId.REPORTAR_GAMESTATE_AL_SISTEMA_ANDROID_13,
        OperationId.MODO_INMERSIVO_PROPIA_APP,
        OperationId.MODO_OSCURO_OLED_AHORRO_EN_PANTALLAS_OLED,
        OperationId.MODO_PIP_HUD_COMPACTO_DEL_BOOSTER,
        OperationId.KILLBACKGROUNDPROCESSES_DE_APPS_NO_EXENTAS,
        OperationId.BLOQUEAR_NOTIFICACIONES_DE_APPS_NO_JUEGO,
        OperationId.LIMPIAR_PROCESOS_EN_CACHE_TRAS_BOOST,
        OperationId.MODO_SOLO_ESTE_JUEGO_SCREEN_PINNING,
        OperationId.MODO_BATERIA_CRITICA_DESACTIVA_BOOSTS_SI_15,
        OperationId.MODO_CARGANDO_ADAPTA_BOOST_TERMICO,
        OperationId.HISTORIAL_DE_SESIONES_CON_METRICAS,
        OperationId.COMPARATIVA_ANTES_DESPUES_POR_BOOST,
        OperationId.RECORDATORIO_DE_PAUSA_SALUDABLE,
    )

    private val packageTargetedPrivilegedOperations = setOf(
        OperationId.MODO_INMERSIVO_DEL_SISTEMA_PARA_EL_JUEGO,
        OperationId.RESTRINGIR_RED_EN_2O_PLANO_POR_APP,
        OperationId.GAME_MODE_API_MODO_PERFORMANCE,
        OperationId.GAME_MODE_API_MODO_BATTERY,
        OperationId.GAME_INTERVENTION_DOWNSCALE_0_85_120_FPS,
        OperationId.GAME_INTERVENTION_DOWNSCALE_0_75_90_FPS,
        OperationId.DRIVER_GRAFICO_ANGLE_POR_PAQUETE,
        OperationId.HABILITAR_CAPA_GPU_VULKAN_POR_PAQUETE,
        OperationId.LIMPIAR_CACHE_CODE_CACHE_DEL_JUEGO,
        OperationId.HIBERNAR_APPS_PESADAS_SELECCIONADAS,
        OperationId.TRIM_DE_MEMORIA_A_PROCESOS_EN_CACHE,
        OperationId.APP_STANDBY_BUCKET_WORKING_SET,
        OperationId.EXIMIR_AL_JUEGO_DE_DOZE_APP_STANDBY,
        OperationId.METRICAS_EXACTAS_DE_FRAMETIME_JANK_P95_P99,
        OperationId.TIEMPOS_REALES_DE_COMPOSICION_SURFACEFLINGER,
        OperationId.AFINIDAD_DE_CPU_TASKSET_A_NUCLEOS_BIG_PRIME,
        OperationId.PRIORIDAD_MAXIMA_DE_CPU_E_I_O_RENICE_15_IONICE,
        OperationId.PROTEGER_EL_PROCESO_DEL_JUEGO_CONTRA_OOM_KILLER,
        OperationId.COMPILACION_AOT_GUIADA_POR_PERFIL_SPEED_PROFILE,
        OperationId.LIMPIAR_CACHE_DE_SHADERS_VULKAN_OPENGL_Y_DALVIK,
    )

    fun filterBatch(candidates: List<Int>): List<Int> =
        candidates.filter { it in automaticReadOnlyActions }.distinct()

    fun requiresExternalGamePackage(operationId: OperationId): Boolean {
        OperationRegistry.descriptors.firstOrNull { it.id == operationId }?.let { return it.requiresGame }
        return when (operationId.requiredMode) {
            OperationMode.NORMAL -> operationId !in selfOrGlobalNormalOperations
            OperationMode.SHELL,
            OperationMode.ROOT -> operationId in packageTargetedPrivilegedOperations
        }
    }
}
