package com.thapp.gamebooster.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlowDscpPolicyTest {
    @Test fun neverMarksUnmeteredOrDeniedTrafficAsBackground() {
        assertNull(FlowDscpPolicy.socketHint(FlowQosClass.Unmetered, true))
        assertNull(FlowDscpPolicy.socketHint(FlowQosClass.Denied, true))
        assertNull(FlowDscpPolicy.socketHint(FlowQosClass.Blocked, true))
    }

    @Test fun optInAffectsVerifiedLimitedUidOnly() {
        val limited = FlowQosClass.Limited(10_123)
        assertNull(FlowDscpPolicy.socketHint(limited, false))
        assertEquals(
            FlowDscpPolicy.BACKGROUND_CS1_TOS,
            FlowDscpPolicy.socketHint(limited, true),
        )
    }

    @Test fun defaultIsNoSocketTrafficClassOverride() {
        assertNull(FlowDscpPolicy.socketHint(FlowQosClass.Unmetered, false))
        assertNull(FlowDscpPolicy.socketHint(FlowQosClass.Denied, false))
    }
}
