package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.R
import com.thapp.gamebooster.presentation.AppStrings

object RecoveryPlan {
    suspend fun run(strings: AppStrings, privileged: suspend () -> TuningOutcome, normal: () ->
        TuningOutcome): TuningOutcome {
        val advanced = try { privileged() } catch (error: Exception) {
            TuningOutcome(false, true, strings.get(R.string.recovery_advanced_failed, error.message))
        }
        val ordinary = try { normal() } catch (error: Exception) {
            TuningOutcome(false, true, strings.get(R.string.recovery_dnd_pending, error.message))
        }
        val ok = advanced.verified && ordinary.verified
        return TuningOutcome(ok, !ok, "${advanced.detail} ${ordinary.detail}")
    }
}
