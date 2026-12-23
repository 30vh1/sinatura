package app.pdfsigner.desktop

import app.pdfsigner.core.SigningIdentity
import app.pdfsigner.core.TestPki
import app.pdfsigner.core.verify.SignatureVerifier
import app.pdfsigner.core.verify.TrustAnchor
import app.pdfsigner.core.verify.TrustSource
import app.pdfsigner.core.verify.VerificationStatus
import app.pdfsigner.platform.Strings
import app.pdfsigner.ui.NoticeKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.util.Locale

class DesktopTest {
    @get:Rule val folder = TemporaryFolder()

    private val pki = TestPki()

    private var recentFiles = emptyList<File>()
    @Before fun rememberSettings() { recentFiles = Settings.certificateFiles; Strings.use(Locale.US) }
    @After fun restoreSettings() { Settings.certificateFiles = recentFiles }

    private fun pdf(name: String = "contract.pdf", pages: Int = 2): File = folder.root.resolve(name).also { file ->
        PDDocument().use { doc -> repeat(pages) { doc.addPage(PDPage(PDRectangle.A4)) }; doc.save(file) }
    }

    private fun p12(id: SigningIdentity, password: String, name: String = "me.p12"): File = folder.root.resolve(name).also { file ->
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        store.setKeyEntry("me", id.privateKey, password.toCharArray(), id.certificateChain.toTypedArray())
        file.outputStream().use { store.store(it, password.toCharArray()) }
    }

    private fun app(installed: List<CertificateEntry> = emptyList(), test: suspend (AppController) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val app = AppController(scope, { installed }, { listOf(TrustAnchor(pki.root, TrustSource.USER)) })
        try { test(app) } finally { scope.cancel() }
    }

    private suspend fun AppController.until(what: String, condition: AppController.() -> Boolean) = try {
        withTimeout(20_000) { while (!condition()) delay(10) }
    } catch (e: Exception) { throw AssertionError("Never happened: $what. Notice: ${state.notice}, dialog: $dialog", e) }

    @Test fun `opens, signs with a certificate file and overwrites`() = app { app ->
        val file = pdf()
        val before = file.readBytes()
        app.open(file)
        app.until("opened") { state.pageCount == 2 && !state.busy }

        app.askPassword(p12(pki.signer("Ana Ñúñez"), "s3cret"))
        val dialog = app.dialog as AppDialog.Password
        app.unlock(dialog.file, "wrong")
        app.until("password refused") { (this.dialog as? AppDialog.Password)?.wrong == true }
        app.unlock(dialog.file, "s3cret")
        app.until("certificate loaded") { state.cert != null }
        assertEquals("Ana Ñúñez", app.state.cert!!.name)

        app.setTimestamp(false)
        app.placeStamp(1)
        app.nextPage(); app.previousPage()
        assertEquals("Scrolling leaves the signature where it is", 1, app.stampPage)
        app.sign()
        app.until("signed") { state.signed && !state.busy }
        assertArrayEquals("Signing alone must not touch the file", before, file.readBytes())

        app.overwrite()
        app.until("saved") { savedTo == file }
        assertEquals(NoticeKind.Success, app.state.notice!!.kind)
        val report = SignatureVerifier(listOf(TrustAnchor(pki.root, TrustSource.USER))).verify(file.readBytes())
        assertEquals(VerificationStatus.VALID, report.signatures.single().status)
        assertEquals(1, report.signatures.single().pageIndex)
        assertEquals("No temporary files left behind", setOf("contract.pdf", "me.p12"), folder.root.list()!!.toSet())
    }

    @Test fun `does not lose an unsaved signature`() = app { app ->
        val id = pki.signer()
        app.open(pdf())
        app.until("opened") { state.pageCount == 2 && !state.busy }
        app.useCertificate(CertificateEntry(CertificateSource.FILE, id.signerCertificate) { id })
        app.until("certificate loaded") { state.cert != null }
        app.setTimestamp(false)
        app.sign()
        app.until("signed") { state.signed && !state.busy }

        app.open(pdf("other.pdf"))
        assertTrue(app.dialog is AppDialog.Unsaved)
        assertEquals("contract.pdf", app.state.docName)
        (app.dialog as AppDialog.Unsaved).proceed()
        app.until("other opened") { state.docName == "other.pdf" }
        assertFalse(app.state.signed)
    }

    @Test fun `remembers recent documents`() = app { app ->
        Settings.recentDocuments = emptyList()
        for (name in listOf("a.pdf", "b.pdf", "a.pdf")) {
            app.open(pdf(name))
            app.until("opened $name") { state.docName == name && !state.busy }
        }
        assertEquals(listOf("a.pdf", "b.pdf"), app.recentDocuments.map { it.name })
        app.clearRecentDocuments()
        assertEquals(emptyList<File>(), Settings.recentDocuments)
    }

    @Test fun `signing without a certificate asks for one`() = app { app ->
        app.open(pdf())
        app.until("opened") { state.pageCount == 2 && !state.busy }
        app.sign()
        assertTrue(app.dialog is AppDialog.PickCertificate)
        assertFalse(app.state.busy)
    }

    @Test fun `reports files it can't open`() = app { app ->
        app.open(folder.root.resolve("broken.pdf").apply { writeText("not a pdf") })
        app.until("error") { state.notice?.kind == NoticeKind.Error && !state.busy }
        app.open(folder.root.resolve("notes.txt").apply { writeText("x") })
        assertEquals(Strings.get("not_a_pdf"), app.state.notice!!.text)
        assertEquals(null, app.state.docName)
    }

    @Test fun `certificate files need the right password`() {
        val file = p12(pki.signer(), "right")
        assertThrows(WrongPasswordException::class.java) { Certificates.fromFile(file, "wrong".toCharArray()) }
        val identity = Certificates.fromFile(file, "right".toCharArray()).single().load()
        assertEquals(2, identity.certificateChain.size)
    }

    @Test fun `replacing a file keeps links and permissions`() {
        assumeTrue("POSIX only", File.separatorChar == '/')
        val real = folder.root.resolve("real.pdf").apply { writeText("old") }
        Files.setPosixFilePermissions(real.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-rw-r--"))
        val link = folder.root.resolve("link.pdf")
        Files.createSymbolicLink(link.toPath(), real.toPath())
        AppController.replaceFile(link, "new".toByteArray())
        assertTrue(Files.isSymbolicLink(link.toPath()))
        assertEquals("new", real.readText())
        assertEquals("rw-rw-r--", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(real.toPath())))
    }

    @Test fun `reads every browser certificate database`() {
        assumeTrue("Needs Linux with NSS tools", listOf("certutil", "pk12util").all { File("/usr/bin/$it").exists() })
        val realHome = System.getProperty("user.home")
        System.setProperty("user.home", folder.root.path)
        try {
            for ((dir, name) in listOf(".pki/nssdb" to "Chrome User", ".mozilla/firefox/ab.default" to "Firefox User")) {
                val db = folder.root.resolve(dir).apply { mkdirs() }
                run("certutil", "-N", "-d", "sql:$db", "--empty-password")
                run("pk12util", "-i", p12(pki.signer(name, ec = name.startsWith("Fire")), "pw", "$name.p12").path, "-d", "sql:$db", "-W", "pw", "-K", "")
            }
            val found = NssStores.entries()
            assertEquals(setOf("Chrome User", "Firefox User"), found.map { AppController.subjectName(it.certificate) }.toSet())
            for (entry in found) app { app ->
                app.open(pdf())
                app.until("opened") { state.pageCount == 2 && !state.busy }
                app.useCertificate(entry)
                app.until("certificate loaded") { state.cert != null }
                app.setTimestamp(false)
                app.sign()
                app.until("signed") { state.signed && !state.busy }
                app.until("checked") { !state.verification.checking }
                assertEquals(VerificationStatus.VALID, app.state.verification.overall)
            }
            assertEquals("Can be listed again", 2, NssStores.entries().size)
        } finally {
            System.setProperty("user.home", realHome)
        }
    }

    private fun run(vararg command: String) {
        val p = ProcessBuilder(*command).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(out, 0, p.waitFor())
    }

    @Test fun `trusts the public authorities`() {
        assertTrue(DesktopTrust.anchors().size > 50)
        // Issuer of Spain's most used personal certificates.
        assertTrue(DesktopTrust.anchors().any { "FNMT" in it.certificate.subjectX500Principal.name })
    }

    @Test fun `every text exists in every language`() {
        val base = keys("values")
        for (language in listOf("es", "gl")) assertEquals(base, keys("values-$language"))
        for (language in listOf("en", "es", "gl")) {
            Strings.use(Locale.forLanguageTag(language))
            for ((name, placeholders) in base) {
                val text = Strings.get(name, *Array(placeholders.size) { "X" })
                assertFalse("$language/$name: $text", text.isBlank() || '\\' in text || "%1" in text)
            }
        }
        Strings.use(Locale.FRANCE)
        assertEquals("Open PDF", Strings.get("open_pdf"))
        assertEquals("en", Strings.locale.language)
    }

    /** Desktop texts by name, with their placeholders. */
    private fun keys(dir: String): Map<String, List<String>> {
        val xml = javaClass.getResource("/strings/desktop/$dir/strings.xml")!!.readText()
        return Regex("<string name=\"(\\w+)\">(.*?)</string>").findAll(xml)
            .associate { m -> m.groupValues[1] to Regex("%\\d\\$[sd]").findAll(m.groupValues[2]).map { it.value }.toList() }
    }
}
