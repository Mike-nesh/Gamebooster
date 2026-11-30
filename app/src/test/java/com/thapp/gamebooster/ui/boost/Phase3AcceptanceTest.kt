package com.thapp.gamebooster.ui.boost

import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.session.profile.CatalogPresets
import com.thapp.gamebooster.session.profile.ProfileDefaults
import com.thapp.gamebooster.ui.boost.catalog.ActionLevelFilter
import com.thapp.gamebooster.ui.boost.catalog.BoostActionCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3AcceptanceTest {
    @Test fun singleListOrdersNormalThenShellThenRootAndPlacesIncompatibleAtEndOfLevel() {
        val all = BoostActionCatalog.allActions { it.name }
        val ordered = BoostActionCatalog.filterActions(ActionLevelFilter.ALL, "", all)
        val levels = ordered.map { it.level }
        val firstShell = levels.indexOfFirst { it == ActionLevelFilter.SHELL }
        val firstRoot = levels.indexOfFirst { it == ActionLevelFilter.ROOT }
        assertTrue(levels.subList(0, firstShell).all { it == ActionLevelFilter.NORMAL })
        assertTrue(levels.subList(firstShell, firstRoot).all { it == ActionLevelFilter.SHELL })
        assertTrue(levels.subList(firstRoot, levels.size).all { it == ActionLevelFilter.ROOT })

        for (level in listOf(ActionLevelFilter.NORMAL, ActionLevelFilter.SHELL, ActionLevelFilter.ROOT)) {
            val section = ordered.filter { it.level == level }
            val firstIncompatible = section.indexOfFirst { !it.isSupportedOnDevice }
            if (firstIncompatible >= 0) {
                assertTrue(section.drop(firstIncompatible).all { !it.isSupportedOnDevice })
            }
        }
    }

    @Test fun activatedFilterShowsOnlyVerifiedSwitchesAndDeniedPermissionStaysOff() {
        val all = BoostActionCatalog.allActions { it.name }
        val deniedReport = OperationReport.notExecuted(
            action = "No molestar",
            method = "NotificationManager",
            reason = "Requiere permiso No molestar",
            verificationStatus = VerificationStatus.AUTHORIZATION_DENIED,
        )
        val verifiedReport = OperationReport(
            action = "Recordatorio",
            method = "BreakReminderEngine",
            authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
            compatibility = OperationReport.CompatibilityAssessment.SUPPORTED,
            execution = OperationReport.ExecutionOutcome.APPLIED,
            verification = VerificationStatus.APPLIED_VERIFIED,
            previousState = "0",
            newState = "45",
            reversible = true,
            restoration = null,
            error = null,
        )
        assertFalse(deniedReport.wasVerified)
        assertTrue(verifiedReport.wasVerified)

        val reports = mapOf(1 to deniedReport, 26 to verifiedReport)
        val activeNumbers = reports.filterValues { it.wasVerified }.keys
        val filtered = BoostActionCatalog.filterActions(ActionLevelFilter.ACTIVATED, "", all, activeNumbers)
        assertEquals(listOf(26), filtered.map { it.number })
    }

    @Test fun n3PresetsMatchSpecificationTable() {
        val base = ProfileDefaults.create("com.example.game", "Game")
        val comp = CatalogPresets.configure(base, "competitivo", 120, 0) { "error" }
        assertEquals(120, comp.targetFps)
        assertEquals("100%", comp.preferredResolution)

        val bal = CatalogPresets.configure(base, "equilibrado", 120, 0) { "error" }
        assertEquals(60, bal.targetFps)
        assertEquals("85%", bal.preferredResolution)

        val save = CatalogPresets.configure(base, "ahorro", 120, 0) { "error" }
        assertTrue(save.targetFps in setOf(30, 45))
        assertEquals("75%", save.preferredResolution)
    }
}
