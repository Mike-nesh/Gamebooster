package com.thapp.gamebooster.infrastructure.adb_wireless

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class DaemonEndpointContractTest {
    @Test
    fun identifiesOnlyAuthenticatedNativeRootStatus() {
        assertEquals(DaemonOwner.ROOT,
            DaemonEndpointContract.owner("ready uid=0 pid=18852 uptime=42"))
    }

    @Test
    fun identifiesOnlyAuthenticatedNativeShellStatus() {
        assertEquals(DaemonOwner.SHELL,
            DaemonEndpointContract.owner("ready uid=2000 pid=9932 uptime=0"))
    }

    @Test
    fun rejectsAmbiguousOrForgedStatusStrings() {
        listOf(
            "ready uid=10000 pid=12 uptime=1",
            "ready uid=0 pid=0 uptime=1",
            "prefix ready uid=0 pid=123 uptime=1",
            "ready uid=0 pid=123 uptime=1 uid=2000",
            "ready uid=2000",
            "Daemon no disponible: uid=0",
            "ready uid=2000 pid=-1 uptime=1",
            "",
        ).forEach {
            assertEquals(it, DaemonOwner.UNKNOWN, DaemonEndpointContract.owner(it))
        }
    }

    @Test
    fun identifiesSelinuxPermissionDenialWithoutCallingDaemonAbsent() {
        assertEquals(DaemonSocketFailure.ACCESS_DENIED,
            DaemonEndpointContract.socketFailure(IOException("Permission denied")))
        assertEquals(DaemonSocketFailure.ACCESS_DENIED,
            DaemonEndpointContract.socketFailure(IOException("connect failed: EACCES")))
    }

    @Test
    fun distinguishesAbsentSocketFromUnverifiedFailure() {
        assertEquals(DaemonSocketFailure.NOT_RUNNING,
            DaemonEndpointContract.socketFailure(IOException("Connection refused")))
        assertEquals(DaemonSocketFailure.NOT_RUNNING,
            DaemonEndpointContract.socketFailure(IOException("ENOENT")))
        assertEquals(DaemonSocketFailure.UNVERIFIED,
            DaemonEndpointContract.socketFailure(IOException("Connection reset")))
        assertEquals(DaemonSocketFailure.UNVERIFIED,
            DaemonEndpointContract.socketFailure(SecurityException("Denied")))
    }
}
