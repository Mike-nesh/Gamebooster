package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.R
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Resolve the actual Spanish decision messages in local JVM tests. */
internal object TestAppStrings : com.thapp.gamebooster.presentation.AppStrings {
    private val strings by lazy {
        listOf("remaining_messages.xml", "policy_messages.xml", "lowlevel_messages.xml", "metric_formats.xml",
            "gamebooster_phase2.xml").flatMap { file ->
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(File("src/main/res/values-es", file)).getElementsByTagName("string")
            (0 until nodes.length).map { index ->
                val node = nodes.item(index)
                val name = node.attributes.getNamedItem("name").nodeValue
                val id = R.string::class.java.getField(name).getInt(null)
                id to node.textContent.replace("\\'", "'")
            }
        }.toMap()
    }

    override fun get(id: Int, vararg arguments: Any?): String =
        if (arguments.isEmpty()) strings.getValue(id)
        else String.format(Locale.forLanguageTag("es"), strings.getValue(id), *arguments)
}
