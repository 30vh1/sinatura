package app.pdfsigner.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.pdfsigner.platform.BackDispatcher
import app.pdfsigner.platform.Os
import app.pdfsigner.platform.Strings
import app.pdfsigner.ui.DesktopScreen
import app.pdfsigner.ui.PdfSignerTheme
import kotlinx.coroutines.channels.Channel
import java.awt.Desktop
import java.awt.Dimension
import java.awt.datatransfer.DataFlavor
import java.io.File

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
        fun quit() = app.keepingSignature(::exitApplication)
        Window(
            onCloseRequest = ::quit,
            state = rememberWindowState(size = DpSize(1180.dp, 820.dp), position = WindowPosition(Alignment.Center)),
            title = app.state.docName?.let { "$it - Sinatura" } ?: "Sinatura",
            icon = remember { BitmapPainter(Strings::class.java.getResourceAsStream("/icon.png")!!.use(::loadImageBitmap)) },
            onPreviewKeyEvent = { shortcut(it, app) },
        ) {
            DisposableEffect(Unit) {
                window.minimumSize = Dimension(900, 620)
                app.window = window
                if (Os.current == Os.MAC) with(Desktop.getDesktop()) {
                    setAboutHandler { app.showAbout() }
                    setQuitHandler { _, response -> response.cancelQuit(); quit() }
                }
                onDispose { app.window = null }
            }
            LaunchedEffect(Unit) { for (file in filesToOpen) app.open(file) }
            if (Os.current == Os.MAC) MacMenu(app)
            PdfSignerTheme { Box(Modifier.fillMaxSize().acceptPdfDrops(app)) { DesktopScreen(app) } }
        }
    }
}

@Composable
private fun FrameWindowScope.MacMenu(app: AppController) = MenuBar {
    Menu(Strings.get("menu_file")) {
        Item(Strings.get("open_pdf"), shortcut = KeyShortcut(Key.O, meta = true), onClick = app::openPdf)
        Item(Strings.get("save_as"), enabled = app.state.signed, shortcut = KeyShortcut(Key.S, meta = true), onClick = app::saveAs)
    }
}

/** Keyboard shortcuts. On macOS the menu bar handles Open and Save itself. */
private fun shortcut(e: KeyEvent, app: AppController): Boolean {
    if (e.type != KeyEventType.KeyDown || app.dialog != null) return false
    val command = if (Os.current == Os.MAC) e.isMetaPressed else e.isCtrlPressed
    when {
        command && e.key == Key.O && Os.current != Os.MAC -> app.openPdf()
        command && e.key == Key.S && Os.current != Os.MAC -> app.saveAs()
        e.key == Key.PageDown -> app.nextPage()
        e.key == Key.PageUp -> app.previousPage()
        e.key == Key.Escape -> return BackDispatcher.back()
        else -> return false
    }
    return true
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.acceptPdfDrops(app: AppController): Modifier {
    val target = remember(app) {
        object : DragAndDropTarget {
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
