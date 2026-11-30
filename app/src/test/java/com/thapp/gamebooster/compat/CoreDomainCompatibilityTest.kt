package com.thapp.gamebooster.compat

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.compat.model.CpuPolicy
import com.thapp.gamebooster.compat.model.NodePresence
import com.thapp.gamebooster.domain.models.compat.AuthorizationMode as DomainAuthorizationMode
import com.thapp.gamebooster.domain.models.compat.CpuPolicy as DomainCpuPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class CoreDomainCompatibilityTest {
    @Test
    fun legacyTypesReferenceCoreDomainModels() {
        val mode: AuthorizationMode = DomainAuthorizationMode.ROOT_DIRECT
        val policy: CpuPolicy = DomainCpuPolicy(
            path = "/sys/devices/system/cpu/cpufreq/policy0",
            relatedCpus = listOf(0, 1, 2, 3),
            minimumKhz = 300000,
            maximumKhz = 2000000,
            currentKhz = 1000000,
            availableKhz = null,
            governor = "schedutil",
            availableGovernors = listOf("schedutil"),
        )
        assertEquals(AuthorizationMode.ROOT_DIRECT, mode)
        assertEquals(DomainCpuPolicy::class, policy::class)
        assertEquals(NodePresence.PRESENT, com.thapp.gamebooster.domain.models.compat.NodePresence.PRESENT)
    }
}
