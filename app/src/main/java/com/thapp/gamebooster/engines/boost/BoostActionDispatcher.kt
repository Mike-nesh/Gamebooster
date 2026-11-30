package com.thapp.gamebooster.engines.boost

import android.content.Context
import com.thapp.gamebooster.R
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.core.operation.OperationMode
import com.thapp.gamebooster.core.operation.OperationRegistry
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.engines.normal.CatalogNormalActions
import com.thapp.gamebooster.engines.normal.NormalActionsEngine
import com.thapp.gamebooster.engines.session.RootSessionController
import com.thapp.gamebooster.engines.session.SessionTuningEngine
import com.thapp.gamebooster.presentation.catalog.catalogText
import com.thapp.gamebooster.core.operation.CatalogExecutionPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BoostActionDispatcher @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val normal: NormalActionsEngine,
    private val tuning: SessionTuningEngine,
    private val catalogNormal: CatalogNormalActions,
    private val rootController: RootSessionController,
) {
    suspend fun dispatch(actionNumber: Int, targetPackage: String, value: String? = null,
        manualConfirmed: Boolean = false): OperationReport {
        val id = OperationId.fromLegacyNumber(actionNumber)
            ?: return OperationReport.notExecuted(
                context.getString(R.string.message_unknown_action_35),
                context.getString(R.string.message_catalog_36),
                context.getString(R.string.message_not_executed_37),
            )
        val descriptor = OperationRegistry.get(id)
        fun denied(reason: String, status: VerificationStatus = VerificationStatus.NOT_SUPPORTED) =
            OperationReport.notExecuted(
            context.catalogText(descriptor.advertisedTitle),
            context.catalogText(descriptor.advertisedMechanism),
            reason,
            authorizationRequirement = when (id.requiredMode) {
                OperationMode.NORMAL -> OperationReport.AuthorizationRequirement.NORMAL
                OperationMode.SHELL -> OperationReport.AuthorizationRequirement.SHELL
                OperationMode.ROOT -> OperationReport.AuthorizationRequirement.ROOT
            },
            verificationStatus = status,
            operationId = id.name,
        )
        CatalogExecutionPolicy.blockReason(descriptor)?.let { return denied(context.catalogText(it)) }
        if (actionNumber !in CatalogExecutionPolicy.adapterValidatedInputs && !descriptor.accepts(value)) {
            return denied(context.getString(R.string.message_select_a_valid_value_for_this_function_38))
        }
        val requiresManualConfirm = CatalogExecutionPolicy.requiresManualConfirmation(descriptor)
        if (requiresManualConfirm && !manualConfirmed) {
            return denied(context.getString(R.string.message_confirm_the_manual_setting_warning_first_39))
        }
        if (id.requiredMode == OperationMode.ROOT && tuning.selectedMode != AuthorizationMode.ROOT_DIRECT) {
            return denied(context.getString(R.string
                .message_select_root_explicitly_the_channel_will_not_change_auto_40), VerificationStatus.REQUIRES_ROOT)
        }
        if (id.requiredMode == OperationMode.SHELL && tuning.selectedMode == AuthorizationMode.NORMAL &&
            id !in setOf(OperationId.DESACTIVAR_VIBRACION_HAPTICA_EN_PARTIDA,
                OperationId.FIJAR_BRILLO_MANUAL_DESACTIVAR_ADAPTATIVO)) {
            return denied(context.getString(R.string.message_select_shell_or_root_explicitly_41),
                VerificationStatus.REQUIRES_SHELL)
        }
        if (id in setOf(OperationId.MODO_BATERIA_CRITICA_DESACTIVA_BOOSTS_SI_15,
            OperationId.THERMAL_SESSION_GUARD)) tuning.enforceSessionLimits()
        val report = when {
            id in setOf(OperationId.BLOQUEAR_NOTIFICACIONES_DE_APPS_NO_JUEGO,
                OperationId.MODO_SOLO_ESTE_JUEGO_SCREEN_PINNING,
                    OperationId.MODO_BATERIA_CRITICA_DESACTIVA_BOOSTS_SI_15,
                        OperationId.MODO_CARGANDO_ADAPTA_BOOST_TERMICO,
                            OperationId.RECORDATORIO_DE_PAUSA_SALUDABLE,
                                OperationId.DESACTIVAR_VIBRACION_HAPTICA_EN_PARTIDA,
                                    OperationId.FIJAR_BRILLO_MANUAL_DESACTIVAR_ADAPTATIVO) ->
                                        normal.executeActionByNumber(actionNumber,
                targetPackage, value)
            // Retired Shizuku shortcuts must pass through the typed,
            // journaled and capability-checked tuning engine instead.
            id in setOf(OperationId.GAME_MODE_API_MODO_PERFORMANCE,
                OperationId.REDUCCION_DE_RESOLUCION_AL_85_SAFE_TEST,
                    OperationId.FORZAR_120HZ_PEAK_MIN_REFRESH_RATE,
                        OperationId.ACTIVAR_CACHED_APPS_FREEZER_ANDROID_11,
                            OperationId.DESACTIVAR_BLUETOOTH_CON_CONFIRMACION) ->
                tuning.apply(actionNumber, targetPackage, value, manualConfirmed)
            id in setOf(OperationId.PROTEGER_EL_PROCESO_DEL_JUEGO_CONTRA_OOM_KILLER,
                OperationId.ACTIVAR_BYPASS_CHARGING_ALIMENTACION_DIRECTA) ->
                    rootController.executeRootAction(actionNumber, targetPackage,
                value, manualConfirmed)
            id in setOf(OperationId.WHITELIST_DE_USUARIO_APPS_QUE_NUNCA_SE_TOCAN,
                OperationId.SNAPSHOT_Y_ROLLBACK_AUTOMATICO_EN_BOOT_EMERGENCY, OperationId.AIRPLANE_SETTINGS,
                    OperationId.GAME_PROFILE_PRESET, OperationId.GAME_GENRE_PROFILE,
                        OperationId.THERMAL_SESSION_GUARD, OperationId.OVERLAY_METRICS,
                            OperationId.OVERLAY_CONFIGURATION, OperationId.RECORDING_PROTECTION,
                                OperationId.SAFE_REVERSIBLE_MODE, OperationId.CONNECTION_DIAGNOSTIC,
                                    OperationId.PERMISSION_DIAGNOSTIC, OperationId.GAME_DIAGNOSTIC,
                                        OperationId.THERMAL_DIAGNOSTIC) ->
                catalogNormal.execute(actionNumber, targetPackage, value)
            else -> tuning.apply(actionNumber, targetPackage, value, manualConfirmed)
        }
        return report.copy(
            action = context.catalogText(descriptor.advertisedTitle),
            operationId = id.name,
            method = "${context.catalogText(descriptor.advertisedMechanism)}\n${report.method}",
        )
    }

    fun restoreNormalControls() = normal.restoreAllNormal()
    fun hasPendingNormalControls() = normal.hasPendingControls()
}
