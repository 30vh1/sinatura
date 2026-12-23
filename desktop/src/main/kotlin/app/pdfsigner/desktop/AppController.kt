package app.pdfsigner.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.pdfsigner.AccentColors
import app.pdfsigner.BoxPlacement
import app.pdfsigner.core.HttpRevocationSource
import app.pdfsigner.core.HttpTimestampSource
import app.pdfsigner.core.PageGeometry
import app.pdfsigner.core.PdfSigner
import app.pdfsigner.core.SignatureFonts
import app.pdfsigner.core.SignatureRequest
import app.pdfsigner.core.SigningIdentity
import app.pdfsigner.core.verify.SignatureVerifier
import app.pdfsigner.core.verify.TrustAnchor
import app.pdfsigner.platform.FileDialogs
import app.pdfsigner.platform.Shell
import app.pdfsigner.platform.Strings
import app.pdfsigner.ui.CertInfo
import app.pdfsigner.ui.Notice
import app.pdfsigner.ui.NoticeKind
import app.pdfsigner.ui.SignerActions
import app.pdfsigner.ui.SignerUiState
import app.pdfsigner.ui.VerificationUiState
import app.pdfsigner.ui.toUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import java.awt.Frame
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.cert.X509Certificate
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date

/** Free public RFC 3161 service; only the SHA-256 hash of the signature is sent. */
private const val DEFAULT_TSA = "http://timestamp.digicert.com"

/** Caps zoomed page renders (about 48 MB for A4). */
private const val MAX_RENDER_WIDTH = 3400

private class OpenDoc(val file: File, val bytes: ByteArray, val pages: List<PageGeometry>)

/** A question shown over the window. */
sealed interface AppDialog {
    data object About : AppDialog
    /** [entries] is null while they are being looked up. */
    data class PickCertificate(val entries: List<CertificateEntry>?, val recentFiles: List<File>) : AppDialog
    data class Password(val file: File, val wrong: Boolean = false, val checking: Boolean = false) : AppDialog
    data class Unsaved(val proceed: () -> Unit) : AppDialog
}

/** Owns the app state and side effects; DesktopScreen only draws it. The Android twin is MainActivity. */
class AppController(
    private val scope: CoroutineScope,
    private val installedCertificates: () -> List<CertificateEntry> = Certificates::installed,
    private val trustAnchors: () -> List<TrustAnchor> = DesktopTrust::anchors,
) : SignerActions {
    /** Parent of native dialogs. */
    var window: Frame? = null

    var dialog by mutableStateOf<AppDialog?>(null)
        private set
    /** Where the signed PDF on screen was saved, once it has been. */
    var savedTo by mutableStateOf<File?>(null)
        private set

    private var doc by mutableStateOf<OpenDoc?>(null)
    private var pageIndex by mutableIntStateOf(0)
    private var placement by mutableStateOf<BoxPlacement?>(null)
    private var identity by mutableStateOf<SigningIdentity?>(null)
    private var stampAccent by mutableIntStateOf(AccentColors.load())
    private var useTimestamp by mutableStateOf(true)
    private var useLtv by mutableStateOf(true)
    private var signed by mutableStateOf<ByteArray?>(null)
    private var busy by mutableStateOf(false)
    private var notice by mutableStateOf<Notice?>(null)
    private var verification by mutableStateOf(VerificationUiState())
    private var showVerification by mutableStateOf(false)
    private var verifyOnly by mutableStateOf(false)
    private var pageBitmap by mutableStateOf<ImageBitmap?>(null)

    private val locale get() = Strings.locale
    private val signer = PdfSigner(SignatureFonts({ resource("/fonts/Inter-Regular.ttf") }, { resource("/fonts/Inter-SemiBold.ttf") }))
    private val version = resource("/version.properties").use { java.util.Properties().apply { load(it) }.getProperty("version") }
    private val stampDate = SimpleDateFormat("d MMM yyyy, HH:mm:ss z", locale).format(Date())

    private var renderer: PageRenderer? = null
    private var viewWidthPx = 0
    private var renderScale = 1
    private var renderJob: Job? = null
    private var verifyJob: Job? = null

    private val hasUnsavedSignature get() = signed != null && savedTo == null

    val state: SignerUiState
        get() {
            val d = doc
            val geometry = d?.pages?.getOrNull(pageIndex)
            return SignerUiState(
                docName = d?.file?.name,
                pageIndex = pageIndex,
                pageCount = d?.pages?.size ?: 0,
                pageAspect = geometry?.let { it.displayWidth / it.displayHeight } ?: 0.707f,
                page = pageBitmap,
                placement = placement,
                cert = identity?.let(::certInfo),
                accent = stampAccent,
                useTimestamp = useTimestamp,
                useLtv = useLtv,
                signed = signed != null,
                canOverwrite = d?.file?.canWrite() ?: true,
                busy = busy,
                notice = notice,
                stampLabel = text("stamp_label"),
                stampDate = stampDate,
                verification = verification,
                showVerification = showVerification,
                verifyOnly = verifyOnly,
                appVersion = version,
            )
        }

    // ------------------------------------------------------------ documents

    override fun openPdf() = pickPdf(verify = false)

    override fun checkPdfSignatures() = pickPdf(verify = true)

    private fun pickPdf(verify: Boolean) {
        if (busy) return
        scope.launch {
            val file = withContext(Dispatchers.IO) { FileDialogs.open(window, text("open_pdf"), listOf("pdf")) }
            if (file != null) open(file, verify)
        }
    }

    /** Also the entry point for files dropped on the window or opened with the app. */
    fun open(file: File, verify: Boolean = false) = keepingSignature {
        if (busy) return@keepingSignature
        if (!file.extension.equals("pdf", ignoreCase = true)) { error(text("not_a_pdf")); return@keepingSignature }
        busy = true
        scope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                val pages = withContext(Dispatchers.Default) { PageGeometry.readAll(bytes) }
                OpenDoc(file.absoluteFile, bytes, pages)
            }.onSuccess {
                doc = it; signed = null; savedTo = null; pageIndex = 0; notice = null
                showVerification = verify; verifyOnly = verify
                val first = it.pages.first()
                placement = BoxPlacement.default(first.displayWidth / first.displayHeight)
                contentChanged()
            }.onFailure { error(text("status_open_failed", it.message.orEmpty())) }
            busy = false
        }
    }

    override fun closeDocument() = keepingSignature {
        doc = null; signed = null; savedTo = null; notice = null; showVerification = false; verifyOnly = false
        contentChanged()
    }

    /** Runs [action] at once, or after the user agrees to lose a signed PDF they haven't saved. */
    fun keepingSignature(action: () -> Unit) {
        if (hasUnsavedSignature) dialog = AppDialog.Unsaved { dialog = null; action() } else action()
    }

    /** The bytes on screen changed: show them and check their signatures. */
    private fun contentChanged() {
        val bytes = signed ?: doc?.bytes
        verifyJob?.cancel()
        renderJob?.cancel()
        val old = renderer
        renderer = null
        scope.launch(Dispatchers.IO) { old?.close() }
        if (bytes == null) { pageBitmap = null; verification = VerificationUiState(); return }
        if (signed == null) pageBitmap = null
        renderJob = scope.launch {
            renderer = withContext(Dispatchers.IO) { runCatching { PageRenderer(bytes) }.getOrNull() }
            render()
        }
        verification = VerificationUiState(checking = true)
        val dates = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
        verifyJob = scope.launch {
            verification = withContext(Dispatchers.Default) {
                runCatching { SignatureVerifier(trustAnchors()).verify(bytes).toUi { dates.format(it) } }
                    .getOrElse { VerificationUiState(unreadable = true) }
            }
        }
    }

    // ------------------------------------------------------------ page view

    override fun previousPage() = goTo(pageIndex - 1)

    override fun nextPage() = goTo(pageIndex + 1)

    private fun goTo(page: Int) {
        val d = doc ?: return
        if (page !in d.pages.indices || signed != null || busy) return
        pageIndex = page
        pageBitmap = null
        requestRender()
    }

    override fun pageWidthChanged(px: Int) {
        if (px == viewWidthPx) return
        viewWidthPx = px
        requestRender()
    }

    override fun pageZoomChanged(scale: Float) {
        val wanted = when {
            scale >= 2.5f -> 3
            scale > 1.2f -> 2
            else -> 1
        }
        if (wanted == renderScale) return
        renderScale = wanted
        requestRender()
    }

    private fun requestRender() {
        if (renderer == null) return // contentChanged is still loading it, and renders when done
        renderJob?.cancel()
        renderJob = scope.launch { render() }
    }

    private suspend fun render() {
        val r = renderer ?: return
        val page = pageIndex
        val width = (viewWidthPx * renderScale).coerceAtMost(maxOf(MAX_RENDER_WIDTH, viewWidthPx))
        if (width <= 0 || page >= r.pageCount) return
        pageBitmap = withContext(Dispatchers.IO) { runCatching { r.render(page, width) }.getOrNull() } ?: pageBitmap
    }

    // ------------------------------------------------------------ certificates

    override fun chooseCertificate() {
        val recent = Settings.certificateFiles
        dialog = AppDialog.PickCertificate(null, recent)
        scope.launch {
            val found = withContext(Dispatchers.IO) { runCatching(installedCertificates).getOrDefault(emptyList()) }
            if (dialog is AppDialog.PickCertificate) dialog = AppDialog.PickCertificate(found, recent)
        }
    }

    fun useCertificate(entry: CertificateEntry) {
        dialog = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { entry.load() } }
                .onSuccess { identity = it; notice = null }
                .onFailure { error(text("status_sign_failed", it.message.orEmpty())) }
        }
    }

    override fun importCertificate() {
        scope.launch {
            val file = withContext(Dispatchers.IO) { FileDialogs.open(window, text("import_certificate"), listOf("p12", "pfx")) }
            if (file != null) askPassword(file)
        }
    }

    fun askPassword(file: File) { dialog = AppDialog.Password(file) }

    fun unlock(file: File, password: String) {
        dialog = AppDialog.Password(file, checking = true)
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Certificates.fromFile(file, password.toCharArray()) } }
                .onSuccess { entries ->
                    Settings.certificateFiles = listOf(file.absoluteFile) + Settings.certificateFiles
                    when (entries.size) {
                        0 -> { dialog = null; error(text("status_import_failed", text("certificates_none"))) }
                        1 -> useCertificate(entries.single())
                        else -> dialog = AppDialog.PickCertificate(entries, emptyList())
                    }
                }.onFailure {
                    if (it is WrongPasswordException) dialog = AppDialog.Password(file, wrong = true)
                    else { dialog = null; error(text("status_import_failed", it.message.orEmpty())) }
                }
        }
    }

    // ------------------------------------------------------------ signing

    override fun setAccent(rgb: Int) { stampAccent = rgb; AccentColors.save(rgb) }
    override fun setTimestamp(enabled: Boolean) { useTimestamp = enabled }
    override fun setLtv(enabled: Boolean) { useLtv = enabled }

    override fun sign() {
        val d = doc ?: return
        val id = identity ?: return
        val p = placement ?: return
        if (busy || signed != null) return
        val request = SignatureRequest(
            pageIndex = pageIndex,
            rect = d.pages[pageIndex].toPdfRect(p.left, p.top, p.width, p.height),
            stampLabel = text("stamp_label"),
            locale = locale,
            accentColor = stampAccent,
        )
        val timestamp = if (useTimestamp) HttpTimestampSource(DEFAULT_TSA) else null
        val revocation = if (useTimestamp && useLtv) HttpRevocationSource() else null
        busy = true; notice = null
        scope.launch {
            // On IO: it waits for the network, and the system may stop to ask for a PIN.
            runCatching { withContext(Dispatchers.IO) { signer.sign(d.bytes, request, id, timestampSource = timestamp, revocationSource = revocation) } }
                .onSuccess {
                    signed = it; savedTo = null
                    contentChanged()
                    if (!d.file.canWrite()) info(text("read_only_hint"))
                }.onFailure {
                    // Only the timestamp can fail this way: missing certificate status never stops signing.
                    if (isOffline(it)) error(text("timestamp_unreachable"))
                    else error(text("status_sign_failed", it.message.orEmpty()))
                }
            busy = false
        }
    }

    override fun signAgain() {
        val d = doc ?: return
        val s = signed ?: return
        // Keep working on the saved copy, so that Overwrite then replaces that one.
        doc = OpenDoc(savedTo ?: d.file, s, d.pages); signed = null; savedTo = null; notice = null
        contentChanged()
    }

    // ------------------------------------------------------------ results

    override fun saveAs() {
        val d = doc ?: return
        val bytes = signed ?: return
        scope.launch {
            val suggested = d.file.resolveSibling(signedName(d.file))
            val target = withContext(Dispatchers.IO) { FileDialogs.save(window, text("save_as"), suggested) }
            if (target != null) write(target, bytes)
        }
    }

    override fun overwrite() {
        val d = doc ?: return
        val bytes = signed ?: return
        scope.launch { write(d.file, bytes) }
    }

    private suspend fun write(target: File, bytes: ByteArray) {
        runCatching { withContext(Dispatchers.IO) { replaceFile(target, bytes) } }
            .onSuccess { savedTo = target; success(text("status_saved", target.name)) }
            .onFailure { error(text("status_save_failed", it.message.orEmpty())) }
    }

    override fun openSigned() {
        val d = doc ?: return
        val bytes = signed ?: return
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val file = savedTo ?: Files.createTempDirectory("sinatura").toFile().let { dir ->
                        dir.deleteOnExit()
                        dir.resolve(signedName(d.file)).apply { writeBytes(bytes); deleteOnExit() }
                    }
                    Shell.open(file)
                }
            }.onFailure { error(text("status_no_pdf_viewer")) }
        }
    }

    fun showInFolder() {
        val file = savedTo ?: return info(text("save_first"))
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Shell.reveal(file) } }
                .onFailure { error(text("status_open_failed", it.message.orEmpty())) }
        }
    }

    // ------------------------------------------------------------ screens and dialogs

    override fun showSignatures() { showVerification = true }
    override fun hideSignatures() { if (verifyOnly) closeDocument() else showVerification = false }
    override fun signCheckedDocument() { verifyOnly = false; showVerification = false }
    fun showAbout() { dialog = AppDialog.About }
    fun closeDialog() { dialog = null }

    private fun info(text: String) { notice = Notice(text, NoticeKind.Info) }
    private fun success(text: String) { notice = Notice(text, NoticeKind.Success) }
    private fun error(text: String) { notice = Notice(text, NoticeKind.Error) }

    private fun certInfo(identity: SigningIdentity): CertInfo {
        val cert = identity.signerCertificate
        return CertInfo(PdfSigner.commonName(identity), issuerName(cert), DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(cert.notAfter))
    }

    companion object {
        private fun text(id: String, vararg args: Any) = Strings.get(id, *args)

        private fun resource(path: String) = AppController::class.java.getResourceAsStream(path)!!

        fun subjectName(cert: X509Certificate) = commonName(X500Name.getInstance(cert.subjectX500Principal.encoded))

        fun issuerName(cert: X509Certificate) = commonName(X500Name.getInstance(cert.issuerX500Principal.encoded))

        private fun commonName(name: X500Name) =
            name.getRDNs(BCStyle.CN).firstOrNull()?.first?.value?.let { IETFUtils.valueToString(it) } ?: name.toString()

        internal fun isOffline(e: Throwable) =
            e is UnknownHostException || e is SocketException || e is SocketTimeoutException

        internal fun signedName(original: File) = original.nameWithoutExtension + text("signed_file_suffix") + ".pdf"

        /**
         * Writes next to the target first and then swaps, so a full disk or a crash can't leave the
         * user's only copy half written.
         */
        internal fun replaceFile(target: File, bytes: ByteArray) {
            // Follow links, so that the file they point at is updated and the link stays.
            val real = if (target.exists()) target.canonicalFile else target.absoluteFile
            val temp = try {
                File.createTempFile(".sinatura", ".tmp", real.parentFile)
            } catch (_: IOException) {
                real.writeBytes(bytes) // The folder is read-only but the file isn't.
                return
            }
            try {
                temp.writeBytes(bytes)
                if (real.exists()) runCatching {
                    Files.setPosixFilePermissions(temp.toPath(), Files.getPosixFilePermissions(real.toPath()))
                }
                try {
                    Files.move(temp.toPath(), real.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temp.toPath(), real.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                temp.delete()
            }
        }
    }
}
