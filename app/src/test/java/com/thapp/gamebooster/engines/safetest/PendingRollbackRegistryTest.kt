package com.thapp.gamebooster.engines.safetest

import com.thapp.gamebooster.engines.session.TestAppStrings
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingRollbackRegistryTest {
    @Test fun independentTicketsDoNotReplaceEachOther() {
        val registry = PendingRollbackRegistry<String>(TestAppStrings)
        registry.register("resolution", "old-size")
        registry.register("angle", "old-driver")
        assertEquals("old-size", registry.take("resolution"))
        assertEquals("old-driver", registry.take("angle"))
    }
    @Test fun eachTicketIsClaimedOnlyOnce() {
        val registry = PendingRollbackRegistry<String>(TestAppStrings)
        registry.register("a", "restore")
        assertEquals("restore", registry.take("a"))
        assertNull(registry.take("a"))
    }
    @Test(expected = IllegalStateException::class) fun duplicateTicketIsRejected() {
        val registry = PendingRollbackRegistry<Int>(TestAppStrings)
        registry.register("same", 1)
        registry.register("same", 2)
    }
    @Test fun concurrentClaimsHaveOneWinner() {
        val registry = PendingRollbackRegistry<Int>(TestAppStrings)
        registry.register("ticket", 7)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val futures = (1..20).map { executor.submit<Int?> { registry.take("ticket") } }
            val values = futures.map { it.get(3, TimeUnit.SECONDS) }
            assertEquals(1, values.count { it != null })
        } finally { executor.shutdownNow() }
    }
}
