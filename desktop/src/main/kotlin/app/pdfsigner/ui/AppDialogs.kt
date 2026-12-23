package app.pdfsigner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.pdfsigner.R
import app.pdfsigner.desktop.AppController
import app.pdfsigner.desktop.AppDialog
import app.pdfsigner.desktop.CertificateEntry
import app.pdfsigner.desktop.CertificateSource
import app.pdfsigner.platform.Strings
import app.pdfsigner.platform.stringResource
import java.text.DateFormat

/** Dims the window just enough for the dialog to stand out. */
@OptIn(ExperimentalComposeUiApi::class)
private val QuietScrim = DialogProperties(scrimColor = Color.Black.copy(alpha = 0.22f))

@Composable
internal fun AppDialogs(app: AppController) {
    when (val d = app.dialog) {
        null -> {}
        AppDialog.About -> AboutDialog(app.state.appVersion, DESKTOP_LICENSES, app::closeDialog)
        is AppDialog.PickCertificate -> CertificateDialog(d, app)
        is AppDialog.Password -> PasswordDialog(d, app)
        is AppDialog.Unsaved -> AlertDialog(
            onDismissRequest = app::closeDialog, properties = QuietScrim,
            title = { Text(stringResource(R.string.unsaved_title)) },
            text = { Text(stringResource(R.string.unsaved_body)) },
            confirmButton = { PushButton(stringResource(R.string.save_as), primary = true) { app.closeDialog(); app.saveAs() } },
            dismissButton = {
                PushButton(stringResource(R.string.discard), onClick = d.proceed)
                PushButton(stringResource(R.string.cancel), onClick = app::closeDialog)
            },
        )
    }
}

@Composable
private fun CertificateDialog(d: AppDialog.PickCertificate, app: AppController) {
    AlertDialog(
        onDismissRequest = app::closeDialog, properties = QuietScrim,
        modifier = Modifier.widthIn(max = 560.dp),
        title = { Text(stringResource(R.string.certificates_title)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val entries = d.entries
                if (entries == null) Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.certificates_loading))
                } else if (entries.isEmpty()) Text(stringResource(R.string.certificates_none), style = MaterialTheme.typography.bodyMedium)
                entries?.forEach { e -> CertificateRow(e) { app.useCertificate(e) } }
                d.recentFiles.forEach { f ->
                    DialogRow(AppIcons.Document, f.name, stringResource(R.string.recent_file)) { app.askPassword(f) }
                }
            }
        },
        confirmButton = { PushButton(stringResource(R.string.import_certificate), DesktopIcons.Folder) { app.closeDialog(); app.importCertificate() } },
        dismissButton = { PushButton(stringResource(R.string.cancel), onClick = app::closeDialog) },
    )
}

@Composable
private fun CertificateRow(e: CertificateEntry, onClick: () -> Unit) {
    val until = DateFormat.getDateInstance(DateFormat.MEDIUM, Strings.locale).format(e.certificate.notAfter)
    val source = when (e.source) {
        CertificateSource.MAC_KEYCHAIN -> stringResource(R.string.source_mac)
        CertificateSource.WINDOWS -> stringResource(R.string.source_windows)
        CertificateSource.BROWSER, CertificateSource.FILE -> e.origin.orEmpty()
    }
    DialogRow(
        Icons.Rounded.Lock, AppController.subjectName(e.certificate),
        stringResource(R.string.cert_details_fmt, AppController.issuerName(e.certificate), until) + " · " + source,
        badge = if (e.expired) stringResource(R.string.expired) else null,
        onClick = onClick,
    )
}

@Composable
private fun DialogRow(icon: ImageVector, title: String, subtitle: String, badge: String? = null, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().quietClickable(RoundedCornerShape(10.dp), press = false, onClick = onClick).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = c.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (badge != null) { Spacer(Modifier.width(8.dp)); Text(badge, style = MaterialTheme.typography.labelMedium, color = c.error) }
    }
}

@Composable
private fun PasswordDialog(d: AppDialog.Password, app: AppController) {
    var password by remember(d.file) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    fun submit() { if (!d.checking) app.unlock(d.file, password) }
    AlertDialog(
        onDismissRequest = app::closeDialog, properties = QuietScrim, modifier = Modifier.width(400.dp),
        title = { Text(stringResource(R.string.password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.password_body, d.file.name), style = MaterialTheme.typography.bodyMedium)
                PasswordField(
                    password, { password = it }, stringResource(R.string.password_label), enabled = !d.checking, wrong = d.wrong,
                    modifier = Modifier.focusRequester(focus).onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter)) { submit(); true } else false
                    },
                )
                if (d.wrong) Text(stringResource(R.string.password_wrong), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { PushButton(stringResource(R.string.ok), primary = true, busy = d.checking, onClick = ::submit) },
        dismissButton = { PushButton(stringResource(R.string.cancel), onClick = app::closeDialog) },
    )
    LaunchedEffect(d.checking) { if (!d.checking) focus.requestFocus() }
}
