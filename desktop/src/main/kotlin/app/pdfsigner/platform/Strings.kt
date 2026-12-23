package app.pdfsigner.platform

import org.w3c.dom.Element
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The Android app's translations (strings/app), with desktop wording on top (strings/desktop).
 * English fills in anything a translation lacks.
 */
object Strings {
    private val languages = setOf("en", "es", "gl")

    var locale: Locale = Locale.getDefault()
        private set
    private var texts: Map<String, String> = emptyMap()

    init { use(Locale.getDefault()) }

    fun use(wanted: Locale) {
        val language = wanted.language.takeIf { it in languages } ?: "en"
        // Keep the user's region for dates, but never mix a third language into the UI.
        locale = if (wanted.language == language) wanted else Locale.ENGLISH
        val folders = listOf("values") + if (language == "en") emptyList() else listOf("values-$language")
        texts = listOf("app", "desktop").let { sets ->
            folders.flatMap { folder -> sets.map { "/strings/$it/$folder/strings.xml" } }
        }.fold(emptyMap()) { all, path -> all + read(path) }
    }

    fun get(id: String, vararg args: Any): String = format(texts[id] ?: error("Missing string: $id"), args)

    /** English, Spanish and Galician all use "one" for exactly 1 and "other" for the rest here. */
    fun plural(id: String, count: Int, vararg args: Any): String =
        format(texts["$id#${if (count == 1) "one" else "other"}"] ?: error("Missing plural: $id"), args)

    private fun format(text: String, args: Array<out Any>) = if (args.isEmpty()) text else String.format(locale, text, *args)

    private fun read(path: String): Map<String, String> {
        val root = Strings::class.java.getResourceAsStream(path)!!.use {
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it).documentElement
        }
        val out = HashMap<String, String>()
        for (e in root.elements()) when (e.tagName) {
            "string" -> out[e.getAttribute("name")] = unescape(e.textContent)
            "plurals" -> e.elements().forEach { out["${e.getAttribute("name")}#${it.getAttribute("quantity")}"] = unescape(it.textContent) }
        }
        return out
    }

    private fun Element.elements(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    /** Android resource escapes: \' \" \n \\ and so on. */
    private fun unescape(s: String): String =
        Regex("\\\\(.)").replace(s.trim()) { m -> if (m.groupValues[1] == "n") "\n" else m.groupValues[1] }
}
