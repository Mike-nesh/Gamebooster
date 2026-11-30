package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.R
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Exercise the real transaction wording without requiring an Android Context on the JVM. */
internal object TransactionTestText {
    private val strings by lazy {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/values-es/transaction_messages.xml")).getElementsByTagName("string")
        (0 until nodes.length).associate { index ->
            val node = nodes.item(index)
            val name = node.attributes.getNamedItem("name").nodeValue
            val id = R.string::class.java.getField(name).getInt(null)
            id to node.textContent.replace("\\'", "'")
        }
    }

    fun resolve(id: Int, arguments: Array<out Any?>): String =
        if (arguments.isEmpty()) strings.getValue(id)
        else String.format(Locale.forLanguageTag("es"), strings.getValue(id), *arguments)
}
