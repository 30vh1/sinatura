package app.pdfsigner.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfsigner.R
import app.pdfsigner.core.verify.ChainStatus
import app.pdfsigner.core.verify.Finding
import app.pdfsigner.core.verify.Integrity
import app.pdfsigner.core.verify.LaterChanges
import app.pdfsigner.core.verify.RevocationStatus
import app.pdfsigner.core.verify.SignatureKind
import app.pdfsigner.core.verify.SignatureVerification
import app.pdfsigner.core.verify.TrustSource
import app.pdfsigner.core.verify.VerificationReport
import app.pdfsigner.core.verify.VerificationStatus
import java.util.Date

// ---------------------------------------------------------------- UI model

data class ChainItem(val name: String, val issuer: String, val validFrom: String, val validUntil: String, val trust: TrustSource?)

data class TimestampItem(val authority: String, val time: String, val valid: Boolean, val trusted: Boolean)

data class RevocationItem(val status: RevocationStatus, val source: String?, val date: String?, val revokedAfterSigning: Boolean, val ltv: Boolean)

/** One signature as the screen shows it: plain values and already formatted dates. */
data class SignatureItem(
    val name: String,
    val kind: SignatureKind,
    val status: VerificationStatus,
    val certification: Boolean,
    val signedAt: String?,
    val timeProven: Boolean,
    val reason: String?,
    val location: String?,
    val page: Int?,
    val integrity: Integrity,
    val laterChanges: LaterChanges,
    val chainStatus: ChainStatus?,
    val issuer: String?,
    val rootTrust: TrustSource?,
    val expired: Boolean,
    val notYetValid: Boolean,
    val timestamp: TimestampItem?,
    val revocation: RevocationItem,
    val chain: List<ChainItem>,
)

/** Summary for the entry rows in the workspace: null report = still checking. */
data class VerificationUiState(
    val checking: Boolean = false,
    val unreadable: Boolean = false,
    val items: List<SignatureItem> = emptyList(),
) {
    val overall: VerificationStatus? get() = items.map { it.status }.maxByOrNull { it.ordinal }
    val signatureCount: Int get() = items.count { it.kind == SignatureKind.SIGNATURE }
    val timestampCount: Int get() = items.count { it.kind == SignatureKind.DOCUMENT_TIMESTAMP }
}

fun VerificationReport.toUi(formatDate: (Date) -> String): VerificationUiState =
    VerificationUiState(checking = false, unreadable = unreadable, items = signatures.map { it.toUi(formatDate) })

private fun SignatureVerification.toUi(fmt: (Date) -> String): SignatureItem {
    val proven = timestamp?.valid == true
    return SignatureItem(
        name = signerName,
        kind = kind,
        status = status,
        certification = isCertification,
        signedAt = signingTime?.let(fmt),
        timeProven = proven,
        reason = reason?.takeIf { it.isNotBlank() },
        location = location?.takeIf { it.isNotBlank() },
        page = pageIndex,
        integrity = integrity,
        laterChanges = laterChanges,
        chainStatus = chainStatus,
        issuer = signerCertificate?.issuerCommonName,
        rootTrust = chain.lastOrNull()?.trustSource,
        expired = Finding.CERTIFICATE_EXPIRED in findings,
        notYetValid = Finding.CERTIFICATE_NOT_YET_VALID in findings,
        timestamp = timestamp?.let { TimestampItem(it.authority, fmt(it.time), it.valid, it.trusted) },
        revocation = RevocationItem(
            status = revocation.status,
            source = revocation.source?.name,
            date = (if (revocation.status == RevocationStatus.REVOKED) revocation.revokedAt else revocation.checkedAt)?.let(fmt),
            revokedAfterSigning = Finding.CERTIFICATE_REVOKED_AFTER_SIGNING in findings,
            ltv = revocation.isLtv,
        ),
        chain = chain.map { ChainItem(it.commonName, it.issuerCommonName, fmt(it.notBefore), fmt(it.notAfter), it.trustSource) },
    )
}

// ---------------------------------------------------------------- colours

internal enum class Tone { Ok, Warn, Bad, Info }

private val Amber = Color(0xFFD97706)
private val AmberDark = Color(0xFFFBBF24)

/** The desktop theme sets a quieter colour for warnings. */
internal val LocalWarnColor = staticCompositionLocalOf { Color.Unspecified }

@Composable
internal fun toneColor(t: Tone): Color {
    val c = MaterialTheme.colorScheme
    val dark = c.background.luminanceIsDark()
    return when (t) {
        Tone.Ok -> c.tertiary
        Tone.Warn -> LocalWarnColor.current.takeOrElse { if (dark) AmberDark else Amber }
        Tone.Bad -> c.error
        Tone.Info -> c.onSurfaceVariant
    }
}

private fun Color.luminanceIsDark() = (0.299f * red + 0.587f * green + 0.114f * blue) < 0.5f

internal fun VerificationStatus.tone() = when (this) {
    VerificationStatus.VALID -> Tone.Ok
    VerificationStatus.UNKNOWN -> Tone.Warn
    VerificationStatus.INVALID -> Tone.Bad
}

internal fun Tone.icon(): ImageVector = when (this) {
    Tone.Ok -> Icons.Rounded.Check
    Tone.Warn -> Icons.Rounded.Warning
    Tone.Bad -> Icons.Rounded.Close
    Tone.Info -> Icons.Rounded.Info
}

@Composable
fun statusLabel(s: VerificationStatus): String = stringResource(
    when (s) {
        VerificationStatus.VALID -> R.string.status_valid
        VerificationStatus.UNKNOWN -> R.string.status_unknown
        VerificationStatus.INVALID -> R.string.status_invalid
    },
)

// ---------------------------------------------------------------- entry row (workspace panels)

/** "Signatures in this document" row used in the sign and signed panels. */
@Composable
fun SignaturesRow(state: VerificationUiState, onClick: () -> Unit) {
    val tone = state.overall?.tone() ?: Tone.Info
    val subtitle = when {
        state.checking -> stringResource(R.string.verify_checking)
        state.items.isEmpty() -> stringResource(R.string.sig_row_none)
        else -> countText(state) + " · " + statusLabel(state.overall!!)
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Shield, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.sig_row_title), style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.checking) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
                else if (state.items.isNotEmpty()) Box(Modifier.size(8.dp).background(toneColor(tone), CircleShape))
                if (state.checking || state.items.isNotEmpty()) Spacer(Modifier.width(6.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.view), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

/** Small status chip for the workspace top bar. */
@Composable
fun SignatureStatusChip(state: VerificationUiState, onClick: () -> Unit) {
    val overall = state.overall ?: return
    val color = toneColor(overall.tone())
    Row(
        Modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Shield, null, Modifier.size(14.dp), tint = color)
        Spacer(Modifier.width(4.dp))
        Text("${state.items.size} · ${statusLabel(overall)}", style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}

@Composable
internal fun countText(state: VerificationUiState): String {
    val parts = mutableListOf<String>()
    if (state.signatureCount > 0) parts += pluralStringResource(R.plurals.signatures_count, state.signatureCount, state.signatureCount)
    if (state.timestampCount > 0) parts += pluralStringResource(R.plurals.doc_timestamps_count, state.timestampCount, state.timestampCount)
    return parts.joinToString(" · ")
}

// ---------------------------------------------------------------- full screen

@Composable
fun VerificationScreen(
    docName: String,
    state: VerificationUiState,
    onBack: () -> Unit,
    onCheckAnother: () -> Unit = {},
    /** Shown when the PDF was opened only to check it: go on to sign it. */
    onSign: (() -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.verify_title), style = MaterialTheme.typography.titleMedium)
                    Text(docName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SummaryCard(state)
                state.items.forEach { SignatureCard(it) }
                Text(stringResource(R.string.verify_footer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
                if (!state.checking) {
                    onSign?.let { sign ->
                        Button(onClick = sign, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Rounded.Create, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.sign_this_document), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    OutlinedButton(onClick = onCheckAnother, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
                        Icon(AppIcons.Shield, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.check_another_pdf), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(state: VerificationUiState) {
    val overall = state.overall
    val tone = when {
        state.checking -> Tone.Info
        state.unreadable -> Tone.Bad
        overall == null -> Tone.Info
        else -> overall.tone()
    }
    val headline = stringResource(
        when {
            state.checking -> R.string.verify_checking
            state.unreadable -> R.string.verify_summary_unreadable
            overall == null -> R.string.verify_summary_none
            overall == VerificationStatus.VALID -> R.string.verify_summary_valid
            overall == VerificationStatus.UNKNOWN -> R.string.verify_summary_unknown
            else -> R.string.verify_summary_invalid
        },
    )
    val color = toneColor(tone)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(color.copy(alpha = 0.12f)).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
            if (state.checking) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.surface)
            else Icon(if (overall == null && !state.unreadable) AppIcons.Shield else tone.icon(), null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.surface)
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(headline, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            if (state.items.isNotEmpty()) Text(countText(state), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (overall == VerificationStatus.UNKNOWN) Text(stringResource(R.string.verify_unknown_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun SignatureCard(item: SignatureItem) {
    val statusColor = toneColor(item.status.tone())
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(40.dp).background(statusColor.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (item.kind == SignatureKind.DOCUMENT_TIMESTAMP) AppIcons.Clock else item.status.tone().icon(), null, Modifier.size(22.dp), tint = statusColor)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (item.kind == SignatureKind.DOCUMENT_TIMESTAMP) stringResource(R.string.kind_doc_timestamp) else item.name,
                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                val sub = when {
                    item.kind == SignatureKind.DOCUMENT_TIMESTAMP -> item.timestamp?.let { stringResource(R.string.timestamped_at_fmt, it.time) }
                    item.signedAt == null -> null
                    item.timeProven -> stringResource(R.string.signed_at_proven_fmt, item.signedAt)
                    else -> stringResource(R.string.signed_at_claimed_fmt, item.signedAt)
                }
                sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Badge(statusLabel(item.status), statusColor)
                if (item.certification) Badge(stringResource(R.string.certified_badge), MaterialTheme.colorScheme.primary)
            }
        }
        val meta = listOfNotNull(
            item.reason?.let { stringResource(R.string.reason_fmt, it) },
            item.location?.let { stringResource(R.string.location_fmt, it) },
            if (item.kind == SignatureKind.SIGNATURE) item.page?.let { stringResource(R.string.on_page_fmt, it + 1) } ?: stringResource(R.string.invisible_signature) else null,
        )
        if (meta.isNotEmpty()) Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Checks
        IntegrityRow(item)
        CertificateRows(item)
        if (item.kind == SignatureKind.SIGNATURE) {
            TimestampRow(item.timestamp)
            RevocationRows(item.revocation)
        }

        if (item.chain.isNotEmpty()) ChainDetails(item.chain)
    }
}

@Composable
internal fun Badge(text: String, color: Color) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1,
        modifier = Modifier.background(color.copy(alpha = 0.14f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp))
}

@Composable
private fun CheckRow(tone: Tone, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(tone.icon(), null, Modifier.padding(top = 1.dp).size(18.dp), tint = toneColor(tone))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun IntegrityRow(item: SignatureItem) {
    when (item.integrity) {
        Integrity.ALTERED -> CheckRow(Tone.Bad, stringResource(R.string.chk_altered))
        Integrity.BAD_SIGNATURE -> CheckRow(Tone.Bad, stringResource(R.string.chk_bad_signature))
        Integrity.MALFORMED -> CheckRow(Tone.Bad, stringResource(R.string.chk_malformed))
        Integrity.UNSUPPORTED -> CheckRow(Tone.Warn, stringResource(R.string.chk_unsupported))
        Integrity.INTACT -> when (item.laterChanges) {
            LaterChanges.NONE -> CheckRow(Tone.Ok, stringResource(R.string.chk_unchanged))
            LaterChanges.SIGNATURES_ONLY -> CheckRow(Tone.Ok, stringResource(R.string.chk_later_signatures))
            LaterChanges.FORM_FILL_OR_ANNOTATIONS -> CheckRow(Tone.Warn, stringResource(R.string.chk_later_annotations))
            LaterChanges.CONTENT -> CheckRow(Tone.Bad, stringResource(R.string.chk_later_content))
        }
    }
}

@Composable
internal fun CertificateRows(item: SignatureItem) {
    val issuer = item.issuer ?: "?"
    when (item.chainStatus) {
        ChainStatus.TRUSTED -> CheckRow(Tone.Ok, stringResource(
            if (item.rootTrust == TrustSource.USER) R.string.chk_trusted_user_fmt else R.string.chk_trusted_fmt, issuer))
        ChainStatus.UNTRUSTED_ROOT -> CheckRow(Tone.Warn, stringResource(R.string.chk_untrusted_fmt, issuer))
        ChainStatus.INCOMPLETE -> CheckRow(Tone.Warn, stringResource(R.string.chk_incomplete))
        null -> if (item.integrity != Integrity.UNSUPPORTED && item.integrity != Integrity.MALFORMED) CheckRow(Tone.Warn, stringResource(R.string.chk_incomplete))
    }
    if (item.notYetValid) CheckRow(Tone.Bad, stringResource(R.string.chk_not_yet_valid))
    if (item.expired) CheckRow(Tone.Warn, stringResource(if (item.timeProven) R.string.chk_expired_at_signing else R.string.chk_expired_no_timestamp))
}

@Composable
internal fun TimestampRow(ts: TimestampItem?) {
    when {
        ts == null -> CheckRow(Tone.Info, stringResource(R.string.chk_no_timestamp))
        !ts.valid -> CheckRow(Tone.Bad, stringResource(R.string.chk_timestamp_invalid))
        ts.trusted -> CheckRow(Tone.Ok, stringResource(R.string.chk_timestamp_fmt, ts.authority))
        else -> CheckRow(Tone.Warn, stringResource(R.string.chk_timestamp_untrusted_fmt, ts.authority))
    }
}

@Composable
internal fun RevocationRows(r: RevocationItem) {
    when (r.status) {
        RevocationStatus.GOOD -> CheckRow(Tone.Ok, stringResource(R.string.chk_not_revoked_fmt, r.source.orEmpty(), r.date.orEmpty()))
        RevocationStatus.REVOKED ->
            if (r.revokedAfterSigning) CheckRow(Tone.Warn, stringResource(R.string.chk_revoked_after_fmt, r.date.orEmpty()))
            else CheckRow(Tone.Bad, stringResource(R.string.chk_revoked_fmt, r.date.orEmpty()))
        RevocationStatus.NOT_CHECKED -> CheckRow(Tone.Info, stringResource(R.string.chk_revocation_not_checked))
    }
    if (r.ltv) CheckRow(Tone.Ok, stringResource(R.string.chk_ltv))
}

@Composable
internal fun ChainDetails(chain: List<ChainItem>) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { open = !open }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(if (open) R.string.hide_cert_details else R.string.show_cert_details), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null, tint = MaterialTheme.colorScheme.primary)
    }
    AnimatedVisibility(open) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            chain.forEachIndexed { i, c ->
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(12.dp)) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(18.dp))
                    Column {
                        Text(c.name, style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.cert_issued_by_fmt, c.issuer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.cert_validity_fmt, c.validFrom, c.validUntil), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        c.trust?.let {
                            Spacer(Modifier.height(2.dp))
                            Text(stringResource(if (it == TrustSource.USER) R.string.cert_root_user else R.string.cert_root_system),
                                style = MaterialTheme.typography.labelMedium, color = toneColor(Tone.Ok))
                        }
                    }
                }
            }
        }
    }
}
