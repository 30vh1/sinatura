package app.pdfsigner.platform

import java.awt.Desktop
import java.io.File

enum class Os {
    MAC, WINDOWS, LINUX;

    companion object {
        val current: Os = System.getProperty("os.name").lowercase().let {
            when {
                it.startsWith("mac") -> MAC
                it.startsWith("windows") -> WINDOWS
                else -> LINUX
            }
        }
    }
}

/** Hands files over to the rest of the desktop. */
object Shell {
    /** Opens a file in the default app for its type. */
    fun open(file: File) = when (Os.current) {
        Os.LINUX -> run("xdg-open", file.path)
        else -> Desktop.getDesktop().open(file)
    }

    /** Shows a file selected in Finder or Explorer; on Linux, opens its folder. */
    fun reveal(file: File) = when (Os.current) {
        Os.MAC -> run("open", "-R", file.path)
        Os.WINDOWS -> run("explorer.exe", "/select,", file.path)
        Os.LINUX -> run("xdg-open", file.parentFile.path)
    }

    private fun run(vararg command: String) { process(*command).start() }

    /** The packaged app's own library path must not leak into other programs. */
    fun process(vararg command: String): ProcessBuilder =
        ProcessBuilder(*command).apply { environment().remove("LD_LIBRARY_PATH") }
            .redirectError(ProcessBuilder.Redirect.DISCARD)
}
