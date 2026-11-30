package com.thapp.gamebooster.engines.session

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thapp.gamebooster.core.operation.CatalogExecutionPolicy
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.core.operation.OperationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device exhaustive, READ-ONLY audit of all 161 catalog identifiers.
 *
 * Tests registry and executable policy, NOT actual hardware-setting mutations.
 * A historical or blocked operation must never be misreported as executed.
 */
@RunWith(AndroidJUnit4::class)
class CatalogDeviceCoverageTest {
    @Test
    fun all161IdentifiersRemainUniquelyClassifiedOnThisAndroidVersion() {
        val ids = OperationId.entries
        val descriptors = OperationRegistry.descriptors
        assertEquals("Catalog must enumerate every historical identity", 161, ids.size)
        assertEquals("No duplicate numeric IDs", ids.size, ids.map { it.legacyNumber }.toSet().size)
        assertEquals("No duplicate operation names", ids.size, ids.map { it.name }.toSet().size)
        assertEquals("Expected registered visible catalog entries", 82, descriptors.size)
        assertEquals("No registered duplicate IDs", descriptors.size, descriptors.map { it.id }.toSet().size)
        val visible = descriptors.map { it.id }.toSet()
        var historical = 0
        var blocked = 0
        var policyEligible = 0
        for (id in ids) {
            assertEquals("Legacy number lookup: ${id.legacyNumber}",
                id, OperationId.fromLegacyNumber(id.legacyNumber))
            val descriptor = OperationRegistry.get(id)
            assertEquals("Descriptor mismatch: ${id.name}", id, descriptor.id)
            assertEquals("Mode mismatch: ${id.name}", id.requiredMode, descriptor.requiredMode)
            if (id !in visible) {
                historical++
                assertNotNull("Inactive historical operation must remain blocked: ${id.name}",
                    CatalogExecutionPolicy.blockReason(descriptor))
            } else if (CatalogExecutionPolicy.blockReason(descriptor) != null) {
                blocked++
            } else {
                policyEligible++
            }
        }
        assertEquals(79, historical)
        assertEquals(30, blocked)
        assertEquals(52, policyEligible)
        assertEquals(descriptors.size, blocked + policyEligible)
        Log.i("GbCatalogDeviceQA",
            "api=${Build.VERSION.SDK_INT};ids=${ids.size};visible=${descriptors.size};" +
            "historicalBlocked=$historical;staticBlocked=$blocked;policyEligible=$policyEligible;" +
            "executedMutations=0")
    }
}
