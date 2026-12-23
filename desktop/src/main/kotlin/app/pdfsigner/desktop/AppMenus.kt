package app.pdfsigner.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import app.pdfsigner.platform.Os
import app.pdfsigner.platform.Strings

/** A Ctrl (⌘ on macOS) shortcut. [others] are further keys that do the same, such as those on the number pad. */
class Shortcut(val key: Key, private val name: String, private val others: List<Key> = emptyList()) {
    val native get() = KeyShortcut(key, ctrl = Os.current != Os.MAC, meta = Os.current == Os.MAC)
    val text get() = if (Os.current == Os.MAC) "⌘$name" else "Ctrl+$name"

    fun matches(e: KeyEvent): Boolean {
        val command = if (Os.current == Os.MAC) e.isMetaPressed else e.isCtrlPressed
        // AltGr counts as Ctrl+Alt on Windows, and types characters. Shift is needed for "+" on many keyboards.
        return command && !e.isAltPressed && (e.key == key && (!e.isShiftPressed || others.isNotEmpty()) || e.key in others)
    }
}

sealed interface MenuEntry {
    data object Separator : MenuEntry
    class Item(val label: String, val shortcut: Shortcut? = null, val enabled: Boolean = true, val checked: Boolean? = null, val action: () -> Unit) : MenuEntry
    class Submenu(val label: String, val items: List<MenuEntry>) : MenuEntry
}

class AppMenu(val label: String, val entries: List<MenuEntry>)

/** The menus, as shown in the macOS menu bar and behind the window's menu button on Windows and Linux. */
fun appMenus(app: AppController, quit: () -> Unit): List<AppMenu> {
    fun text(id: String) = Strings.get(id)
    val state = app.state
    val idle = !state.busy
    val open = state.docName != null
    val view = app.view
    val mac = Os.current == Os.MAC
    val menus = mutableListOf<AppMenu>()

    menus += AppMenu(text("menu_file"), buildList {
        add(MenuEntry.Item(text("menu_open"), Shortcut(Key.O, "O"), idle, action = app::openPdf))
        if (app.recentDocuments.isNotEmpty()) add(MenuEntry.Submenu(text("recent_documents"), buildList {
            app.recentDocuments.forEach { file -> add(MenuEntry.Item(file.name, enabled = idle) { app.open(file) }) }
            add(MenuEntry.Separator)
            add(MenuEntry.Item(text("clear_recent"), action = app::clearRecentDocuments))
        }))
        add(MenuEntry.Item(text("check_signatures"), enabled = idle, action = app::checkPdfSignatures))
        add(MenuEntry.Separator)
        add(MenuEntry.Item(text("save_as"), Shortcut(Key.S, "S"), state.signed && idle, action = app::saveAs))
        add(MenuEntry.Item(text("overwrite"), enabled = state.signed && state.canOverwrite && idle, action = app::overwrite))
        add(MenuEntry.Separator)
        add(MenuEntry.Item(text("close_document"), Shortcut(Key.W, "W"), open && idle, action = app::closeDocument))
        if (!mac) add(MenuEntry.Item(text("quit"), Shortcut(Key.Q, "Q"), action = quit))
    })
    menus += AppMenu(text("menu_view"), listOf(
        MenuEntry.Item(text("zoom_in"), Shortcut(Key.Equals, "+", listOf(Key.Plus, Key.NumPadAdd)), open) { view?.zoomIn() },
        MenuEntry.Item(text("zoom_out"), Shortcut(Key.Minus, "−", listOf(Key.NumPadSubtract)), open) { view?.zoomOut() },
        MenuEntry.Item(text("actual_size"), Shortcut(Key.One, "1", listOf(Key.NumPad1)), open) { view?.run { smoothly { zoomTo(1f) } } },
        MenuEntry.Item(text("fit_page"), Shortcut(Key.Zero, "0", listOf(Key.NumPad0)), open) { view?.run { smoothly { fit(ZoomMode.FIT_PAGE) } } },
        MenuEntry.Item(text("fit_width"), Shortcut(Key.Two, "2", listOf(Key.NumPad2)), open) { view?.run { smoothly { fit(ZoomMode.FIT_WIDTH) } } },
        MenuEntry.Separator,
        MenuEntry.Item(text("page_thumbnails"), enabled = open, checked = app.showThumbnails, action = app::toggleThumbnails),
    ))
    menus += AppMenu(text("menu_signature"), listOf(
        MenuEntry.Item(text("choose_certificate"), enabled = open && !state.signed && idle, action = app::chooseCertificate),
        MenuEntry.Item(text("import_certificate"), enabled = open && !state.signed && idle, action = app::importCertificate),
        MenuEntry.Separator,
        MenuEntry.Item(text("sign_document"), enabled = open && !state.signed && idle, action = app::sign),
        MenuEntry.Item(text("sign_again"), enabled = state.signed && idle, action = app::signAgain),
    ))
    if (!mac) menus += AppMenu(text("menu_help"), listOf(MenuEntry.Item(text("about"), action = app::showAbout)))
    return menus
}
