package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.core.result.OperationReport

// Saved profile refresh rates are translated into typed catalog actions.
private const val PROFILE_REFRESH_ULTRA_HZ = 120
private const val PROFILE_REFRESH_HIGH_HZ = 90
private const val PROFILE_REFRESH_NORMAL_HZ = 60


internal suspend fun SessionTuningEngine.applySavedProfile(pkg: String, force: Boolean = false): List<OperationReport> {
    if ((force || sessionPackage() != pkg) && pending()) {
        val restored = restore()
        if (!restored.wasVerified) return listOf(restored)
    }
    inhibitedPackage = null
    if (!force && !autoEnabled(pkg)) return emptyList()
    val profile = profiles.getProfile(pkg) ?: return emptyList()
    val result = mutableListOf<OperationReport>()
    if (profile.doNotDisturbEnabled) result += apply(OperationId.AUTO_DND_AL_DETECTAR_JUEGO.legacyNumber, pkg)
    val effectiveMode = resolveEffectiveChannel()
    if (effectiveMode != AuthorizationMode.NORMAL && vip.isVipEffectiveForCurrentSession) {
        profile.preferredRefreshRateHz?.let { hz ->
            val number = when (hz.toInt()) {
                PROFILE_REFRESH_ULTRA_HZ -> OperationId.FORZAR_120HZ_PEAK_MIN_REFRESH_RATE.legacyNumber
                PROFILE_REFRESH_HIGH_HZ -> OperationId.FORZAR_90HZ_EQUILIBRADO.legacyNumber
                PROFILE_REFRESH_NORMAL_HZ -> OperationId.FORZAR_60HZ_AHORRO_TERMICO.legacyNumber
                else -> null
            }
            if (number != null) result += apply(number, pkg)
        }
        profile.preferredDns?.let { dns ->
            val dnsAction = when {
                dns.contains("one.one.one.one") || dns.contains("cloudflare") || dns == "1.1.1.1" ->
                    OperationId.DNS_PRIVADO_CLOUDFLARE_1_1_1_1.legacyNumber
                dns.contains("dns.google") || dns == "8.8.8.8" -> OperationId.DNS_PRIVADO_GOOGLE_8_8_8_8.legacyNumber
                dns.contains("quad9") || dns == "9.9.9.9" -> OperationId.DNS_PRIVADO_QUAD9_9_9_9_9.legacyNumber
                else -> null
            }
            if (dnsAction != null) result += apply(dnsAction, pkg)
        }
        result += apply(OperationId.GAME_INTERVENTION_DOWNSCALE_0_85_120_FPS.legacyNumber, pkg)
    }
    return result
}

internal fun SessionTuningEngine.resolveEffectiveChannel(): AuthorizationMode = selectedMode
