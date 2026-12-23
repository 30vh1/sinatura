package app.pdfsigner.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.pdfsigner.R
import app.pdfsigner.desktop.AppController
import app.pdfsigner.desktop.AppMenu
import app.pdfsigner.desktop.DocumentView
import app.pdfsigner.desktop.MenuEntry
import app.pdfsigner.desktop.ZoomMode
import app.pdfsigner.platform.stringResource
import kotlin.math.roundToInt

internal const val DESKTOP_LICENSES =
    "Apache PDFBox, JBIG2 ImageIO · Apache License 2.0\n" +
        "Bouncy Castle · MIT License\n" +
        "JAI Image I/O JPEG 2000 · JJ2000 and BSD licenses\n" +
        "Compose Multiplatform, Skiko · Apache License 2.0\n" +
        "Skia · BSD License\n" +
        "Kotlin, kotlinx.coroutines · Apache License 2.0\n" +
        "Eclipse Temurin (OpenJDK) · GPL 2.0 with Classpath Exception\n" +
        "Inter typeface · SIL Open Font License 1.1"

/**
 * The window's content. [menus] sit behind a button on Windows and Linux; macOS has its own menu bar,
 * and there the toolbar is also the title bar: [titleBar] wraps it so that it can move the window.
 */
@Composable
fun DesktopScreen(app: AppController, menus: List<AppMenu> = emptyList(), titleBar: (@Composable (@Composable () -> Unit) -> Unit)? = null) {
    val state = app.state
    val view = app.view
    val c = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = c.background) {
        Column(Modifier.fillMaxSize()) {
            val bar: @Composable () -> Unit = { Toolbar(state, view, app, menus, inTitleBar = titleBar != null) }
            if (titleBar != null) titleBar(bar) else bar()
            Crossfade(view, Modifier.weight(1f), tween(220)) { shown ->
                if (shown == null) StartScreen(state, app)
                else Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                    AnimatedVisibility(
                        app.showThumbnails && shown.pages.size > 1,
                        enter = expandHorizontally(tween(200)) + fadeIn(tween(200)), exit = shrinkHorizontally(tween(200)) + fadeOut(tween(120)),
                    ) { ThumbnailList(shown, app) }
                    DocumentArea(state, shown, app, Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)))
                    SidePanel(state, shown, app)
                }
            }
        }
        AnimatedVisibility(app.dropping && view != null, enter = fadeIn(tween(120)), exit = fadeOut(tween(120))) {
            Box(Modifier.fillMaxSize().padding(8.dp).background(c.primary.copy(alpha = 0.08f), RoundedCornerShape(12.dp)).border(1.5.dp, c.primary, RoundedCornerShape(12.dp)))
        }
        AppDialogs(app)
    }
}

// ---------------------------------------------------------------- Menus

@Composable
private fun MenuButton(menus: List<AppMenu>) {
    var open by remember { mutableStateOf(false) }
    Box {
        ToolButton(DesktopIcons.Menu, stringResource(R.string.menu), selected = open, tip = !open) { open = true }
        QuietMenu(open, { open = false }) {
            menus.forEachIndexed { i, menu ->
                // The first menu is the one used most: its entries show right away.
                if (i == 0) { MenuEntries(menu.entries) { open = false }; MenuLine() }
                else if (menu.entries.size == 1) MenuEntries(menu.entries) { open = false }
                else MenuEntries(listOf(MenuEntry.Submenu(menu.label, menu.entries))) { open = false }
            }
        }
    }
}

@Composable
private fun QuietMenu(open: Boolean, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) = DropdownMenu(
    open, close, offset = DpOffset(0.dp, 4.dp), shape = RoundedCornerShape(10.dp), containerColor = MaterialTheme.colorScheme.surface,
    shadowElevation = 8.dp, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), content = content,
)

@Composable
private fun MenuLine() = HorizontalDivider(Modifier.padding(vertical = 5.dp, horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun MenuEntries(entries: List<MenuEntry>, close: () -> Unit) {
    for (entry in entries) when (entry) {
        MenuEntry.Separator -> MenuLine()
        is MenuEntry.Submenu -> {
            var expanded by remember { mutableStateOf(false) }
            MenuItem(entry.label, trailingIcon = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown) { expanded = !expanded }
            AnimatedVisibility(expanded) { Column(Modifier.padding(start = 12.dp)) { MenuEntries(entry.items, close) } }
        }
        is MenuEntry.Item -> MenuItem(entry.label, entry.shortcut?.text, entry.enabled, entry.checked == true) { close(); entry.action() }
    }
}

@Composable
private fun MenuItem(
    label: String, shortcut: String? = null, enabled: Boolean = true, checked: Boolean = false, trailingIcon: ImageVector? = null, onClick: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val color = if (enabled) c.onSurface else c.onSurface.copy(alpha = 0.35f)
    Row(
        Modifier.padding(horizontal = 6.dp).widthIn(min = 236.dp, max = 420.dp).fillMaxWidth().quietClickable(RoundedCornerShape(6.dp), enabled, press = false, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OneLineIn(label, color, Modifier.weight(1f))
        if (shortcut != null) Text(shortcut, Modifier.padding(start = 24.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f))
        if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = c.primary)
        if (trailingIcon != null) Icon(trailingIcon, null, Modifier.size(16.dp), tint = c.onSurfaceVariant)
    }
}

@Composable
private fun OneLineIn(text: String, color: Color, modifier: Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)

// ---------------------------------------------------------------- Toolbar

@Composable
private fun Toolbar(state: SignerUiState, view: DocumentView?, app: AppController, menus: List<AppMenu>, inTitleBar: Boolean) {
    val c = MaterialTheme.colorScheme
    // In the title bar the controls sit closer to the top, in line with the window's own buttons.
    val edges = if (inTitleBar) PaddingValues(start = 82.dp, end = 8.dp, top = 3.dp, bottom = 9.dp) else PaddingValues(horizontal = 10.dp)
    ToolbarLayout(Modifier.fillMaxWidth().height(if (inTitleBar) 42.dp else 48.dp).padding(edges)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (menus.isNotEmpty()) MenuButton(menus)
            if (view != null) {
                if (view.pages.size > 1) ToolButton(DesktopIcons.Thumbnails, stringResource(R.string.page_thumbnails), selected = app.showThumbnails, onClick = app::toggleThumbnails)
                ToolButton(DesktopIcons.Folder, stringResource(R.string.open_pdf), enabled = !state.busy, onClick = app::openPdf)
                Text(state.docName.orEmpty(), Modifier.padding(start = 8.dp).widthIn(max = 280.dp), style = MaterialTheme.typography.titleSmall, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (view != null) {
                if (view.pages.size > 1) Group {
                    ToolButton(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.previous_page), enabled = state.pageIndex > 0, onClick = app::previousPage)
                    PageField(state, view)
                    ToolButton(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.next_page), enabled = state.pageIndex < state.pageCount - 1, onClick = app::nextPage)
                }
                Group {
                    ToolButton(DesktopIcons.Minus, stringResource(R.string.zoom_out), enabled = view.zoom > DocumentView.MIN_ZOOM, onClick = view::zoomOut)
                    ZoomMenu(view)
                    ToolButton(Icons.Rounded.Add, stringResource(R.string.zoom_in), enabled = view.zoom < DocumentView.MAX_ZOOM, onClick = view::zoomIn)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (view != null) {
                when {
                    !state.signed -> PushButton(stringResource(R.string.sign_document), Icons.Rounded.Create, primary = true, busy = state.busy, onClick = app::sign)
                    app.savedTo == null -> {
                        if (state.canOverwrite) PushButton(stringResource(R.string.overwrite), onClick = app::overwrite)
                        PushButton(stringResource(R.string.save_as), AppIcons.Download, primary = true, onClick = app::saveAs)
                    }
                    else -> PushButton(stringResource(R.string.show_in_folder), DesktopIcons.Folder, primary = true, onClick = app::showInFolder)
                }
            }
        }
    }
}

/** Left, middle and right groups. The middle one is centred while there is room; the left one gives way first. */
@Composable
private fun ToolbarLayout(modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { parts, constraints ->
    val gap = 14.dp.roundToPx()
    val width = constraints.maxWidth
    val free = constraints.copy(minWidth = 0, minHeight = 0)
    val right = parts[2].measure(free)
    val middle = parts[1].measure(free)
    val left = parts[0].measure(free.copy(maxWidth = (width - right.width - middle.width - gap * 2).coerceAtLeast(0)))
    layout(width, constraints.maxHeight) {
        fun y(part: Placeable) = (constraints.maxHeight - part.height) / 2
        left.place(0, y(left))
        middle.place(((width - middle.width) / 2).coerceAtMost(width - right.width - gap - middle.width).coerceAtLeast(left.width + gap), y(middle))
        right.place(width - right.width, y(right))
    }
}

@Composable
private fun Group(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(9.dp)).padding(1.dp), verticalAlignment = Alignment.CenterVertically, content = content,
)

/** Shows the current page; type a number and press Enter to go there. */
@Composable
private fun PageField(state: SignerUiState, view: DocumentView) {
    val c = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var typed by remember(view) { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    val label = stringResource(R.string.page_fmt, state.pageIndex + 1, state.pageCount)
    val digits = "${state.pageCount}".length.coerceAtLeast(2)
    Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            typed ?: "${state.pageIndex + 1}", { text -> typed = text.filter(Char::isDigit).take(5) }, singleLine = true, cursorBrush = SolidColor(c.primary),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.onSurface, textAlign = TextAlign.Center),
            modifier = Modifier.width((digits * 8 + 12).dp).background(if (focused) c.surface else Color.Transparent, RoundedCornerShape(6.dp)).padding(vertical = 3.dp)
                .onFocusChanged { focused = it.isFocused; if (!it.isFocused) typed = null }
                .semantics { contentDescription = label }
                .onPreviewKeyEvent { e ->
                    when {
                        e.type != KeyEventType.KeyDown -> false
                        e.key == Key.Enter || e.key == Key.NumPadEnter -> {
                            typed?.toIntOrNull()?.let { view.smoothly { view.goTo((it - 1).coerceIn(view.pages.indices)) } }
                            focus.clearFocus(); true
                        }
                        e.key == Key.Escape -> { focus.clearFocus(); true }
                        else -> false
                    }
                },
        )
        Text("/ ${state.pageCount}", Modifier.padding(end = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
    }
}

@Composable
private fun ZoomMenu(view: DocumentView) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(
            "${(view.zoom * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.quietClickable(RoundedCornerShape(7.dp), press = false) { open = true }.width(50.dp).padding(vertical = 5.dp),
        )
        QuietMenu(open, { open = false }) {
            MenuItem(stringResource(R.string.fit_page), checked = view.mode == ZoomMode.FIT_PAGE) { open = false; view.smoothly { view.fit(ZoomMode.FIT_PAGE) } }
            MenuItem(stringResource(R.string.fit_width), checked = view.mode == ZoomMode.FIT_WIDTH) { open = false; view.smoothly { view.fit(ZoomMode.FIT_WIDTH) } }
            MenuLine()
            for (percent in listOf(50, 75, 100, 125, 150, 200, 300, 400)) MenuItem("$percent%") { open = false; view.smoothly { view.zoomTo(percent / 100f) } }
        }
    }
}
