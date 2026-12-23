package app.pdfsigner.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfsigner.AccentColors
import app.pdfsigner.PageZoom
import app.pdfsigner.PlacementView
import app.pdfsigner.R
import app.pdfsigner.StampPreview
import app.pdfsigner.desktop.AppController
import app.pdfsigner.platform.Os
import app.pdfsigner.platform.stringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.pow

internal const val DESKTOP_LICENSES =
    "Apache PDFBox, JBIG2 ImageIO · Apache License 2.0\n" +
        "Bouncy Castle · MIT License\n" +
        "JAI Image I/O JPEG 2000 · JJ2000 and BSD licenses\n" +
        "Compose Multiplatform, Skiko · Apache License 2.0\n" +
        "Skia · BSD License\n" +
        "Kotlin, kotlinx.coroutines · Apache License 2.0\n" +
        "Eclipse Temurin (OpenJDK) · GPL 2.0 with Classpath Exception\n" +
        "Inter typeface · SIL Open Font License 1.1"

/** The window's content: the phone app's screens, laid out for a wide window. */
@Composable
fun DesktopScreen(app: AppController) {
    val state = app.state
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            state.docName == null -> DesktopWelcome(state, app)
            state.showVerification -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 820.dp).fillMaxHeight()) {
                    VerificationScreen(
                        state.docName, state.verification,
                        onBack = app::hideSignatures,
                        onCheckAnother = app::checkPdfSignatures,
                        onSign = if (state.verifyOnly) app::signCheckedDocument else null,
                    )
                }
            }
            else -> DesktopWorkspace(state, app)
        }
        AppDialogs(app)
    }
}

// ---------------------------------------------------------------- Welcome

@Composable
private fun DesktopWelcome(state: SignerUiState, app: AppController) {
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(c.primaryContainer.copy(alpha = 0.55f), c.background)))) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight), contentAlignment = Alignment.Center) {
            Row(
                Modifier.widthIn(max = 1000.dp).padding(40.dp),
                horizontalArrangement = Arrangement.spacedBy(56.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    AppMark(76.dp)
                    Spacer(Modifier.height(24.dp))
                    Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.displaySmall, color = c.onBackground)
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.welcome_subtitle), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                    Spacer(Modifier.height(20.dp))
                    Feature(Icons.Rounded.Lock, stringResource(R.string.feature_keys_title), stringResource(R.string.feature_keys_body))
                    Feature(AppIcons.Shield, stringResource(R.string.feature_valid_title), stringResource(R.string.feature_valid_body))
                    Feature(AppIcons.Download, stringResource(R.string.feature_share_title), stringResource(R.string.feature_share_body))
                }
                Column(
                    Modifier.width(360.dp).background(c.surface, RoundedCornerShape(28.dp)).border(1.dp, c.outlineVariant, RoundedCornerShape(28.dp)).padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(72.dp).background(c.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(AppIcons.Document, null, Modifier.size(34.dp), tint = c.primary)
                    }
                    state.notice?.let { NoticeCard(it) }
                    PrimaryButton(stringResource(R.string.open_pdf), AppIcons.Document, enabled = !state.busy, busy = state.busy, onClick = app::openPdf)
                    Text(stringResource(R.string.drop_hint), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
                    OutlinedButton(onClick = app::checkPdfSignatures, enabled = !state.busy, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(16.dp)) {
                        Icon(AppIcons.Shield, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.check_signatures), style = MaterialTheme.typography.titleSmall)
                    }
                    TextButton(onClick = app::showAbout) { Text(stringResource(R.string.about), color = c.onSurfaceVariant) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Workspace

@Composable
private fun DesktopWorkspace(state: SignerUiState, app: AppController) {
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = app::closeDocument, enabled = !state.busy) { Icon(Icons.Rounded.Close, stringResource(R.string.close_document)) }
                Text(state.docName.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (state.signed) StatusChip(stringResource(R.string.chip_signed), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                else SignatureStatusChip(state.verification, app::showSignatures)
            }
            PageArea(state, app, Modifier.weight(1f).fillMaxWidth())
            if (state.pageCount > 1) PagePill(state, app)
            if (!state.signed) {
                Text(
                    stringResource(R.string.place_hint, if (Os.current == Os.MAC) "⌘" else "Ctrl"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        Surface(Modifier.width(400.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Box {
                val scroll = rememberScrollState()
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    state.notice?.let { NoticeCard(it) }
                    if (state.signed) DesktopSignedPanel(state, app) else SignPanel(state, app)
                }
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp))
            }
        }
    }
}

/** The whole page, as large as fits. Ctrl/⌘ + wheel zooms at the pointer; when zoomed, the wheel scrolls. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun PageArea(state: SignerUiState, app: AppController, modifier: Modifier) {
    val placement = state.placement ?: return
    val zoom = remember(state.docName, state.pageIndex) { PageZoom() }
    LaunchedEffect(zoom) { snapshotFlow { zoom.scale }.collectLatest { delay(250); app.pageZoomChanged(it) } }
    BoxWithConstraints(modifier.padding(horizontal = 28.dp, vertical = 14.dp), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, maxHeight * state.pageAspect)
        val (w, h) = with(LocalDensity.current) { width.toPx() to (width / state.pageAspect).toPx() }
        PlacementView(
            page = state.page,
            pageAspect = state.pageAspect,
            placement = placement,
            showBox = !state.signed,
            accent = AccentColors.toColor(state.accent),
            modifier = Modifier.width(width).onSizeChanged { app.pageWidthChanged(it.width) }
                .onPointerEvent(PointerEventType.Scroll, PointerEventPass.Initial) { event ->
                    val change = event.changes.first()
                    val delta = change.scrollDelta
                    if (event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed) {
                        zoom.transform(change.position.x, change.position.y, 1.12f.pow(-delta.y), 0f, 0f, w, h)
                    } else if (zoom.isZoomed) {
                        zoom.transform(0f, 0f, 1f, -delta.x * 40, -delta.y * 40, w, h)
                    }
                    change.consume()
                },
            zoom = zoom,
            resetZoomLabel = stringResource(R.string.reset_zoom),
        ) { m ->
            StampPreview(
                state.stampLabel, state.cert?.name ?: stringResource(R.string.your_name), state.stampDate,
                AccentColors.toColor(state.accent), MaterialTheme.typography.bodyMedium.fontFamily ?: FontFamily.Default, m,
            )
        }
    }
}

@Composable
private fun DesktopSignedPanel(state: SignerUiState, app: AppController) {
    val c = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(c.tertiary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Check, null, tint = c.onTertiary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(stringResource(R.string.signed_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.signed_by_fmt, state.cert?.name.orEmpty()), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
    }
    val saved = app.savedTo != null
    // Saving comes first; once that's done, opening the result does.
    Button(onClick = if (saved) app::openSigned else app::saveAs, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
        Icon(if (saved) AppIcons.OpenExternal else AppIcons.Download, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
        Text(stringResource(if (saved) R.string.open_signed else R.string.save_as), style = MaterialTheme.typography.titleSmall)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (saved) {
            ActionTile(AppIcons.Document, stringResource(R.string.show_in_folder), app::showInFolder)
            ActionTile(AppIcons.Download, stringResource(R.string.save_as), app::saveAs)
        } else {
            if (state.canOverwrite) ActionTile(Icons.Rounded.Refresh, stringResource(R.string.overwrite), app::overwrite)
            ActionTile(AppIcons.OpenExternal, stringResource(R.string.open_signed), app::openSigned)
        }
    }
    SignaturesRow(state.verification, app::showSignatures)
    TextButton(onClick = app::signAgain, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.sign_again))
    }
}
