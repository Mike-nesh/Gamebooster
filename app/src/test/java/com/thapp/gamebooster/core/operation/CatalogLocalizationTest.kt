package com.thapp.gamebooster.core.operation

import com.thapp.gamebooster.presentation.catalog.resourceId
import com.thapp.gamebooster.ui.boost.catalog.ActionLevelFilter
import com.thapp.gamebooster.ui.boost.catalog.BoostActionCatalog
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogLocalizationTest {
    private fun resolver(locale: String): (CatalogTextKey) -> String {
        val values = mutableMapOf<String, String>()
        File("src/main/res/$locale").listFiles()!!.filter { it.name.startsWith("catalog_strings_") }.forEach { file ->
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                .getElementsByTagName("string")
            for (index in 0 until nodes.length) {
                val node = nodes.item(index)
                values[node.attributes.getNamedItem("name").nodeValue] = node.textContent
            }
        }
        return { values.getValue("catalog_${it.name.lowercase(java.util.Locale.ROOT)}") }
    }

    @Test fun everyKeyHasAnAndroidResourceAndBothTranslations() {
        val english = resolver("values")
        val spanish = resolver("values-es")
        CatalogTextKey.entries.forEach {
            assertTrue(it.resourceId() != 0)
            assertTrue(english(it).isNotBlank())
            assertTrue(spanish(it).isNotBlank())
        }
    }

    @Test fun searchUsesCurrentLocaleAndMechanismWithoutChangingCommandValues() {
        val english = resolver("values")
        val spanish = resolver("values-es")
        val first = BoostActionCatalog.allActions(english)
        val second = BoostActionCatalog.allActions(spanish)
        assertTrue(BoostActionCatalog.filterActions(ActionLevelFilter.ALL, "Quad9", first).any { it.number == 34 })
        assertTrue(BoostActionCatalog.filterActions(ActionLevelFilter.ROOT, "", first).all { it
            .level == ActionLevelFilter.ROOT })
        assertTrue(BoostActionCatalog.filterActions(ActionLevelFilter.ALL, "pausas", second).any { it.number == 26 })
        assertTrue(BoostActionCatalog.filterActions(ActionLevelFilter.ALL, "break reminder", first).any { it
            .number == 26 })
        assertEquals(first.map { it.number }, second.map { it.number })
        assertEquals(first.map { it.options.map { option -> option.value } }, second.map { it.options.map {
            option -> option.value } })
        assertEquals(first.map { it.blockReason != null }, second.map { it.blockReason != null })
        assertEquals(first.map { it.manualWarning != null }, second.map { it.manualWarning != null })
    }
}
