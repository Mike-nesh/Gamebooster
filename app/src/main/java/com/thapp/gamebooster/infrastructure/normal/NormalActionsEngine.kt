package com.thapp.gamebooster.infrastructure.normal

import android.content.Context
import com.thapp.gamebooster.R
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.engines.normal.actions.NormalDeviceControllers
import com.thapp.gamebooster.engines.normal.actions.NormalPowerActions
import com.thapp.gamebooster.engines.normal.actions.NormalSessionActions
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

// User-facing NORMAL action defaults are shared with the catalog.
private const val DEFAULT_BREAK_MINUTES = 45
private const val DEFAULT_BRIGHTNESS_PERCENT = 80


@Singleton
class NormalActionsEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val power: NormalPowerActions,
    private val session: NormalSessionActions,
    private val controllers: NormalDeviceControllers,
) {
    suspend fun executeActionByNumber(actionNumber: Int, targetPackage: String, value: String? =
        null): OperationReport = when (OperationId.fromLegacyNumber(actionNumber)) {
        OperationId.BLOQUEAR_NOTIFICACIONES_DE_APPS_NO_JUEGO -> controllers.applyNotificationFilter(value != "off")
        OperationId.MODO_SOLO_ESTE_JUEGO_SCREEN_PINNING -> controllers.verifyKeepAliveService()
        OperationId.MODO_BATERIA_CRITICA_DESACTIVA_BOOSTS_SI_15 -> power.evaluateBatteryCrisis(null)
        OperationId.MODO_CARGANDO_ADAPTA_BOOST_TERMICO -> power.evaluateChargingThermalAdaptation()
        OperationId.RECORDATORIO_DE_PAUSA_SALUDABLE -> session.executeBreakReminderSchedule(
            value?.toIntOrNull() ?: DEFAULT_BREAK_MINUTES)
        OperationId.DESACTIVAR_VIBRACION_HAPTICA_EN_PARTIDA -> controllers.applyTouchHapticsAndSoundsOff()
        OperationId.FIJAR_BRILLO_MANUAL_DESACTIVAR_ADAPTATIVO -> controllers.applyBrightnessLimit(
            value?.toIntOrNull() ?: DEFAULT_BRIGHTNESS_PERCENT)
        else -> OperationReport.notExecuted(
            context.getString(R.string.remaining_message_normal_operation_1_s_60, (actionNumber).toString()),
            context.getString(R.string.remaining_message_normal_mode_61),
            context.getString(R.string.remaining_message_no_executor_available_for_this_operation_62),
        )
    }

    fun restoreAllNormal() = controllers.restoreAllNormalSettings()
    fun hasPendingControls() = controllers.hasPendingSettings()
}
