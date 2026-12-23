package app.pdfsigner.platform

import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.IOException
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.UIManager
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * The system's own open and save dialogs. Java has no native dialog on Linux, so there we ask
 * zenity (GNOME and most others) or kdialog (KDE), and fall back to Java's.
 * Call from a background thread.
 */
object FileDialogs {

    fun open(parent: Frame?, title: String, extensions: List<String>): File? = when (Os.current) {
        Os.LINUX -> linux(parent, title, extensions, suggested = null)
        else -> native(parent, title, extensions, suggested = null)
    }

    /** Asks where to save; the dialog itself confirms replacing an existing file. */
    fun save(parent: Frame?, title: String, suggested: File): File? {
        val extension = suggested.extension
        val chosen = when (Os.current) {
            Os.LINUX -> linux(parent, title, listOf(extension), suggested)
            else -> native(parent, title, listOf(extension), suggested)
        } ?: return null
        if (chosen.extension.equals(extension, ignoreCase = true)) return chosen
        // The dialog confirmed the name as typed, not the one with the extension added.
        val named = File(chosen.path + ".$extension")
        return if (!named.exists() || confirmReplace(parent, named)) named else null
    }

    private fun native(parent: Frame?, title: String, extensions: List<String>, suggested: File?): File? = onEventThread {
        val dialog = FileDialog(parent, title, if (suggested == null) FileDialog.LOAD else FileDialog.SAVE)
        if (suggested != null) {
            dialog.directory = suggested.parent
            dialog.file = suggested.name
        } else {
            dialog.setFilenameFilter { _, name -> extensions.any { name.endsWith(".$it", ignoreCase = true) } }
            // Windows ignores the filter above but understands wildcards here.
            if (Os.current == Os.WINDOWS) dialog.file = extensions.joinToString(";") { "*.$it" }
        }
        dialog.isVisible = true
        dialog.files.firstOrNull()
    }

    private fun linux(parent: Frame?, title: String, extensions: List<String>, suggested: File?): File? {
        val patterns = extensions.flatMap { listOf("*.$it", "*.${it.uppercase()}") }.joinToString(" ")
        val zenity = buildList {
            add("zenity"); add("--file-selection"); add("--title=$title"); add("--file-filter=$patterns")
            if (suggested != null) { add("--save"); add("--confirm-overwrite"); add("--filename=${suggested.path}") }
        }
        val start = suggested?.path ?: System.getProperty("user.home")
        val kdialog = listOf("kdialog", "--title", title, if (suggested != null) "--getsavefilename" else "--getopenfilename", start, patterns)
        val kde = System.getenv("XDG_CURRENT_DESKTOP").orEmpty().contains("KDE")
        for (command in if (kde) listOf(kdialog, zenity) else listOf(zenity, kdialog)) {
            val process = try { Shell.process(*command.toTypedArray()).start() } catch (_: IOException) { continue }
            val path = process.inputStream.bufferedReader().readText().trimEnd('\n')
            when (process.waitFor()) {
                0 -> return path.takeIf { it.isNotEmpty() }?.let(::File)
                1 -> return null // cancelled
                // Anything else: the program could not show its window. Try the next one.
            }
        }
        return onEventThread { swing(parent, title, extensions, suggested) }
    }

    private fun swing(parent: Frame?, title: String, extensions: List<String>, suggested: File?): File? {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileFilter = FileNameExtensionFilter(extensions.joinToString(", ") { ".$it" }, *extensions.toTypedArray())
            suggested?.let { selectedFile = it }
        }
        val answer = if (suggested == null) chooser.showOpenDialog(parent) else chooser.showSaveDialog(parent)
        val file = chooser.selectedFile.takeIf { answer == JFileChooser.APPROVE_OPTION } ?: return null
        return if (suggested == null || !file.exists() || confirmReplace(parent, file)) file else null
    }

    private fun confirmReplace(parent: Frame?, file: File): Boolean = onEventThread {
        JOptionPane.showConfirmDialog(
            parent, Strings.get("replace_file_fmt", file.name), "Sinatura", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE,
        ) == JOptionPane.OK_OPTION
    }

    private fun <T> onEventThread(block: () -> T): T {
        if (EventQueue.isDispatchThread()) return block()
        var result: Result<T>? = null
        EventQueue.invokeAndWait { result = runCatching(block) }
        return result!!.getOrThrow()
    }
}
