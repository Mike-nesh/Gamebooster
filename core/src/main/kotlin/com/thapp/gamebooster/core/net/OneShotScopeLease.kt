package com.thapp.gamebooster.core.net

import java.util.concurrent.atomic.AtomicReference

/**
 * A one-shot in-process ticket for a verified, immutable plan.
 *
 * A caller may hold or copy a public plan value, but cannot install a
 * fabricated or stale copy: consume() succeeds only for the SAME object
 * instance last published by the trusted planner.
 *
 * Revoking a ticket does not affect already installed sessions; the owner
 * must revoke its live session separately. It is deliberately not persisted.
 */
class OneShotScopeLease<T : Any> {
    private val prepared = AtomicReference<T?>(null)

    fun publish(scope: T) {
        prepared.set(scope)
    }

    fun consume(scope: T): Boolean = prepared.compareAndSet(scope, null)

    fun revoke() {
        prepared.set(null)
    }
}
