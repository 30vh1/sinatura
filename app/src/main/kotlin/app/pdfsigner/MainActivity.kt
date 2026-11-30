package app.pdfsigner

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pdfsigner.core.HttpTimestampSource
import app.pdfsigner.core.PdfRect
import app.pdfsigner.core.PdfSigner
import app.pdfsigner.core.SignatureFonts
import app.pdfsigner.core.SignatureRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Step 1 spike: open a PDF, choose a device certificate, sign page 1 at a fixed spot, then save
 * under a new name or overwrite. Placement/resize UI and sharing come in step 2.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { SignScreen(this, incoming) }
            }
        }
    }
}

/** Free public RFC 3161 service; only the SHA-256 hash of the signature is sent. */
private const val DEFAULT_TSA = "http://timestamp.digicert.com"

@Composable
private fun SignScreen(activity: ComponentActivity, initialPdf: Uri?) {
    val scope = rememberCoroutineScope()
    var pdfUri by remember { mutableStateOf(initialPdf) }
    var alias by remember { mutableStateOf<String?>(null) }
    var useTimestamp by remember { mutableStateOf(true) }
    var signed by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(activity.getString(R.string.status_start)) }

    val resolver = activity.contentResolver
    val signer = remember {
        PdfSigner(SignatureFonts({ activity.assets.open("fonts/Inter-Regular.ttf") }, { activity.assets.open("fonts/Inter-SemiBold.ttf") }))
    }

    fun displayName(uri: Uri): String =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "document.pdf"

    fun write(uri: Uri, bytes: ByteArray, mode: String) = scope.launch {
        status = runCatching {
            withContext(Dispatchers.IO) {
                resolver.openOutputStream(uri, mode)!!.use { it.write(bytes) }
            }
            activity.getString(R.string.status_saved, displayName(uri))
        }.getOrElse { activity.getString(R.string.status_save_failed, it.message) }
    }

    val openPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pdfUri = uri; signed = null
            status = activity.getString(R.string.status_opened, displayName(uri))
        }
    }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val bytes = signed
        if (uri != null && bytes != null) write(uri, bytes, "wt")
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        Text(pdfUri?.let { stringResource(R.string.document_fmt, displayName(it)) } ?: stringResource(R.string.no_document))
        Button(onClick = { openPdf.launch(arrayOf("application/pdf")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.open_pdf))
        }

        Text(alias?.let { stringResource(R.string.certificate_fmt, it) } ?: stringResource(R.string.no_certificate))
        OutlinedButton(
            onClick = { scope.launch { DeviceCertificates.choose(activity, alias)?.let { alias = it } } },
            enabled = !busy, modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.choose_certificate)) }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = useTimestamp, onCheckedChange = { useTimestamp = it })
            Text(stringResource(R.string.add_timestamp))
        }

        Button(
            enabled = !busy && pdfUri != null && alias != null,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val uri = pdfUri ?: return@Button
                val a = alias ?: return@Button
                busy = true; status = activity.getString(R.string.status_signing)
                scope.launch {
                    status = runCatching {
                        val identity = DeviceCertificates.load(activity, a)
                        val bytes = withContext(Dispatchers.Default) {
                            val input = withContext(Dispatchers.IO) { resolver.openInputStream(uri)!!.use { it.readBytes() } }
                            signer.sign(
                                input,
                                // Spike: fixed box near the bottom-right of page 1 (A4 coordinates).
                                SignatureRequest(
                                    pageIndex = 0,
                                    rect = PdfRect(340f, 40f, 220f, 70f),
                                    stampLabel = activity.getString(R.string.stamp_label),
                                    locale = activity.resources.configuration.locales[0],
                                ),
                                identity,
                                if (useTimestamp) HttpTimestampSource(DEFAULT_TSA) else null,
                            )
                        }
                        signed = bytes
                        activity.getString(R.string.status_signed)
                    }.getOrElse { activity.getString(R.string.status_sign_failed, it.message) }
                    busy = false
                }
            },
        ) { Text(stringResource(R.string.sign)) }

        if (signed != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { saveAs.launch(displayName(pdfUri!!).removeSuffix(".pdf") + activity.getString(R.string.signed_file_suffix) + ".pdf") }) {
                    Text(stringResource(R.string.save_as))
                }
                OutlinedButton(onClick = { write(pdfUri!!, signed!!, "wt") }) { Text(stringResource(R.string.overwrite)) }
            }
        }

        if (busy) CircularProgressIndicator()
        Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}
