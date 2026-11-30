package com.thapp.gamebooster.ui.boost

import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.ui.boost.catalog.ActionLevelFilter
import com.thapp.gamebooster.ui.boost.catalog.BoostActionCatalog
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4AcceptanceTest {
    @Test
    fun shellFunctionsArePresentAndUnlocked() {
        val all = BoostActionCatalog.allActions { it.name }
        val shellItems = all.filter { it.level == ActionLevelFilter.SHELL }
        assertTrue(shellItems.any { it.number == 43 })
        assertTrue(shellItems.any { it.number == 30 })
        assertTrue(shellItems.any { it.number == 27 })
        assertTrue(shellItems.any { it.number == 57 })
        assertTrue(shellItems.any { it.number == 64 })
        val target = shellItems.first { it.number == 43 }
        assertNull(target.blockReason)
    }
}
