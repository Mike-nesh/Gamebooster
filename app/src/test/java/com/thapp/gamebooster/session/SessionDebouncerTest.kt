package com.thapp.gamebooster.session

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionDebouncerTest {

    @Test
    fun scheduleSetsPendingAndCancelPreventsExecution() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val debouncer = SessionDebouncer(
                coroutineScope = scope,
                delayMillis = 200L,
            )
            val triggered = AtomicBoolean(false)

            debouncer.schedule {
                triggered.set(true)
            }

            assertTrue(debouncer.isPending())

            debouncer.cancel()
            assertFalse(debouncer.isPending())

            delay(260L)
            assertFalse(triggered.get())
        } finally {
            scope.cancel()
        }
    }
}
