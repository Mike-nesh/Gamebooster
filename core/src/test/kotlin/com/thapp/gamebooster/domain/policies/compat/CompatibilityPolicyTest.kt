package com.thapp.gamebooster.domain.policies.compat

import com.thapp.gamebooster.core.operation.OperationMode
import com.thapp.gamebooster.domain.models.compat.AuthorizationMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibilityPolicyTest {
    @Test
    fun refusesSpoofedRootAndAdbIdentity() {
        assertFalse(CompatibilityPolicy.channelReady(AuthorizationMode.ROOT_DIRECT, 2000, true, true))
        assertFalse(CompatibilityPolicy.channelReady(AuthorizationMode.SHELL_TLS, 0, true, true))
        assertTrue(CompatibilityPolicy.channelReady(AuthorizationMode.SHELL_LEGACY, 2000, true, true))
        assertFalse(CompatibilityPolicy.channelReady(AuthorizationMode.SHELL_LEGACY, 2000, true, false))
    }

    @Test
    fun rootOnlyOperationsRequireRootDirectInLegacyMode() {
        assertFalse(CompatibilityPolicy.accepts(OperationMode.ROOT, AuthorizationMode.SHELL_TLS))
        assertTrue(CompatibilityPolicy.accepts(OperationMode.ROOT, AuthorizationMode.ROOT_DIRECT))
        assertTrue(CompatibilityPolicy.accepts(OperationMode.NORMAL, AuthorizationMode.NORMAL))
        assertTrue(CompatibilityPolicy.accepts(OperationMode.SHELL, AuthorizationMode.SHELL_LEGACY))
        assertTrue(CompatibilityPolicy.accepts(OperationMode.SHELL, AuthorizationMode.SHELL_TLS))
        assertTrue(CompatibilityPolicy.accepts(OperationMode.SHELL, AuthorizationMode.ROOT_DIRECT))
    }
}
