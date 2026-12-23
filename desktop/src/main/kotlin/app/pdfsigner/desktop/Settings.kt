package app.pdfsigner.desktop

import java.io.File
import java.util.prefs.Preferences

/** What the app remembers between runs. Passwords are never stored. */
object Settings {
    private val prefs: Preferences by lazy { Preferences.userRoot().node("dev/aiazo/sinatura") }

    var accent: Int?
        get() = prefs.getInt("accent", -1).takeIf { it >= 0 }
        set(value) { prefs.putInt("accent", value ?: -1) }

    /** Certificate files (.p12/.pfx) the user has opened, newest first. Only their location is kept. */
    var certificateFiles: List<File>
        get() = prefs.get("certificateFiles", "").lines().filter { it.isNotBlank() }.map(::File).filter { it.isFile }
        set(value) {
            var text = ""
            for (f in value.distinct()) {
                val next = if (text.isEmpty()) f.path else "$text\n${f.path}"
                if (next.length > Preferences.MAX_VALUE_LENGTH) break
                text = next
            }
            prefs.put("certificateFiles", text)
        }
}
