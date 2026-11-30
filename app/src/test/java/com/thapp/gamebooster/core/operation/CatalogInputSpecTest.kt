package com.thapp.gamebooster.core.operation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogInputSpecTest {
    @Test fun acceptsOnlyTypedPackageAndStyleInputs() {
        assertTrue(CatalogInputSpec.accepts("package", "add:com.example.game"))
        assertFalse(CatalogInputSpec.accepts("package", "add:com.example.game;reboot"))
        assertFalse(CatalogInputSpec.accepts("package", "delete:com.example.game"))
        assertTrue(CatalogInputSpec.accepts("overlay", "TOP_END|14|green"))
        assertFalse(CatalogInputSpec.accepts("overlay", "TOP_END|NaN|green"))
        assertFalse(CatalogInputSpec.accepts("overlay", "TOP_END|200|green"))
    }
}
