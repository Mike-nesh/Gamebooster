package com.thapp.gamebooster.core.net

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * No Android runtime, sockets, VPN, root or ADB required.
 * This suite is WRITTEN but not executed under the no-test agreement.
 */
class VpnFlowAdmissionTest {
    private val first = "com.example.cloud"
    private val second = "com.example.sync"
    private val voice = "com.example.voice"

    private fun scope(
        captured: Set<String> = setOf(first),
        policy: Map<String, AppNetPolicy> =
            mapOf(first to AppNetPolicy.ALLOW, second to AppNetPolicy.ALLOW),
        owners: Map<Int, Set<String>> = mapOf(10_301 to setOf(first)),
        excluded: Set<String> = setOf(voice),
    ) = VpnFlowAdmission(
        revision = 42L,
        capturedPackages = captured,
        policies = policy,
        protectedPackages = excluded,
        packagesByUid = owners,
    )

    private fun decide(
        model: VpnFlowAdmission = scope(),
        uid: Int? = 10_301,
        names: Set<String>? = setOf(first),
        generation: Long = 42,
        transport: Boolean = true,
    ) = model.decide(uid, names, generation, transport)

    @Test fun explicitAllowWithVerifiedSinglePackageUidIsAdmitted() {
        assertEquals(VpnAdmissionReason.ACCEPT_ALLOW, decide())
    }

    @Test fun transportOrRevisionChangeFailsClosed() {
        assertEquals(VpnAdmissionReason.TRANSPORT_NOT_READY,
            decide(transport = false))
        assertEquals(VpnAdmissionReason.POLICY_REVISION_CHANGED,
            decide(generation = 43))
    }

    @Test fun missingUidAndSystemUidAreRejected() {
        assertEquals(VpnAdmissionReason.UNRESOLVED_UID, decide(uid = null))
        assertEquals(VpnAdmissionReason.SYSTEM_UID, decide(uid = 1000))
        assertEquals(VpnAdmissionReason.OWNERSHIP_NOT_VERIFIED,
            decide(uid = 10_302))
        assertEquals(VpnAdmissionReason.PACKAGE_SET_CHANGED,
            decide(names = null))
    }

    @Test fun sharedUidCannotBorrowAnAllowFromAnotherApp() {
        val model = scope(
            captured = setOf(first),
            owners = mapOf(10_301 to setOf(first, second)),
        )
        assertEquals(VpnAdmissionReason.PACKAGE_NOT_CAPTURED,
            decide(model, names = setOf(first, second)))
        assertEquals(VpnAdmissionReason.PACKAGE_SET_CHANGED,
            decide(model, names = setOf(first)))
    }

    @Test fun explicitBlockIsRecognizedButNeverGrantedForwarding() {
        val block = scope(policy = mapOf(first to AppNetPolicy.BLOCK))
        assertEquals(VpnAdmissionReason.BLOCK_BY_POLICY, decide(block))
        assertEquals(VpnAdmissionReason.POLICY_REVISION_CHANGED,
            decide(block, generation = 43))
        assertEquals(VpnAdmissionReason.PACKAGE_SET_CHANGED,
            decide(block, names = setOf(second)))
        for (unsupported in listOf(
            AppNetPolicy.THROTTLE, AppNetPolicy.BYPASS,
        )) {
            val model = scope(policy = mapOf(first to unsupported))
            assertEquals(VpnAdmissionReason.POLICY_NOT_ALLOW, decide(model))
        }
    }

    @Test fun throttleWithoutAnInstalledUidBudgetMustFailClosed() {
        val model = scope(policy = mapOf(first to AppNetPolicy.THROTTLE))
        assertEquals(VpnAdmissionReason.POLICY_NOT_ALLOW, decide(model))
    }

    @Test fun verifiedThrottleAccountIsRequiredForExactlyMatchingUid() {
        val model = VpnFlowAdmission(
            revision = 42L,
            capturedPackages = setOf(first),
            policies = mapOf(first to AppNetPolicy.THROTTLE),
            protectedPackages = setOf(voice),
            packagesByUid = mapOf(10_301 to setOf(first)),
            verifiedThrottleUids = setOf(10_301),
        )
        assertEquals(VpnAdmissionReason.ACCEPT_THROTTLE, decide(model))
        assertEquals(VpnAdmissionReason.TRANSPORT_NOT_READY,
            decide(model, transport = false))
        assertEquals(VpnAdmissionReason.POLICY_REVISION_CHANGED,
            decide(model, generation = 43))
        assertEquals(VpnAdmissionReason.PACKAGE_SET_CHANGED,
            decide(model, names = setOf(second)))
        assertEquals(VpnAdmissionReason.OWNERSHIP_NOT_VERIFIED,
            decide(model, uid = 10_305))
    }

    @Test fun throttleBudgetCannotBeBorrowedByAllowOrBlockPackages() {
        val model = VpnFlowAdmission(
            revision = 42L,
            capturedPackages = setOf(first),
            policies = mapOf(first to AppNetPolicy.BLOCK),
            protectedPackages = emptySet(),
            packagesByUid = mapOf(10_301 to setOf(first)),
            verifiedThrottleUids = setOf(10_301),
        )
        assertEquals(VpnAdmissionReason.BLOCK_BY_POLICY, decide(model))
    }

    @Test fun mixedBlockAndAllowKeepExactUidOwnership() {
        val mixed = scope(
            captured = setOf(first, second),
            policy = mapOf(first to AppNetPolicy.BLOCK,
                second to AppNetPolicy.ALLOW),
            owners = mapOf(10_301 to setOf(first), 10_302 to setOf(second)),
        )
        assertEquals(VpnAdmissionReason.BLOCK_BY_POLICY,
            decide(mixed, uid = 10_301, names = setOf(first)))
        assertEquals(VpnAdmissionReason.ACCEPT_ALLOW,
            decide(mixed, uid = 10_302, names = setOf(second)))
        assertEquals(VpnAdmissionReason.PACKAGE_SET_CHANGED,
            decide(mixed, uid = 10_301, names = setOf(second)))
        assertEquals(VpnAdmissionReason.OWNERSHIP_NOT_VERIFIED,
            decide(mixed, uid = 10_309, names = setOf(first)))
    }

    @Test fun missingOrUnverifiedUidCannotReceiveThrottleQuota() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            VpnFlowAdmission(
                revision = 42L,
                capturedPackages = setOf(first),
                policies = mapOf(first to AppNetPolicy.THROTTLE),
                protectedPackages = emptySet(),
                packagesByUid = mapOf(10_301 to setOf(first)),
                verifiedThrottleUids = setOf(10_302),
            )
        }
    }

    @Test fun singletonVpnCaptureCanUseOnlyOneExactPinnedUid() {
        assertEquals(10_301, scope().singletonCapturedUid())
        assertEquals(null, scope(
            captured = setOf(first, second),
            owners = mapOf(10_301 to setOf(first), 10_302 to setOf(second)),
        ).singletonCapturedUid())
        assertEquals(null, scope(
            captured = setOf(first),
            owners = mapOf(10_301 to setOf(first, second)),
        ).singletonCapturedUid())
        assertEquals(null, scope(
            captured = setOf(first),
            owners = mapOf(10_301 to setOf(second)),
        ).singletonCapturedUid())
    }

    @Test fun protectedGameAndVoicePackagesNeverUseTheProxy() {
        val protectedModel = scope(
            captured = setOf(voice),
            policy = mapOf(voice to AppNetPolicy.ALLOW),
            owners = mapOf(10_301 to setOf(voice)),
        )
        assertEquals(VpnAdmissionReason.PROTECTED_PACKAGE,
            decide(protectedModel, names = setOf(voice)))
    }
}
