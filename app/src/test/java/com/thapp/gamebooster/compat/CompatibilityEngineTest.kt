package com.thapp.gamebooster.compat

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.compat.model.AuthorizationState
import com.thapp.gamebooster.compat.model.DeviceDataSource
import com.thapp.gamebooster.compat.model.DeviceProfile
import com.thapp.gamebooster.compat.model.FeatureId
import com.thapp.gamebooster.compat.model.FeatureSupport
import com.thapp.gamebooster.compat.oem.OemAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibilityEngineTest {

    private val factory = OemAdapterFactory(com.thapp.gamebooster.compat.oem.GenericOemAdapter { id, args ->
        "$id ${args.joinToString()}" })

    private fun sampleProfile(
        manufacturer: String,
        brand: String,
        model: String,
    ): DeviceProfile = DeviceProfile(
        manufacturer = manufacturer,
        brand = brand,
        model = model,
        deviceCodeName = "test_device",
        productName = "test_product",
        androidRelease = "14",
        sdkInt = 34,
        supportedAbis = listOf("arm64-v8a"),
        isLowRamDevice = false,
        totalMemoryBytes = 8L * 1024L * 1024L * 1024L,
        kernelVersion = "6.1.0-android14",
        gpuRenderer = "Adreno (TM) 740",
        socName = "Snapdragon 8 Gen 2",
        romName = "TestROM",
        dataSources = listOf(DeviceDataSource.PUBLIC_BUILD_API),
    )

    @Test
    fun `selects PocoAdapter when brand is POCO`() {
        val profile = sampleProfile(manufacturer = "Xiaomi", brand = "POCO", model = "POCO F5")
        val adapter = factory.create(profile)
        assertEquals("poco", adapter.adapterId)
    }

    @Test
    fun `selects SamsungAdapter when manufacturer is samsung`() {
        val profile = sampleProfile(manufacturer = "samsung", brand = "samsung", model = "SM-S918B")
        val adapter = factory.create(profile)
        assertEquals("samsung", adapter.adapterId)
    }

    @Test
    fun `normal mode requires verified shell for privileged features`() {
        val profile = sampleProfile(manufacturer = "Google", brand = "google", model = "Pixel 8")
        val auth = AuthorizationState(
            mode = AuthorizationMode.NORMAL,
            isRootAvailable = false,
            details = "Normal",
        )
        val adapter = factory.create(profile)
        val compat = adapter.evaluate(profile, auth)

        assertEquals(
            FeatureSupport.REQUIRES_SHELL,
            compat.supportedFeatures[FeatureId.PRIVATE_DNS_CONTROL]?.support,
        )
        assertEquals(
            FeatureSupport.SUPPORTED,
            compat.supportedFeatures[FeatureId.PING_MEASUREMENT]?.support,
        )
    }

    @Test
    fun `root authorization does not prove kernel control compatibility`() {
        val profile = sampleProfile(manufacturer = "Motorola", brand = "motorola", model = "Edge 40")
        val auth = AuthorizationState(
            mode = AuthorizationMode.ROOT_DIRECT,
            isRootAvailable = true,
            details = "Root activo",
        )
        val adapter = factory.create(profile)
        val compat = adapter.evaluate(profile, auth)

        assertTrue(compat.manufacturerMatched)
        assertEquals(
            FeatureSupport.SUPPORTED,
            compat.supportedFeatures[FeatureId.ROOT_AUTHORIZATION]?.support,
        )
        for (feature in listOf(
            FeatureId.CPU_GOVERNOR_CONTROL,
            FeatureId.GPU_PROFILE_CONTROL,
            FeatureId.ZRAM_CONTROL,
            FeatureId.IO_SCHEDULER_CONTROL,
        )) {
            assertEquals(feature.name, FeatureSupport.UNVERIFIED, compat.supportedFeatures[feature]?.support)
            val withoutRoot = adapter.evaluate(profile, auth.copy(
                mode = AuthorizationMode.SHELL_TLS,
                isRootAvailable = false,
                isShellTlsAvailable = true,
            ))
            assertEquals(feature.name, FeatureSupport.REQUIRES_ROOT, withoutRoot.supportedFeatures[feature]?.support)
        }
    }
}
