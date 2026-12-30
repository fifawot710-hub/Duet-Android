package app.duet.mobile

import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Host JVM tests have R IDs but no Android Resources. Use the same XML as the app. */
abstract class LocalizedTest {
    init { AppStrings.catalog = HostCatalog.ru }
}

internal class HostCatalog(private val english: Boolean) : MessageCatalog {
    companion object { val ru by lazy { HostCatalog(false) } }
    override val locale: Locale = if (english) Locale.ENGLISH else Locale.forLanguageTag("ru")
    private val texts: Map<Int, String>
    private val counts: Map<Int, Map<String, String>>
    init {
        val dir = if (english) "values-en" else "values"
        val file = File("src/main/res/$dir/messages.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        fun elements(parent: Element, tag: String): List<Element> {
            val nodes = parent.getElementsByTagName(tag)
            return List(nodes.length) { nodes.item(it) as Element }
        }
        texts = elements(doc.documentElement, "string").associate {
            R.string::class.java.getField(it.getAttribute("name")).getInt(null) to
                it.textContent.trim('"').replace("\\'", "'")
        }
        counts = elements(doc.documentElement, "plurals").associate { group ->
            R.plurals::class.java.getField(group.getAttribute("name")).getInt(null) to
                elements(group, "item").associate { it.getAttribute("quantity") to it.textContent }
        }
    }

    override fun text(id: Int, args: Array<out Any?>): String =
        texts.getValue(id).let { if (args.isEmpty()) it else it.format(locale, *args) }

    override fun count(id: Int, value: Int): String {
        val group = when {
            english -> if (value == 1) "one" else "other"
            value % 100 in 11..14 -> "many"
            value % 10 == 1 -> "one"
            value % 10 in 2..4 -> "few"
            else -> "many"
        }
        return counts.getValue(id).getValue(group).format(locale, value)
    }
}
