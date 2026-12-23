package app.pdfsigner.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.MenuScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.pdfsigner.platform.Os
import app.pdfsigner.platform.Strings
import app.pdfsigner.ui.DesktopScreen
import app.pdfsigner.ui.DesktopTheme
import java.awt.Desktop
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.datatransfer.DataFlavor
import java.io.File
import kotlinx.coroutines.channels.Channel

/** PDFs macOS asks us to open. They can arrive before the window exists. */
private val filesToOpen = Channel<File>(Channel.UNLIMITED)

fun main(args: Array<String>) {
    // Timestamps and certificate status go through the system's proxy, if there is one.
    System.setProperty("java.net.useSystemProxies", "true")
    if (Os.current == Os.MAC) {
        System.setProperty("apple.laf.useScreenMenuBar", "true")
        Desktop.getDesktop().setOpenFileHandler { e -> e.files.firstOrNull()?.let { filesToOpen.trySend(it) } }
    }
    args.map(::File).firstOrNull { it.isFile }?.let { filesToOpen.trySend(it) }
    application {
        val scope = rememberCoroutineScope()
        val app = remember { AppController(scope) }
        val windowState = rememberWindow()
        fun quit() = app.keepingSignature {
            if (windowState.placement == WindowPlacement.Floating && !windowState.isMinimized) app.window?.let { Settings.windowBounds = it.bounds }
            exitApplication()
        }
        Window(
            onCloseRequest = ::quit,
            state = windowState,
            title = app.state.docName?.let { "$it - Sinatura" } ?: "Sinatura",
            icon = remember { BitmapPainter(Strings::class.java.getResourceAsStream("/icon.png")!!.use(::loadImageBitmap)) },
            onPreviewKeyEvent = { shortcut(it, app, ::quit) },
            onKeyEvent = { navigate(it, app) },
        ) {
            DisposableEffect(Unit) {
                window.minimumSize = Dimension(900, 620)
                app.window = window
                // On macOS the toolbar takes the place of the title bar.
                if (Os.current == Os.MAC) with(window.rootPane) {
                    putClientProperty("apple.awt.fullWindowContent", true)
                    putClientProperty("apple.awt.transparentTitleBar", true)
                    putClientProperty("apple.awt.windowTitleVisible", false)
                    PinchZoom.listen(this) { if (app.dialog == null) app.view?.pinch(it) }
                }
                if (Os.current == Os.MAC) with(Desktop.getDesktop()) {
                    setAboutHandler { app.showAbout() }
                    setQuitHandler { _, response -> response.cancelQuit(); quit() }
                }
                onDispose { app.window = null }
            }
            LaunchedEffect(Unit) { for (file in filesToOpen) app.open(file) }
            val menus = appMenus(app, ::quit)
            if (Os.current == Os.MAC) MenuBar { menus.forEach { Menu(it.label) { NativeEntries(it.entries) } } }
            DesktopTheme { Box(Modifier.fillMaxSize().acceptPdfDrops(app)) {
                if (Os.current == Os.MAC) DesktopScreen(app, titleBar = { content -> WindowDraggableArea(content = content) })
                else DesktopScreen(app, menus)
            } }
        }
    }
}

@Composable
private fun MenuScope.NativeEntries(entries: List<MenuEntry>) {
    for (entry in entries) when (entry) {
        MenuEntry.Separator -> Separator()
        is MenuEntry.Submenu -> Menu(entry.label) { NativeEntries(entry.items) }
        is MenuEntry.Item -> {
            val checked = entry.checked
            if (checked == null) Item(entry.label, enabled = entry.enabled, shortcut = entry.shortcut?.native, onClick = entry.action)
            else CheckboxItem(entry.label, checked, enabled = entry.enabled, shortcut = entry.shortcut?.native, onCheckedChange = { entry.action() })
        }
    }
}

/** Menu shortcuts. On macOS the menu bar handles them itself. */
private fun shortcut(e: KeyEvent, app: AppController, quit: () -> Unit): Boolean {
    if (Os.current == Os.MAC || e.type != KeyEventType.KeyDown || app.dialog != null) return false
    val item = appMenus(app, quit).flatMap { it.entries }.filterIsInstance<MenuEntry.Item>().firstOrNull { it.shortcut?.matches(e) == true } ?: return false
    if (item.enabled) item.action()
    return true
}

/** Keys that move through the document, unless a text field uses them. */
/** The window where it was last time, if that is still on a screen. */
@Composable
private fun rememberWindow(): WindowState {
    val last = remember { Settings.windowBounds?.takeIf(::isOnScreen) }
    return if (last == null) rememberWindowState(size = DpSize(1180.dp, 820.dp), position = WindowPosition(Alignment.Center))
    else rememberWindowState(size = DpSize(last.width.dp, last.height.dp), position = WindowPosition(last.x.dp, last.y.dp))
}

/** Most of the window, title bar included, is inside one of the screens: monitors get unplugged. */
private fun isOnScreen(r: Rectangle) = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any {
    val screen = it.defaultConfiguration.bounds
    val seen = screen.intersection(r)
    r.y >= screen.y && !seen.isEmpty && seen.width * seen.height > r.width * r.height * 0.6
}

private fun navigate(e: KeyEvent, app: AppController): Boolean {
    val view = app.view ?: return false
    if (e.type != KeyEventType.KeyDown || app.dialog != null) return false
    // One point at a time, or ten with Shift.
    val step = if (e.isShiftPressed) 10f else 1f
    val nudged = when (e.key) {
        Key.DirectionLeft -> app.nudgeStamp(-step, 0f)
        Key.DirectionRight -> app.nudgeStamp(step, 0f)
        Key.DirectionUp -> app.nudgeStamp(0f, -step)
        Key.DirectionDown -> app.nudgeStamp(0f, step)
        Key.Escape -> app.stampSelected.also { app.stampSelected = false }
        else -> false
    }
    if (nudged) return true
    when (e.key) {
        Key.PageDown -> app.nextPage()
        Key.PageUp -> app.previousPage()
        Key.Home -> view.smoothly { view.goTo(0) }
        Key.MoveEnd -> view.smoothly { view.goTo(view.pages.lastIndex) }
        Key.DirectionDown -> view.smoothly(120) { view.scrollBy(0f, view.viewportHeight / 8) }
        Key.DirectionUp -> view.smoothly(120) { view.scrollBy(0f, -view.viewportHeight / 8) }
        else -> return false
    }
    return true
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.acceptPdfDrops(app: AppController): Modifier {
    val target = remember(app) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { app.dropping = true }
            override fun onExited(event: DragAndDropEvent) { app.dropping = false }
            override fun onEnded(event: DragAndDropEvent) { app.dropping = false }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                val files = runCatching { event.awtTransferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*> }.getOrNull()
                val file = files?.firstOrNull() as? File ?: return false
                app.open(file)
                return true
            }
        }
    }
    return dragAndDropTarget(shouldStartDragAndDrop = { it.awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) }, target = target)
}
