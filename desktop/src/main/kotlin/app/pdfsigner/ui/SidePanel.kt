package app.pdfsigner.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pdfsigner.AccentColors
import app.pdfsigner.R
import app.pdfsigner.core.verify.SignatureKind
import app.pdfsigner.core.verify.VerificationStatus
import app.pdfsigner.desktop.AppController
import app.pdfsigner.desktop.DocumentView
import app.pdfsigner.platform.stringResource

/** Right-hand panel: the signature being added, and the ones already in the document. */
@Composable
internal fun SidePanel(state: SignerUiState, view: DocumentView, app: AppController) {
    Column(Modifier.width(292.dp).fillMaxHeight().padding(start = 12.dp, end = 4.dp)) {
        PanelSwitch(state, app)
        AnimatedContent(
            state.showVerification to state.signed, Modifier.weight(1f),
            transitionSpec = { fadeIn(tween(180, 40)) togetherWith fadeOut(tween(90)) },
        ) { (signatures, signed) ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.notice?.let { DesktopNotice(it) }
                when {
                    signatures -> SignatureList(state.verification, view, app)
                    signed -> SignedContent(state, app)
                    else -> SignContent(state, app)
                }
            }
        }
    }
}

/** Two-way switch at the top of the panel, with a thumb that slides. */
@Composable
private fun PanelSwitch(state: SignerUiState, app: AppController) {
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().height(32.dp).background(c.surfaceVariant, RoundedCornerShape(9.dp)).padding(2.dp)) {
        val half = maxWidth / 2
        val x by animateDpAsState(if (state.showVerification) half else 0.dp, spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.85f))
        Box(Modifier.offset(x).width(half).fillMaxHeight().shadow(1.dp, RoundedCornerShape(7.dp)).background(if (c.background.luminance() < 0.5f) c.outline else c.surface, RoundedCornerShape(7.dp)))
        Row(Modifier.fillMaxSize()) {
            Tab(stringResource(R.string.sign), !state.showVerification, app::hideSignatures)
            Tab(stringResource(R.string.verify_title), state.showVerification, app::showSignatures) {
                val overall = state.verification.overall
                if (state.verification.checking) CircularProgressIndicator(Modifier.size(10.dp), strokeWidth = 1.5.dp)
                else if (overall != null) Box(Modifier.size(6.dp).background(quietTone(overall), CircleShape))
            }
        }
    }
}

@Composable
private fun RowScope.Tab(text: String, selected: Boolean, onClick: () -> Unit, badge: @Composable () -> Unit = {}) {
    val c = MaterialTheme.colorScheme
    val color by animateColorAsState(if (selected) c.onSurface else c.onSurfaceVariant)
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.weight(1f).fillMaxHeight().focusRing(source, RoundedCornerShape(7.dp)).selectable(selected, source, null, role = Role.Tab, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) { Text(text, style = MaterialTheme.typography.bodyMedium, color = color); badge() }
}

/** Status colours in keeping with the rest of the window. */
@Composable
internal fun quietTone(s: VerificationStatus): Color = when (s) {
    VerificationStatus.VALID -> MaterialTheme.colorScheme.tertiary
    VerificationStatus.UNKNOWN -> if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFFD0B27C) else Color(0xFF9A7434)
    VerificationStatus.INVALID -> MaterialTheme.colorScheme.error
}

@Composable
internal fun DesktopNotice(notice: Notice) {
    val c = MaterialTheme.colorScheme
    val (bg, fg) = when (notice.kind) {
        NoticeKind.Error -> c.errorContainer to c.onErrorContainer
        NoticeKind.Success -> c.tertiaryContainer to c.onTertiaryContainer
        NoticeKind.Info -> c.primaryContainer to c.onPrimaryContainer
    }
    Row(Modifier.fillMaxWidth().background(bg, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Icon(if (notice.kind == NoticeKind.Success) Icons.Rounded.Check else Icons.Rounded.Info, null, Modifier.size(16.dp), tint = fg)
        Spacer(Modifier.width(8.dp))
        Text(notice.text, style = MaterialTheme.typography.bodyMedium, color = fg)
    }
}

// ---------------------------------------------------------------- Signing

@Composable
private fun SignContent(state: SignerUiState, app: AppController) {
    val c = MaterialTheme.colorScheme
    Card {
        val cert = state.cert
        Row(
            Modifier.fillMaxWidth().quietClickable(RoundedCornerShape(0.dp), !state.busy, press = false, onClick = app::chooseCertificate).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(34.dp).background(c.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                if (cert == null) Icon(Icons.Rounded.Person, null, Modifier.size(18.dp), tint = c.onPrimaryContainer)
                else Text(initials(cert.name), style = MaterialTheme.typography.titleSmall, color = c.onPrimaryContainer)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(cert?.name ?: stringResource(R.string.choose_certificate), style = MaterialTheme.typography.titleSmall, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                OneLine(cert?.issuer ?: stringResource(R.string.cert_hint), small = true)
                if (cert != null) OneLine(stringResource(R.string.valid_until_fmt, cert.validUntil), small = true)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp), tint = c.onSurfaceVariant)
        }
    }
    Card {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(stringResource(R.string.accent_color), style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
            ColorRow(state.accent, app::setAccent)
        }
        CardLine()
        SwitchRow(stringResource(R.string.stamp_tick), null, app.stampTick, !state.busy, app::showTick)
        CardLine()
        SwitchRow(stringResource(R.string.stamp_outline), null, app.stampOutline, !state.busy, app::showOutline)
        if (state.pageCount > 1) {
            CardLine()
            Row(Modifier.fillMaxWidth().height(40.dp).padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.page), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
                AnimatedVisibility(app.stampPage != state.pageIndex, enter = fadeIn(), exit = fadeOut()) {
                    LinkText(stringResource(R.string.move_here), enabled = !state.busy) { app.placeStamp(state.pageIndex) }
                }
                Text(stringResource(R.string.of_pages_fmt, app.stampPage + 1, state.pageCount), Modifier.padding(start = 4.dp, end = 6.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            }
        }
    }
    Card {
        SwitchRow(stringResource(R.string.timestamp_title), stringResource(R.string.timestamp_body), state.useTimestamp, !state.busy, app::setTimestamp)
        CardLine()
        // Long-term validation needs a timestamp.
        SwitchRow(stringResource(R.string.ltv_title), stringResource(R.string.ltv_body), state.useLtv && state.useTimestamp, state.useTimestamp && !state.busy, app::setLtv)
    }
}

/** "María de los Ángeles" is MÁ: small words don't count. */
internal fun initials(name: String): String =
    name.split(' ', '-').filter { it.firstOrNull()?.isUpperCase() == true }.let { listOfNotNull(it.firstOrNull(), it.getOrNull(1)) }.joinToString("") { it.take(1).uppercase() }

@Composable
private fun ColorRow(selected: Int, onSelect: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    var custom by remember { mutableStateOf(selected !in AccentColors.presets) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (rgb in AccentColors.presets) Swatch(SolidColor(AccentColors.toColor(rgb)), c.onSurfaceVariant, rgb == selected && !custom) { custom = false; onSelect(rgb) }
        Swatch(Brush.sweepGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.45f, 0.88f) }), c.onSurfaceVariant, custom) { custom = true }
    }
    AnimatedVisibility(custom) {
        HueBar(selected, onSelect)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HueBar(selected: Int, onSelect: (Int) -> Unit) = Box(Modifier.fillMaxWidth().height(20.dp)) {
    Box(Modifier.fillMaxWidth().height(6.dp).align(Alignment.Center).background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.6f, 0.82f) }), CircleShape))
    Slider(
        AccentColors.hueOf(selected), { onSelect(AccentColors.fromHue(it)) }, valueRange = 0f..360f,
        thumb = { Box(Modifier.size(16.dp).shadow(1.dp, CircleShape).background(Color.White, CircleShape).padding(3.dp).background(AccentColors.toColor(selected), CircleShape)) },
        colors = SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
    )
}

/** A dot with a ring around it when it is the chosen one. */
@Composable
private fun Swatch(fill: Brush, ring: Color, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val dot by animateDpAsState(if (selected) 12.dp else if (hovered) 19.dp else 17.dp, spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.6f))
    val alpha by animateFloatAsState(if (selected) 1f else 0f)
    Box(
        Modifier.size(22.dp).border(1.5.dp, ring.copy(alpha = alpha), CircleShape).focusRing(source, CircleShape).selectable(selected, source, null, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.size(dot).background(fill, CircleShape)) }
}

// ---------------------------------------------------------------- Signed

@Composable
private fun SignedContent(state: SignerUiState, app: AppController) {
    val c = MaterialTheme.colorScheme
    val pop = remember { Animatable(0.4f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow)) }
    Card {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }.size(44.dp).background(c.tertiaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, null, Modifier.size(24.dp), tint = c.tertiary)
            }
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.signed_title), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
            Text(stringResource(R.string.signed_by_fmt, state.cert?.name.orEmpty()), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
            if (app.savedTo == null && state.canOverwrite) {
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.not_saved_yet), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
    }
    Card {
        Column(Modifier.padding(6.dp)) {
            ActionRow(AppIcons.OpenExternal, stringResource(R.string.open_signed), true, app::openSigned)
            if (app.savedTo != null) ActionRow(AppIcons.Download, stringResource(R.string.save_as), !state.busy, app::saveAs)
            ActionRow(Icons.Rounded.Add, stringResource(R.string.sign_again), !state.busy, app::signAgain)
        }
    }
}

@Composable
private fun ActionRow(icon: ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().quietClickable(RoundedCornerShape(8.dp), enabled, press = false, onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.width(10.dp))
    OneLine(text)
}

// ---------------------------------------------------------------- Signatures in the document

@Composable
private fun SignatureList(state: VerificationUiState, view: DocumentView, app: AppController) {
    val c = MaterialTheme.colorScheme
    val overall = state.overall
    Column(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            stringResource(
                when {
                    state.checking -> R.string.verify_checking
                    state.unreadable -> R.string.verify_summary_unreadable
                    overall == null -> R.string.verify_summary_none
                    overall == VerificationStatus.VALID -> R.string.verify_summary_valid
                    overall == VerificationStatus.UNKNOWN -> R.string.verify_summary_unknown
                    else -> R.string.verify_summary_invalid
                },
            ),
            style = MaterialTheme.typography.titleSmall, color = if (overall != null) quietTone(overall) else c.onSurface,
        )
        if (overall == VerificationStatus.UNKNOWN) Text(stringResource(R.string.verify_unknown_hint), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
    }
    state.items.forEachIndexed { i, item -> SignatureEntry(item, i, startOpen = state.items.size == 1 || item.status == VerificationStatus.INVALID, view, app) }
    if (!state.checking && state.items.isNotEmpty()) {
        Text(stringResource(R.string.verify_footer), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
    }
}

/** A signature in two lines; click it for the checks behind its status, and to see it on the page. */
@Composable
private fun SignatureEntry(item: SignatureItem, index: Int, startOpen: Boolean, view: DocumentView, app: AppController) {
    val c = MaterialTheme.colorScheme
    val timestampOnly = item.kind == SignatureKind.DOCUMENT_TIMESTAMP
    val box = app.signatureBoxes.getOrNull(index)
    var open by remember(item) { mutableStateOf(startOpen) }
    val turn by animateFloatAsState(if (open) 180f else 0f)
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered) app.pointedSignature = index else if (app.pointedSignature == index) app.pointedSignature = null }
    val shape = RoundedCornerShape(12.dp)
    val edge by animateColorAsState(if (app.pointedSignature == index && box != null) c.primary.copy(alpha = 0.6f) else c.outlineVariant)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.dp, edge, shape).hoverable(source)) {
        Row(
            Modifier.fillMaxWidth().quietClickable(RoundedCornerShape(0.dp), press = false) { open = !open; if (box != null) view.smoothly(260) { view.reveal(box.page, box.area) } }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tone = quietTone(item.status)
            Box(Modifier.size(28.dp).background(tone.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (timestampOnly) AppIcons.Clock else item.status.tone().icon(), null, Modifier.size(15.dp), tint = tone)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (timestampOnly) stringResource(R.string.kind_doc_timestamp) else item.name, style = MaterialTheme.typography.titleSmall, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statusLabel(item.status), style = MaterialTheme.typography.bodySmall, color = tone)
                (if (timestampOnly) item.timestamp?.time else item.signedAt)?.let { OneLine(it, small = true) }
            }
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp).rotate(turn), tint = c.onSurfaceVariant)
        }
        AnimatedVisibility(open) {
            Column {
                CardLine()
                // The shared rows are laid out for a phone: smaller text here.
                MaterialTheme(typography = MaterialTheme.typography.run { copy(bodyMedium = bodyMedium.copy(fontSize = 12.sp, lineHeight = 17.sp), labelLarge = labelLarge.copy(fontSize = 12.sp)) }) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        IntegrityRow(item)
                        CertificateRows(item)
                        if (!timestampOnly) { TimestampRow(item.timestamp); RevocationRows(item.revocation) }
                        val more = listOfNotNull(
                            if (item.certification) stringResource(R.string.certified_badge) else null,
                            item.reason?.let { stringResource(R.string.reason_fmt, it) }, item.location?.let { stringResource(R.string.location_fmt, it) },
                            if (timestampOnly) null else item.page?.takeIf { box != null }?.let { stringResource(R.string.on_page_fmt, it + 1) } ?: stringResource(R.string.invisible_signature),
                        )
                        if (more.isNotEmpty()) Text(more.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                        if (item.chain.isNotEmpty()) ChainDetails(item.chain)
                    }
                }
            }
        }
    }
}
