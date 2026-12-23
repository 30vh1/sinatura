package app.pdfsigner

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import app.pdfsigner.core.HttpRevocationSource
import app.pdfsigner.core.HttpTimestampSource
import app.pdfsigner.core.PageGeometry
import app.pdfsigner.core.PdfSigner
import app.pdfsigner.core.SignatureFonts
import app.pdfsigner.core.SignatureRequest
import app.pdfsigner.core.SigningIdentity
import app.pdfsigner.ui.CertInfo
import app.pdfsigner.ui.Notice
import app.pdfsigner.ui.NoticeKind
import app.pdfsigner.ui.PdfSignerTheme
import app.pdfsigner.ui.SignerActions
import app.pdfsigner.ui.SignerScreen
import app.pdfsigner.ui.SignerUiState
import app.pdfsigner.ui.VerificationUiState
import app.pdfsigner.ui.toUi
import app.pdfsigner.core.verify.SignatureVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val incoming = IncomingPdf.from(intent)
        setContent { PdfSignerTheme { SignerController(this, incoming) } }
    }
}

/** Free public RFC 3161 service; only the SHA-256 hash of the signature is sent. */
/** Caps zoomed page renders (3x a 1080px view would be ~3240px wide, ~40 MB for A4). */
private const val MAX_RENDER_WIDTH = 3000

private const val DEFAULT_TSA = "http://timestamp.digicert.com"

/** A PDF loaded in memory plus what the viewer needs. */
private class OpenDoc(
    val uri: Uri,
    val name: String,
    val bytes: ByteArray,
    val pages: List<PageGeometry>,
    /** False when the source is read-only (typical for "Open with" / "Share"), so only Save as / Share apply. */
    val canOverwrite: Boolean,
)

/** Owns the app state and side effects; SignerScreen only draws it. */
@Composable
private fun SignerController(activity: ComponentActivity, initialPdf: Uri?) {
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
    var useLtv by remember { mutableStateOf(true) }
    var signed by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    var verification by remember { mutableStateOf(VerificationUiState()) }
    var showVerification by remember { mutableStateOf(false) }
    // Opened from "Check a PDF's signatures": back from the results returns to the start screen.
    var verifyOnly by remember { mutableStateOf(false) }

    fun info(text: String) { notice = Notice(text, NoticeKind.Info) }
    fun success(text: String) { notice = Notice(text, NoticeKind.Success) }
    fun error(text: String) { notice = Notice(text, NoticeKind.Error) }

    val signer = remember {
        PdfSigner(SignatureFonts({ activity.assets.open("fonts/Inter-Regular.ttf") }, { activity.assets.open("fonts/Inter-SemiBold.ttf") }))
    }

    fun displayName(uri: Uri): String =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.endsWith(".pdf", ignoreCase = true) } ?: "document.pdf"

    // What the viewer shows: the signed result once there is one, otherwise the open document.
    val viewBytes = signed ?: doc?.bytes
    var renderer by remember { mutableStateOf<PageRenderer?>(null) }
    DisposableEffect(viewBytes) {
        val r = viewBytes?.let { runCatching { PageRenderer(activity, it) }.getOrNull() }
        renderer = r
        onDispose { r?.close() }
    }
    // Check the signatures of whatever is on screen: the opened PDF, or the freshly signed result.
    val dateFormat = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
    LaunchedEffect(viewBytes) {
        val bytes = viewBytes ?: run { verification = VerificationUiState(); return@LaunchedEffect }
        verification = VerificationUiState(checking = true)
        verification = withContext(Dispatchers.Default) {
            runCatching { SignatureVerifier(DeviceTrust.anchors()).verify(bytes).toUi { dateFormat.format(it) } }
                .getOrElse { VerificationUiState(unreadable = true) }
        }
    }

    var viewWidthPx by remember { mutableIntStateOf(0) }
    // Zoomed in, the page is rendered at 2x or 3x the view width so text stays sharp.
    var renderScale by remember { mutableIntStateOf(1) }
    var pageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(renderer, pageIndex, viewWidthPx, renderScale) {
        val r = renderer
        pageBitmap = if (r != null && viewWidthPx > 0 && pageIndex < r.pageCount) {
            val width = (viewWidthPx * renderScale).coerceAtMost(MAX_RENDER_WIDTH)
            withContext(Dispatchers.IO) {
                runCatching { r.render(pageIndex, width) }
                    .recoverCatching { if (width > viewWidthPx) r.render(pageIndex, viewWidthPx) else throw it }
                    .getOrNull()
            }
        } else null
    }

    fun open(uri: Uri, verifyAfterOpen: Boolean = false) = scope.launch {
        busy = true
        runCatching {
            val bytes = withContext(Dispatchers.IO) { resolver.openInputStream(uri)!!.use { it.readBytes() } }
            val pages = withContext(Dispatchers.Default) { PageGeometry.readAll(bytes) }
            OpenDoc(uri, displayName(uri), bytes, pages, IncomingPdf.canOverwrite(activity, uri))
        }.onSuccess {
            doc = it; signed = null; pageIndex = 0; notice = null; showVerification = verifyAfterOpen; verifyOnly = verifyAfterOpen
            val first = it.pages.first()
            placement = BoxPlacement.default(first.displayWidth / first.displayHeight)
        }.onFailure { error(activity.getString(R.string.status_open_failed, it.message)) }
        busy = false
    }
    LaunchedEffect(initialPdf) { initialPdf?.let { open(it) } }

    // Android skips its picker entirely when no matching certificate is installed and just
    // returns null, so tell the user instead of doing nothing.
    fun chooseCertificate() = scope.launch {
        val chosen = DeviceCertificates.choose(activity, alias)
        if (chosen == null) {
            if (identity == null) info(activity.getString(R.string.status_no_certificate))
            return@launch
        }
        runCatching { DeviceCertificates.load(activity, chosen) }
            .onSuccess { alias = chosen; identity = it; notice = null }
            .onFailure { error(activity.getString(R.string.status_sign_failed, it.message)) }
    }

    fun write(uri: Uri, bytes: ByteArray) = scope.launch {
        runCatching {
            withContext(Dispatchers.IO) { resolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) } }
        }.onSuccess { success(activity.getString(R.string.status_saved, displayName(uri))) }
            .onFailure { error(activity.getString(R.string.status_save_failed, it.message)) }
    }

    fun signedFileName(): String =
        (doc?.name ?: "document.pdf").removeSuffix(".pdf") + activity.getString(R.string.signed_file_suffix) + ".pdf"

    /** Writes the signed PDF to the cache and returns a content URI other apps can be granted. */
    suspend fun signedCacheUri(bytes: ByteArray): Uri {
        val file = withContext(Dispatchers.IO) {
            File(activity.cacheDir, "shared").apply { mkdirs() }.resolve(signedFileName()).apply { writeBytes(bytes) }
        }
        return FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
    }

    val openPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { open(it) } }
    val openPdfToVerify = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { open(it, verifyAfterOpen = true) } }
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
            }.onFailure { error(activity.getString(R.string.status_import_failed, it.message)) }
        }
    }

    val actions = object : SignerActions {
        override fun openPdf() = openPdf.launch(arrayOf("application/pdf"))
        override fun closeDocument() { doc = null; signed = null; notice = null; showVerification = false; verifyOnly = false }
        override fun showSignatures() { showVerification = true }
        override fun hideSignatures() { if (verifyOnly) closeDocument() else showVerification = false }
        override fun signCheckedDocument() { verifyOnly = false; showVerification = false }
        override fun checkPdfSignatures() = openPdfToVerify.launch(arrayOf("application/pdf"))
        override fun chooseCertificate() { chooseCertificate() }
        override fun importCertificate() = pickCertFile.launch(arrayOf("application/x-pkcs12", "application/pkcs12", "application/octet-stream"))
        override fun setAccent(rgb: Int) { accent = rgb; AccentColors.save(activity, rgb) }
        override fun setTimestamp(enabled: Boolean) { useTimestamp = enabled }
        override fun setLtv(enabled: Boolean) { useLtv = enabled }
        override fun previousPage() { if (pageIndex > 0) pageIndex-- }
        override fun nextPage() { if (pageIndex < (doc?.pages?.size ?: 1) - 1) pageIndex++ }
        override fun pageWidthChanged(px: Int) { viewWidthPx = px }
        override fun saveAs() = saveAs.launch(signedFileName())
        override fun overwrite() { val d = doc; val s = signed; if (d != null && s != null) write(d.uri, s) }
        override fun signAgain() { val d = doc; val s = signed ?: return; if (d != null) doc = OpenDoc(d.uri, d.name, s, d.pages, d.canOverwrite); signed = null; notice = null }

        override fun share() {
            val bytes = signed ?: return
            scope.launch {
                runCatching {
                    val uri = signedCacheUri(bytes)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share_title)))
                }.onFailure { error(activity.getString(R.string.status_save_failed, it.message)) }
            }
        }

        override fun openSigned() {
            val bytes = signed ?: return
            scope.launch {
                runCatching {
                    val view = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(signedCacheUri(bytes), "application/pdf")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    activity.startActivity(view)
                }.onFailure {
                    if (it is ActivityNotFoundException) error(activity.getString(R.string.status_no_pdf_viewer))
                    else error(activity.getString(R.string.status_open_failed, it.message))
                }
            }
        }

        override fun pageZoomChanged(scale: Float) {
            renderScale = when {
                scale >= 2.5f -> 3
                scale > 1.2f -> 2
                else -> 1
            }
        }

        override fun sign() {
            val d = doc ?: return
            val id = identity ?: return
            val p = placement ?: return
            val geometry = d.pages[pageIndex]
            busy = true; notice = null
            scope.launch {
                runCatching {
                    val request = SignatureRequest(
                        pageIndex = pageIndex,
                        rect = geometry.toPdfRect(p.left, p.top, p.width, p.height),
                        stampLabel = activity.getString(R.string.stamp_label),
                        locale = locale,
                        accentColor = accent,
                    )
                    withContext(Dispatchers.Default) {
                        signer.sign(
                            d.bytes, request, id,
                            timestampSource = if (useTimestamp) HttpTimestampSource(DEFAULT_TSA) else null,
                            revocationSource = if (useTimestamp && useLtv) HttpRevocationSource() else null,
                        )
                    }
                }.onSuccess { signed = it; if (!d.canOverwrite) info(activity.getString(R.string.read_only_hint)) }
                    .onFailure { error(activity.getString(R.string.status_sign_failed, it.message)) }
                busy = false
            }
        }
    }

    val d = doc
    val geometry = d?.pages?.getOrNull(pageIndex)
    val stampDate = remember(locale) { SimpleDateFormat("d MMM yyyy, HH:mm:ss z", locale).format(Date()) }
    SignerScreen(
        SignerUiState(
            docName = d?.name,
            pageIndex = pageIndex,
            pageCount = d?.pages?.size ?: 0,
            pageAspect = geometry?.let { it.displayWidth / it.displayHeight } ?: 0.707f,
            page = pageBitmap,
            placement = placement,
            cert = identity?.let { certInfo(it, locale) },
            accent = accent,
            useTimestamp = useTimestamp,
            useLtv = useLtv,
            signed = signed != null,
            canOverwrite = d?.canOverwrite ?: true,
            busy = busy,
            notice = notice,
            stampLabel = activity.getString(R.string.stamp_label),
            stampDate = stampDate,
            verification = verification,
            showVerification = showVerification,
            verifyOnly = verifyOnly,
            appVersion = remember { runCatching { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName }.getOrNull().orEmpty() },
        ),
        actions,
    )
}

private fun certInfo(identity: SigningIdentity, locale: java.util.Locale): CertInfo {
    val cert = identity.signerCertificate
    val issuer = X500Name.getInstance(cert.issuerX500Principal.encoded).let { n ->
        n.getRDNs(BCStyle.CN).firstOrNull()?.first?.value?.let { IETFUtils.valueToString(it) } ?: n.toString()
    }
    return CertInfo(
        name = PdfSigner.commonName(identity),
        issuer = issuer,
        validUntil = DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(cert.notAfter),
    )
}
