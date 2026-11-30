package app.pdfsigner

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.pdfsigner.core.HttpTimestampSource
import app.pdfsigner.core.PageGeometry
import app.pdfsigner.core.PdfSigner
import app.pdfsigner.core.SignatureFonts
import app.pdfsigner.core.SignatureRequest
import app.pdfsigner.core.SigningIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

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

/** A PDF loaded in memory plus what the viewer needs. */
private class OpenDoc(val uri: Uri, val name: String, val bytes: ByteArray, val pages: List<PageGeometry>)

@Composable
private fun SignScreen(activity: ComponentActivity, initialPdf: Uri?) {
    val scope = rememberCoroutineScope()
    val resolver = activity.contentResolver
    val locale = activity.resources.configuration.locales[0]

    var doc by remember { mutableStateOf<OpenDoc?>(null) }
    var pageIndex by remember { mutableIntStateOf(0) }
    var placement by remember { mutableStateOf<BoxPlacement?>(null) }
    var alias by remember { mutableStateOf<String?>(null) }
    var identity by remember { mutableStateOf<SigningIdentity?>(null) }
    var accent by remember { mutableIntStateOf(AccentColors.load(activity)) }
    var useTimestamp by remember { mutableStateOf(true) }
    var signed by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(activity.getString(R.string.status_start)) }

    val signer = remember {
        PdfSigner(SignatureFonts({ activity.assets.open("fonts/Inter-Regular.ttf") }, { activity.assets.open("fonts/Inter-SemiBold.ttf") }))
    }
    val inter = remember {
        FontFamily(
            Font("fonts/Inter-Regular.ttf", activity.assets, FontWeight.Normal),
            Font("fonts/Inter-SemiBold.ttf", activity.assets, FontWeight.SemiBold),
        )
    }

    fun displayName(uri: Uri): String =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "document.pdf"

    // What the viewer shows: the signed result once there is one, otherwise the open document.
    val viewBytes = signed ?: doc?.bytes
    var renderer by remember { mutableStateOf<PageRenderer?>(null) }
    DisposableEffect(viewBytes) {
        val r = viewBytes?.let { runCatching { PageRenderer(activity, it) }.getOrNull() }
        renderer = r
        onDispose { r?.close() }
    }
    var viewWidthPx by remember { mutableIntStateOf(0) }
    var pageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(renderer, pageIndex, viewWidthPx) {
        val r = renderer
        pageBitmap = if (r != null && viewWidthPx > 0 && pageIndex < r.pageCount) {
            withContext(Dispatchers.IO) { runCatching { r.render(pageIndex, viewWidthPx) }.getOrNull() }
        } else null
    }

    fun open(uri: Uri) = scope.launch {
        busy = true
        runCatching {
            val bytes = withContext(Dispatchers.IO) { resolver.openInputStream(uri)!!.use { it.readBytes() } }
            val pages = withContext(Dispatchers.Default) { PageGeometry.readAll(bytes) }
            OpenDoc(uri, displayName(uri), bytes, pages)
        }.onSuccess {
            doc = it; signed = null; pageIndex = 0
            val first = it.pages.first()
            placement = BoxPlacement.default(first.displayWidth / first.displayHeight)
            status = activity.getString(R.string.status_opened, it.name)
        }.onFailure { status = activity.getString(R.string.status_open_failed, it.message) }
        busy = false
    }
    LaunchedEffect(initialPdf) { initialPdf?.let { open(it) } }

    // Android skips its picker entirely when no matching certificate is installed and just
    // returns null, so tell the user instead of doing nothing.
    fun chooseCertificate() = scope.launch {
        val chosen = DeviceCertificates.choose(activity, alias)
        if (chosen == null) {
            status = activity.getString(R.string.status_no_certificate); return@launch
        }
        runCatching { DeviceCertificates.load(activity, chosen) }
            .onSuccess { alias = chosen; identity = it; status = activity.getString(R.string.certificate_fmt, chosen) }
            .onFailure { status = activity.getString(R.string.status_sign_failed, it.message) }
    }

    fun write(uri: Uri, bytes: ByteArray) = scope.launch {
        status = runCatching {
            withContext(Dispatchers.IO) { resolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) } }
            activity.getString(R.string.status_saved, displayName(uri))
        }.getOrElse { activity.getString(R.string.status_save_failed, it.message) }
    }

    fun signedFileName(): String =
        (doc?.name ?: "document.pdf").removeSuffix(".pdf") + activity.getString(R.string.signed_file_suffix) + ".pdf"

    fun share(bytes: ByteArray) = scope.launch {
        runCatching {
            val file = withContext(Dispatchers.IO) {
                File(activity.cacheDir, "shared").apply { mkdirs() }.resolve(signedFileName()).apply { writeBytes(bytes) }
            }
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share_title)))
        }.onFailure { status = activity.getString(R.string.status_save_failed, it.message) }
    }

    val openPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { open(it) } }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val bytes = signed
        if (uri != null && bytes != null) write(uri, bytes)
    }
    // Hands a .p12/.pfx to Android's own installer, which asks for its password and stores the
    // key in the system keystore. The app never sees the password.
    val installCert = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) chooseCertificate()
    }
    val pickCertFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) { resolver.openInputStream(uri)!!.use { it.readBytes() } }
                installCert.launch(DeviceCertificates.installIntent(bytes, displayName(uri).substringBeforeLast('.')))
            }.onFailure { status = activity.getString(R.string.status_import_failed, it.message) }
        }
    }

    fun sign() {
        val d = doc ?: return
        val id = identity ?: return
        val p = placement ?: return
        val geometry = d.pages[pageIndex]
        busy = true; status = activity.getString(R.string.status_signing)
        scope.launch {
            status = runCatching {
                val request = SignatureRequest(
                    pageIndex = pageIndex,
                    rect = geometry.toPdfRect(p.left, p.top, p.width, p.height),
                    stampLabel = activity.getString(R.string.stamp_label),
                    locale = locale,
                    accentColor = accent,
                )
                signed = withContext(Dispatchers.Default) {
                    signer.sign(d.bytes, request, id, if (useTimestamp) HttpTimestampSource(DEFAULT_TSA) else null)
                }
                activity.getString(R.string.status_signed)
            }.getOrElse { activity.getString(R.string.status_sign_failed, it.message) }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)

        val d = doc
        if (d == null) {
            Button(onClick = { openPdf.launch(arrayOf("application/pdf")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.open_pdf))
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.document_fmt, d.name), Modifier.weight(1f), maxLines = 1)
                TextButton(onClick = { openPdf.launch(arrayOf("application/pdf")) }, enabled = !busy) {
                    Text(stringResource(R.string.open_another))
                }
            }

            val geometry = d.pages[pageIndex]
            val p = placement
            if (p != null) {
                if (signed == null) Text(stringResource(R.string.place_hint), style = MaterialTheme.typography.bodySmall)
                val name = identity?.let { PdfSigner.commonName(it) } ?: stringResource(R.string.your_name)
                val date = remember(locale) { SimpleDateFormat("d MMM yyyy, HH:mm:ss z", locale).format(Date()) }
                PlacementView(
                    page = pageBitmap,
                    pageAspect = geometry.displayWidth / geometry.displayHeight,
                    placement = p,
                    showBox = signed == null,
                    modifier = Modifier.onSizeChanged { viewWidthPx = it.width },
                ) { m ->
                    StampPreview(stringResource(R.string.stamp_label), name, date, AccentColors.toColor(accent), inter, m)
                }
            }
            if (d.pages.size > 1) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { pageIndex-- }, enabled = pageIndex > 0 && signed == null) { Text("‹ " + stringResource(R.string.previous_page)) }
                    Text(stringResource(R.string.page_fmt, pageIndex + 1, d.pages.size))
                    TextButton(onClick = { pageIndex++ }, enabled = pageIndex < d.pages.size - 1 && signed == null) { Text(stringResource(R.string.next_page) + " ›") }
                }
            }

            if (signed == null) {
                AccentColorPicker(accent, onSelect = { accent = it; AccentColors.save(activity, it) })

                Text(alias?.let { stringResource(R.string.certificate_fmt, it) } ?: stringResource(R.string.no_certificate))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { chooseCertificate() }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.choose_certificate), maxLines = 1)
                    }
                }
                TextButton(
                    onClick = { pickCertFile.launch(arrayOf("application/x-pkcs12", "application/pkcs12", "application/octet-stream")) },
                    enabled = !busy, modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.import_certificate)) }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = useTimestamp, onCheckedChange = { useTimestamp = it })
                    Text(stringResource(R.string.add_timestamp))
                }

                Button(onClick = { sign() }, enabled = !busy && identity != null, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.sign))
                }
            } else {
                val bytes = signed!!
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { saveAs.launch(signedFileName()) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.save_as), maxLines = 1) }
                    OutlinedButton(onClick = { write(d.uri, bytes) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.overwrite), maxLines = 1) }
                }
                OutlinedButton(onClick = { share(bytes) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.share)) }
                TextButton(
                    onClick = { doc = OpenDoc(d.uri, d.name, bytes, d.pages); signed = null },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.sign_again)) }
            }
        }

        if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}
