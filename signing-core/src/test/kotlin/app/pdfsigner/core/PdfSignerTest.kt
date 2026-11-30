package app.pdfsigner.core

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import eu.europa.esig.dss.enumerations.Indication
import eu.europa.esig.dss.enumerations.SignatureLevel
import eu.europa.esig.dss.model.InMemoryDocument
import eu.europa.esig.dss.model.x509.CertificateToken
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier
import eu.europa.esig.dss.spi.x509.CommonTrustedCertificateSource
import eu.europa.esig.dss.validation.SignedDocumentValidator
import eu.europa.esig.dss.validation.reports.Reports
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.BeforeClass
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class PdfSignerTest {

    companion object {
        private lateinit var pki: TestPki
        private val fontDir = File("src/main/assets/fonts")
        private val outDir = File("build/test-output").apply { mkdirs() }

        @BeforeClass @JvmStatic
        fun setUp() { pki = TestPki() }
    }

    private val signer = PdfSigner(SignatureFonts({ File(fontDir, "Inter-Regular.ttf").inputStream() }, { File(fontDir, "Inter-SemiBold.ttf").inputStream() }))
    private val box = PdfRect(350f, 60f, 200f, 70f)

    private fun samplePdf(pages: Int = 2, rotateSecond: Boolean = false): ByteArray = PDDocument().use { doc ->
        repeat(pages) { i -> doc.addPage(PDPage(PDRectangle.A4).apply { if (i == 1 && rotateSecond) rotation = 90 }) }
        ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
    }

    private fun validate(pdf: ByteArray): Reports {
        val verifier = CommonCertificateVerifier().apply {
            setTrustedCertSources(CommonTrustedCertificateSource().apply { addCertificate(CertificateToken(pki.root)) })
            // Offline: no revocation data in this spike (that is step 3, LTV).
            aiaSource = null; ocspSource = null; crlSource = null
        }
        val validator = SignedDocumentValidator.fromDocument(InMemoryDocument(pdf))
        validator.setCertificateVerifier(verifier)
        return validator.validateDocument()
    }

    private fun assertCryptographicallyValid(reports: Reports, expectedCount: Int, level: SignatureLevel) {
        val sigs = reports.diagnosticData.signatures
        assertEquals(expectedCount, sigs.size)
        for (s in sigs) {
            assertTrue("signature intact", s.isSignatureIntact)
            assertTrue("signature value valid", s.isSignatureValid)
            assertTrue("signing certificate is trusted chain", s.certificateChain.last().isTrusted)
            assertEquals(level, s.signatureFormat)
            // Only acceptable non-pass reason offline: revocation data is unavailable.
            val ind = reports.simpleReport.getIndication(s.id)
            println("DSS: ${s.signatureFormat} ${s.signingCertificate.commonName} -> $ind / ${reports.simpleReport.getSubIndication(s.id)} errors=${reports.simpleReport.getAdESValidationErrors(s.id).map { it.value }}")
            if (ind != Indication.TOTAL_PASSED) {
                val errors = reports.simpleReport.getAdESValidationErrors(s.id).map { it.value }
                assertEquals(Indication.INDETERMINATE, ind)
                assertTrue("only missing revocation data may fail offline: $errors",
                    errors.all { "revocation" in it || "not conclusive" in it })
            }
        }
    }

    @Test fun rsaSignatureIsPadesBaselineB() {
        val out = signer.sign(samplePdf(), SignatureRequest(0, box, reason = "Approved", location = "Madrid"), pki.signer())
        File(outDir, "rsa-b.pdf").writeBytes(out)
        assertCryptographicallyValid(validate(out), 1, SignatureLevel.PAdES_BASELINE_B)
    }

    @Test fun ecSignatureWithTimestampIsPadesBaselineT() {
        val out = signer.sign(samplePdf(), SignatureRequest(0, box), pki.signer(ec = true), pki.tsa)
        File(outDir, "ec-t.pdf").writeBytes(out)
        val reports = validate(out)
        assertCryptographicallyValid(reports, 1, SignatureLevel.PAdES_BASELINE_T)
        val ts = reports.diagnosticData.signatures[0].timestampList
        assertEquals(1, ts.size)
        assertTrue(ts[0].isMessageImprintDataIntact && ts[0].isSignatureValid)
    }

    @Test fun secondSignatureKeepsFirstValid() {
        val once = signer.sign(samplePdf(), SignatureRequest(0, box), pki.signer("Alice"), pki.tsa)
        val twice = signer.sign(once, SignatureRequest(1, PdfRect(50f, 50f, 180f, 60f)), pki.signer("Bob"), pki.tsa)
        File(outDir, "two-signatures.pdf").writeBytes(twice)
        assertTrue("incremental update keeps original bytes", twice.copyOfRange(0, once.size).contentEquals(once))
        assertCryptographicallyValid(validate(twice), 2, SignatureLevel.PAdES_BASELINE_T)
    }

    @Test fun rotatedPageGetsVisibleWidget() {
        val out = signer.sign(samplePdf(rotateSecond = true), SignatureRequest(1, box), pki.signer())
        File(outDir, "rotated.pdf").writeBytes(out)
        PDDocument.load(out).use { doc ->
            val widget = doc.getPage(1).annotations.single()
            assertEquals(box.x, widget.rectangle.lowerLeftX, 0.01f)
            assertEquals(box.width, widget.rectangle.width, 0.01f)
            assertTrue(widget.appearance.normalAppearance.appearanceStream != null)
        }
        assertCryptographicallyValid(validate(out), 1, SignatureLevel.PAdES_BASELINE_B)
    }

    @Test fun translatedStampsSign() {
        for ((tag, label) in listOf("es" to "Firmado digitalmente", "gl" to "Asinado dixitalmente")) {
            val req = SignatureRequest(0, box, reason = "Aprobado", location = "A Coruña", stampLabel = label, locale = java.util.Locale.forLanguageTag(tag))
            val out = signer.sign(samplePdf(), req, pki.signer())
            File(outDir, "stamp-$tag.pdf").writeBytes(out)
            assertCryptographicallyValid(validate(out), 1, SignatureLevel.PAdES_BASELINE_B)
        }
    }

    @Test fun placementOnRotatedPagesUsesDisplayCoordinates() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val pdf = PDDocument().use { doc ->
                doc.addPage(PDPage(PDRectangle.A4).apply { this.rotation = rotation })
                ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
            }
            val geometry = PageGeometry.readAll(pdf).single()
            // Bottom-right corner as the user sees it, custom green accent.
            val rect = geometry.toPdfRect(0.55f, 0.85f, 0.4f, 0.1f)
            val out = signer.sign(pdf, SignatureRequest(0, rect, accentColor = 0x059669), pki.signer())
            File(outDir, "placed-rot$rotation.pdf").writeBytes(out)
            PDDocument.load(out).use { doc ->
                val r = doc.getPage(0).annotations.single().rectangle
                assertEquals(rect.x, r.lowerLeftX, 0.01f); assertEquals(rect.y, r.lowerLeftY, 0.01f)
            }
        }
    }

    @Test fun longTermValidationIsPadesBaselineLta() {
        Thread.sleep(1100) // CRLs have one-second resolution; keep them clearly after the timestamp
        val out = signer.sign(samplePdf(), SignatureRequest(0, box), pki.signer(), pki.tsa, revocationSource = pki.revocation)
        File(outDir, "ltv-lta.pdf").writeBytes(out)
        val reports = validate(out)
        val s = reports.diagnosticData.signatures.single()
        println("DSS LTV: ${s.signatureFormat} -> ${reports.simpleReport.getIndication(s.id)} / ${reports.simpleReport.getSubIndication(s.id)} errors=${reports.simpleReport.getAdESValidationErrors(s.id).map { it.value }}")
        assertEquals(SignatureLevel.PAdES_BASELINE_LTA, s.signatureFormat)
        assertTrue(s.isSignatureIntact && s.isSignatureValid)
        // With revocation data embedded, offline validation now fully passes.
        assertEquals(Indication.TOTAL_PASSED, reports.simpleReport.getIndication(s.id))
        assertTrue(pki.crlRequests > 0)
    }

    @Test fun ltvOnSecondSignatureKeepsBothValid() {
        val once = signer.sign(samplePdf(), SignatureRequest(0, box), pki.signer("Alice"), pki.tsa, revocationSource = pki.revocation)
        Thread.sleep(1100)
        val twice = signer.sign(once, SignatureRequest(1, box), pki.signer("Bob"), pki.tsa, revocationSource = pki.revocation)
        File(outDir, "ltv-two.pdf").writeBytes(twice)
        val reports = validate(twice)
        val sigs = reports.diagnosticData.signatures
        assertEquals(2, sigs.size)
        sigs.forEach {
            println("DSS LTV2: ${it.signingCertificate.commonName} ${it.signatureFormat} -> ${reports.simpleReport.getIndication(it.id)} ${reports.simpleReport.getAdESValidationErrors(it.id).map { e -> e.value }}")
            assertTrue(it.isSignatureIntact && it.isSignatureValid)
            assertEquals(SignatureLevel.PAdES_BASELINE_LTA, it.signatureFormat)
        }
    }

    @Test fun crlUrlIsReadFromCertificate() {
        assertEquals(listOf(CRL_URL), HttpRevocationSource.crlUrls(pki.signer().signerCertificate))
    }

    @Test fun badPageIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            signer.sign(samplePdf(pages = 1), SignatureRequest(3, box), pki.signer())
        }
    }
}

/** Our LTV output, read back by the app's own verifier (offline, trust = test root). */
class LtvRoundTripTest {
    @org.junit.Test fun ownVerifierSeesLongTermValidation() {
        val pki = TestPki()
        val font = File("src/main/assets/fonts")
        val signer = PdfSigner(SignatureFonts({ File(font, "Inter-Regular.ttf").inputStream() }, { File(font, "Inter-SemiBold.ttf").inputStream() }))
        val pdf = PDDocument().use { d -> d.addPage(PDPage(PDRectangle.A4)); ByteArrayOutputStream().also { d.save(it) }.toByteArray() }
        Thread.sleep(1100)
        val out = signer.sign(pdf, SignatureRequest(0, PdfRect(50f, 50f, 200f, 70f)), pki.signer(), pki.tsa, revocationSource = pki.revocation)
        val report = app.pdfsigner.core.verify.SignatureVerifier(
            listOf(app.pdfsigner.core.verify.TrustAnchor(pki.root, app.pdfsigner.core.verify.TrustSource.USER)),
        ).verify(out)
        report.signatures.forEach { println("VERIFIER: ${it.kind} ${it.signerName} ${it.status} ltv=${it.revocation} findings=${it.findings}") }
        assertEquals(app.pdfsigner.core.verify.VerificationStatus.VALID, report.overall)
        assertTrue(report.signatures.size == 2) // signature + document timestamp
        assertTrue(report.signatures.all { it.revocation.isLtv })
    }
}
