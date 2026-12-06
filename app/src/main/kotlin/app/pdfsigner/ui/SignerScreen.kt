package app.pdfsigner.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pdfsigner.AccentColors
import app.pdfsigner.BoxPlacement
import app.pdfsigner.PageZoom
import app.pdfsigner.PlacementView
import app.pdfsigner.R
import app.pdfsigner.StampPreview

data class CertInfo(val name: String, val issuer: String, val validUntil: String)

enum class NoticeKind { Info, Success, Error }

data class Notice(val text: String, val kind: NoticeKind)

/** Everything the screen shows. Built by MainActivity; screenshot tests build it by hand. */
data class SignerUiState(
    val docName: String? = null,
    val pageIndex: Int = 0,
    val pageCount: Int = 0,
    val pageAspect: Float = 0.707f,
    val page: Bitmap? = null,
    val placement: BoxPlacement? = null,
    val cert: CertInfo? = null,
    val accent: Int = AccentColors.presets.first(),
    val useTimestamp: Boolean = true,
    val useLtv: Boolean = true,
    val signed: Boolean = false,
    /** False for read-only PDFs from other apps: the Overwrite action is hidden. */
    val canOverwrite: Boolean = true,
    val busy: Boolean = false,
    val notice: Notice? = null,
    val stampLabel: String = "",
    val stampDate: String = "",
    val appVersion: String = "",
    /** Result of checking the signatures already in the document on screen. */
    val verification: VerificationUiState = VerificationUiState(),
    /** The signature details screen is open. */
    val showVerification: Boolean = false,
    /** The PDF was opened from "Check a PDF's signatures": leaving the results goes back to the start screen. */
    val verifyOnly: Boolean = false,
)

interface SignerActions {
    fun openPdf() {}
    fun closeDocument() {}
    fun chooseCertificate() {}
    fun importCertificate() {}
    fun setAccent(rgb: Int) {}
    fun setTimestamp(enabled: Boolean) {}
    fun setLtv(enabled: Boolean) {}
    fun previousPage() {}
    fun nextPage() {}
    fun sign() {}
    fun saveAs() {}
    fun overwrite() {}
    fun share() {}
    /** Opens the signed PDF in the device's PDF viewer. */
    fun openSigned() {}
    /** The page view's zoom settled at [scale]; lets the page be re-rendered sharper. */
    fun pageZoomChanged(scale: Float) {}
    fun signAgain() {}
    fun pageWidthChanged(px: Int) {}
    fun showSignatures() {}
    fun hideSignatures() {}
    /** Welcome screen: pick a PDF and go straight to its signature check. */
    fun checkPdfSignatures() {}
    /** From check-only results: keep the PDF open and go to signature placement. */
    fun signCheckedDocument() {}
}

@Composable
fun SignerScreen(state: SignerUiState, actions: SignerActions) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            state.docName == null -> WelcomeScreen(state, actions)
            state.showVerification -> VerificationScreen(
                state.docName, state.verification,
                onBack = actions::hideSignatures,
                onCheckAnother = actions::checkPdfSignatures,
                onSign = if (state.verifyOnly) actions::signCheckedDocument else null,
            )
            else -> Workspace(state, actions)
        }
    }
}

// ---------------------------------------------------------------- Welcome

@Composable
private fun WelcomeScreen(state: SignerUiState, actions: SignerActions) {
    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f), MaterialTheme.colorScheme.background), endY = 900f))
            .statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Spacer(Modifier.height(40.dp))
        AppMark(84.dp)
        Spacer(Modifier.height(28.dp))
        Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.welcome_subtitle), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(32.dp))
        Feature(Icons.Rounded.Lock, stringResource(R.string.feature_keys_title), stringResource(R.string.feature_keys_body))
        Feature(AppIcons.Shield, stringResource(R.string.feature_valid_title), stringResource(R.string.feature_valid_body))
        Feature(Icons.Rounded.Share, stringResource(R.string.feature_share_title), stringResource(R.string.feature_share_body))
        Spacer(Modifier.height(32.dp))
        state.notice?.let { NoticeCard(it); Spacer(Modifier.height(16.dp)) }
        PrimaryButton(stringResource(R.string.open_pdf), AppIcons.Document, enabled = !state.busy, onClick = actions::openPdf)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = actions::importCertificate, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Lock, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.import_certificate))
        }
        TextButton(onClick = actions::checkPdfSignatures, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Icon(AppIcons.Shield, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.check_signatures))
        }
        var showAbout by remember { mutableStateOf(false) }
        TextButton(onClick = { showAbout = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.about), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (showAbout) AboutDialog(state.appVersion) { showAbout = false }
    }
}

@Composable
private fun AboutDialog(version: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { AppMark(56.dp) },
        title = { Text("Sinatura $version") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.about_body), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.about_privacy), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.about_licenses), style = MaterialTheme.typography.titleSmall)
                Text(
                    "PdfBox-Android · Apache License 2.0\n" +
                        "Apache PDFBox · Apache License 2.0\n" +
                        "Bouncy Castle · MIT License\n" +
                        "Inter typeface · SIL Open Font License 1.1\n" +
                        "AndroidX, Jetpack Compose · Apache License 2.0\n" +
                        "Kotlin, kotlinx.coroutines · Apache License 2.0",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
fun AppMark(size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.28f))
            .background(Brush.linearGradient(listOf(Color(0xFF3B6BFF), Brand.Indigo))),
        contentAlignment = Alignment.Center,
    ) {
        // The adaptive-icon foreground is 108 units with the visible art in the middle 72.
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(size * 1.5f))
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- Workspace

@Composable
private fun Workspace(state: SignerUiState, actions: SignerActions) {
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Column {
        // Top bar
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = actions::closeDocument, enabled = !state.busy) { Icon(Icons.Rounded.Close, stringResource(R.string.close_document)) }
            Column(Modifier.weight(1f)) {
                Text(state.docName.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.page_fmt, state.pageIndex + 1, state.pageCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!state.signed) SignatureStatusChip(state.verification, actions::showSignatures)
            if (state.signed) StatusChip(stringResource(R.string.chip_signed), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        }

        // Page
        val zoom = remember(state.docName, state.pageIndex) { PageZoom() }
        LaunchedEffect(zoom) {
            snapshotFlow { zoom.scale }.collectLatest { delay(250); actions.pageZoomChanged(it) }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
            state.placement?.let { p ->
                PlacementView(
                    page = state.page,
                    pageAspect = state.pageAspect,
                    placement = p,
                    showBox = !state.signed,
                    accent = AccentColors.toColor(state.accent),
                    modifier = Modifier.onSizeChanged { actions.pageWidthChanged(it.width) },
                    zoom = zoom,
                    resetZoomLabel = stringResource(R.string.reset_zoom),
                ) { m ->
                    StampPreview(state.stampLabel, state.cert?.name ?: stringResource(R.string.your_name), state.stampDate,
                        AccentColors.toColor(state.accent), MaterialTheme.typography.bodyMedium.fontFamily ?: FontFamily.Default, m)
                }
            }
        }
        if (state.pageCount > 1) PagePill(state, actions)
        if (!state.signed) {
            Text(stringResource(R.string.place_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp))
        }
        Spacer(Modifier.height(12.dp))
      }

        // Panel
        Surface(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 12.dp,
        ) {
            Column(Modifier.navigationBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                state.notice?.let { NoticeCard(it) }
                if (state.signed) SignedPanel(state, actions) else SignPanel(state, actions)
            }
        }
    }
    }
}

@Composable
private fun PagePill(state: SignerUiState, actions: SignerActions) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.background(MaterialTheme.colorScheme.surface, CircleShape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions::previousPage, enabled = state.pageIndex > 0 && !state.signed) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.previous_page))
            }
            Text("${state.pageIndex + 1} / ${state.pageCount}", style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = actions::nextPage, enabled = state.pageIndex < state.pageCount - 1 && !state.signed) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.next_page))
            }
        }
    }
}

@Composable
private fun SignPanel(state: SignerUiState, actions: SignerActions) {
    SignaturesRow(state.verification, actions::showSignatures)
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    // Certificate
    SectionRow(
        icon = Icons.Rounded.Lock,
        title = state.cert?.name ?: stringResource(R.string.choose_certificate),
        subtitle = state.cert?.let { stringResource(R.string.cert_details_fmt, it.issuer, it.validUntil) } ?: stringResource(R.string.cert_hint),
        highlight = state.cert == null,
        onClick = actions::chooseCertificate,
    ) {
        Text(stringResource(if (state.cert == null) R.string.select else R.string.change), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    Text(
        stringResource(R.string.import_certificate),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 56.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = actions::importCertificate).padding(vertical = 2.dp),
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    // Colour
    ColorSection(state.accent, actions::setAccent)
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    // Timestamp
    SectionRow(AppIcons.Clock, stringResource(R.string.timestamp_title), stringResource(R.string.timestamp_body), onClick = { actions.setTimestamp(!state.useTimestamp) }) {
        Switch(checked = state.useTimestamp, onCheckedChange = actions::setTimestamp)
    }
    AnimatedVisibility(state.useTimestamp) {
        SectionRow(AppIcons.Shield, stringResource(R.string.ltv_title), stringResource(R.string.ltv_body), onClick = { actions.setLtv(!state.useLtv) }) {
            Switch(checked = state.useLtv, onCheckedChange = actions::setLtv)
        }
    }

    PrimaryButton(
        stringResource(R.string.sign_document), Icons.Rounded.Create,
        enabled = !state.busy && state.cert != null, busy = state.busy, onClick = actions::sign,
    )
}

@Composable
private fun SignedPanel(state: SignerUiState, actions: SignerActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onTertiary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(stringResource(R.string.signed_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.signed_by_fmt, state.cert?.name.orEmpty()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Button(
        onClick = actions::openSigned, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
    ) {
        Icon(AppIcons.OpenExternal, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.open_signed), style = MaterialTheme.typography.titleSmall)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionTile(AppIcons.Download, stringResource(R.string.save_as), actions::saveAs)
        if (state.canOverwrite) ActionTile(Icons.Rounded.Refresh, stringResource(R.string.overwrite), actions::overwrite)
        ActionTile(Icons.Rounded.Share, stringResource(R.string.share), actions::share)
    }
    SignaturesRow(state.verification, actions::showSignatures)
    TextButton(onClick = actions::signAgain, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.sign_again))
    }
}

@Composable
private fun RowScope.ActionTile(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f))
            .clickable(onClick = onClick).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1)
    }
}

@Composable
private fun SectionRow(
    icon: ImageVector, title: String, subtitle: String, highlight: Boolean = false,
    onClick: () -> Unit, trailing: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(42.dp).background(if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(22.dp), tint = if (highlight) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
private fun ColorSection(selected: Int, onSelect: (Int) -> Unit) {
    var custom by remember { mutableStateOf(selected !in AccentColors.presets) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Palette, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(14.dp))
            Text(stringResource(R.string.accent_color), style = MaterialTheme.typography.titleSmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AccentColors.presets.take(7).forEach { rgb ->
                Swatch(AccentColors.toColor(rgb), rgb == selected && !custom) { custom = false; onSelect(rgb) }
            }
            // Custom colour: rainbow ring
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(Brush.sweepGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.78f, 0.85f) }))
                    .clickable { custom = !custom },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(24.dp).background(if (custom) AccentColors.toColor(selected) else MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(if (custom) Icons.Rounded.Check else Icons.Rounded.Add, null, Modifier.size(16.dp),
                        tint = if (custom) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        AnimatedVisibility(custom) {
            Box(Modifier.fillMaxWidth().height(32.dp)) {
                Box(Modifier.fillMaxWidth().height(10.dp).align(Alignment.Center)
                    .background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.78f, 0.78f) }), CircleShape))
                Slider(
                    value = AccentColors.hueOf(selected), onValueChange = { onSelect(AccentColors.fromHue(it)) }, valueRange = 0f..360f,
                    colors = SliderDefaults.colors(thumbColor = AccentColors.toColor(selected), activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
                )
            }
        }
    }
}

@Composable
private fun Swatch(color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(color).clickable(onClick = onClick)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.surface, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = Color.White)
    }
}

@Composable
private fun StatusChip(text: String, bg: Color, fg: Color) {
    Row(Modifier.background(bg, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = fg)
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg)
    }
}

@Composable
private fun NoticeCard(notice: Notice) {
    val c = MaterialTheme.colorScheme
    val (bg, fg) = when (notice.kind) {
        NoticeKind.Error -> c.errorContainer to c.onErrorContainer
        NoticeKind.Success -> c.tertiaryContainer to c.onTertiaryContainer
        NoticeKind.Info -> c.primaryContainer to c.onPrimaryContainer
    }
    Row(Modifier.fillMaxWidth().background(bg, RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment = Alignment.Top) {
        Icon(if (notice.kind == NoticeKind.Success) Icons.Rounded.Check else Icons.Rounded.Info, null, Modifier.size(20.dp), tint = fg)
        Spacer(Modifier.width(10.dp))
        Text(notice.text, style = MaterialTheme.typography.bodyMedium, color = fg)
    }
}

@Composable
private fun PrimaryButton(text: String, icon: ImageVector, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(),
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        else Icon(icon, null, Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}
