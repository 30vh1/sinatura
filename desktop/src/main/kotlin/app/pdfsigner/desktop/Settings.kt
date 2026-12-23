package app.pdfsigner.desktop

import java.awt.Rectangle
import java.io.File
import java.util.prefs.Preferences

/** What the app remembers between runs. Passwords are never stored. */
object Settings {
    private val prefs: Preferences by lazy { Preferences.userRoot().node(System.getProperty("sinatura.settings") ?: "dev/aiazo/sinatura") }

    var accent: Int?
        get() = prefs.getInt("accent", -1).takeIf { it >= 0 }
        set(value) { prefs.putInt("accent", value ?: -1) }

    /** Certificate files (.p12/.pfx) the user has opened, newest first. Only their location is kept. */
    var certificateFiles: List<File>
        get() = files("certificateFiles")
        set(value) = putFiles("certificateFiles", value)

    /** PDFs opened or saved, newest first. Only their location is kept. */
    var recentDocuments: List<File>
        get() = files("recentDocuments")
        set(value) = putFiles("recentDocuments", value.distinct().take(8))

    var showThumbnails: Boolean
        get() = prefs.getBoolean("showThumbnails", true)
        set(value) = prefs.putBoolean("showThumbnails", value)

    var stampTick: Boolean
        get() = prefs.getBoolean("stampTick", true)
        set(value) = prefs.putBoolean("stampTick", value)

    var stampOutline: Boolean
        get() = prefs.getBoolean("stampOutline", true)
        set(value) = prefs.putBoolean("stampOutline", value)

    /** Position and size of the window when it was last closed. */
    var windowBounds: Rectangle?
        get() = prefs.get("window", "").split(',').mapNotNull(String::toIntOrNull).takeIf { it.size == 4 }?.let { (x, y, w, h) -> Rectangle(x, y, w, h) }
        set(value) = prefs.put("window", value?.run { "$x,$y,$width,$height" }.orEmpty())

    private fun files(key: String) = prefs.get(key, "").lines().filter { it.isNotBlank() }.map(::File).filter { it.isFile }

    private fun putFiles(key: String, files: List<File>) {
        var text = ""
        for (f in files.distinct()) {
            val next = if (text.isEmpty()) f.path else "$text\n${f.path}"
            if (next.length > Preferences.MAX_VALUE_LENGTH) break
            text = next
        }
        prefs.put(key, text)
    }
}
