package app.pdfsigner.core

import app.pdfsigner.core.verify.ChainStatus
import app.pdfsigner.core.verify.Finding
import app.pdfsigner.core.verify.Integrity
import app.pdfsigner.core.verify.LaterChanges
import app.pdfsigner.core.verify.RevocationSource
import app.pdfsigner.core.verify.RevocationStatus
import app.pdfsigner.core.verify.SignatureKind
import app.pdfsigner.core.verify.SignatureVerification
import app.pdfsigner.core.verify.SignatureVerifier
import app.pdfsigner.core.verify.TrustAnchor
import app.pdfsigner.core.verify.TrustSource
import app.pdfsigner.core.verify.VerificationReport
import app.pdfsigner.core.verify.VerificationStatus
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import eu.europa.esig.dss.alert.SilentOnStatusAlert
import eu.europa.esig.dss.diagnostic.SignatureWrapper
import eu.europa.esig.dss.enumerations.DigestAlgorithm
import eu.europa.esig.dss.enumerations.Indication
import eu.europa.esig.dss.enumerations.SignatureLevel
import eu.europa.esig.dss.model.InMemoryDocument
import eu.europa.esig.dss.model.TimestampBinary
import eu.europa.esig.dss.model.x509.CertificateToken
import eu.europa.esig.dss.pades.PAdESSignatureParameters
import eu.europa.esig.dss.pades.signature.PAdESService
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier
import eu.europa.esig.dss.spi.x509.CommonTrustedCertificateSource
import eu.europa.esig.dss.spi.x509.revocation.crl.ExternalResourcesCRLSource
import eu.europa.esig.dss.spi.x509.revocation.ocsp.ExternalResourcesOCSPSource
import eu.europa.esig.dss.spi.x509.tsp.TSPSource
import eu.europa.esig.dss.validation.SignedDocumentValidator
import eu.europa.esig.dss.validation.reports.Reports
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.cms.SignerInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Date

/**
 * Checks [SignatureVerifier] on good and deliberately broken PDFs, and cross-checks every verdict
 * against the EU DSS reference validator.
 */
class SignatureVerifierTest {

    companion object {
        private lateinit var pki: TestPki
        private lateinit var otherPki: TestPki
        private val fontDir = File("src/main/assets/fonts")
        private val outDir = File("build/test-output/verify").apply { mkdirs() }

        @BeforeClass @JvmStatic
        fun setUp() { pki = TestPki(); otherPki = TestPki(); SignatureVerifier.DEBUG = false }
    }

    private val signer = PdfSigner(SignatureFonts({ File(fontDir, "Inter-Regular.ttf").inputStream() }, { File(fontDir, "Inter-SemiBold.ttf").inputStream() }))
    private val box = PdfRect(350f, 60f, 200f, 70f)
    private val verifier get() = SignatureVerifier(listOf(TrustAnchor(pki.root, TrustSource.USER)))

    private fun samplePdf(pages: Int = 2): ByteArray = PDDocument().use { doc ->
        repeat(pages) { doc.addPage(PDPage(PDRectangle.A4)) }
        ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
    }

    private fun sign(pdf: ByteArray = samplePdf(), id: SigningIdentity = pki.signer(), page: Int = 0, timestamp: Boolean = false) =
        signer.sign(pdf, SignatureRequest(page, if (page == 0) box else PdfRect(50f, 50f, 180f, 60f)), id, if (timestamp) pki.tsa else null)

    // ---------------------------------------------------------------- DSS helpers

    private fun dssVerifier(crl: ByteArray? = null, ocsp: ByteArray? = null) = CommonCertificateVerifier().apply {
        setTrustedCertSources(CommonTrustedCertificateSource().apply { addCertificate(CertificateToken(pki.root)) })
        aiaSource = null
        crlSource = crl?.let { ExternalResourcesCRLSource(it.inputStream()) }
        ocspSource = ocsp?.let { ExternalResourcesOCSPSource(it.inputStream()) }
        alertOnRevokedCertificate = SilentOnStatusAlert()
        alertOnMissingRevocationData = SilentOnStatusAlert()
        alertOnExpiredCertificate = SilentOnStatusAlert()
        alertOnNoRevocationAfterBestSignatureTime = SilentOnStatusAlert()
        alertOnInvalidTimestamp = SilentOnStatusAlert()
        alertOnUncoveredPOE = SilentOnStatusAlert()
    }

    private fun dssValidate(pdf: ByteArray): Reports {
        val validator = SignedDocumentValidator.fromDocument(InMemoryDocument(pdf))
        validator.setCertificateVerifier(dssVerifier())
        return validator.validateDocument()
    }

    /** Uses DSS to add validation data (LT) and optionally a document timestamp (LTA). */
    private fun dssExtend(pdf: ByteArray, level: SignatureLevel, crl: ByteArray? = null, ocsp: ByteArray? = null): ByteArray {
        val service = PAdESService(dssVerifier(crl, ocsp))
        service.setTspSource(TSPSource { _, digest -> TimestampBinary(pki.tsa.timestamp(digest).encoded) })
        val params = PAdESSignatureParameters().apply {
            signatureLevel = level
            // The in-process TSA only does SHA-256.
            signatureTimestampParameters.digestAlgorithm = DigestAlgorithm.SHA256
            archiveTimestampParameters.digestAlgorithm = DigestAlgorithm.SHA256
        }
        return service.extendDocument(InMemoryDocument(pdf), params).openStream().use { it.readBytes() }
    }

    private fun dssSignatureFor(reports: Reports, ours: SignatureVerification): SignatureWrapper =
        reports.diagnosticData.signatures.single { it.signatureFieldNames.contains(ours.fieldName) }

    /** The structural facts both validators can see must agree. */
    private fun crossCheck(report: VerificationReport, reports: Reports) {
        val ours = report.signatures.filter { it.kind == SignatureKind.SIGNATURE }
        assertEquals("signature count vs DSS", reports.diagnosticData.signatures.size, ours.size)
        for (s in ours) {
            val d = dssSignatureFor(reports, s)
            val dssIntact = d.isSignatureIntact && d.isSignatureValid
            assertEquals("${s.fieldName}: integrity vs DSS", dssIntact, s.integrity == Integrity.INTACT)
            val dssTrusted = d.certificateChain.isNotEmpty() && d.certificateChain.last().isTrusted
            assertEquals("${s.fieldName}: trust vs DSS", dssTrusted, s.chainStatus == ChainStatus.TRUSTED)
            val dssTs = d.signatureTimestamps.any { it.isMessageImprintDataIntact && it.isSignatureValid }
            assertEquals("${s.fieldName}: timestamp vs DSS", dssTs, s.timestamp?.valid == true)
            assertEquals("${s.fieldName}: signer", d.signingCertificate.commonName, s.signerName)

            val dssContentChanged = d.pdfUndefinedChanges.isNotEmpty() || d.pdfPageDifferenceConcernedPages.isNotEmpty() || d.pdfVisualDifferenceConcernedPages.isNotEmpty()
            assertEquals("${s.fieldName}: content changes vs DSS", dssContentChanged, s.laterChanges == LaterChanges.CONTENT)
            if (s.laterChanges == LaterChanges.FORM_FILL_OR_ANNOTATIONS) assertTrue("DSS sees annotation/form changes", d.pdfAnnotationChanges.isNotEmpty() || d.pdfSignatureOrFormFillChanges.isNotEmpty())

            val ind = reports.simpleReport.getIndication(d.id)
            val sub = reports.simpleReport.getSubIndication(d.id)
            println("ours=${s.status} ${s.findings} | DSS=$ind/$sub (${s.fieldName}, ${s.signerName})")
            when (s.status) {
                VerificationStatus.INVALID -> assertTrue("DSS must not pass an invalid signature", ind != Indication.TOTAL_PASSED)
                VerificationStatus.VALID -> assertTrue("DSS must not fail a valid signature: $ind/$sub", ind != Indication.TOTAL_FAILED)
                VerificationStatus.UNKNOWN -> assertTrue("DSS must not pass an unknown signature", ind != Indication.TOTAL_PASSED)
            }
        }
        val ourDocTs = report.signatures.filter { it.kind == SignatureKind.DOCUMENT_TIMESTAMP }
        val dssDocTs = reports.diagnosticData.timestampList.filter { it.type.isDocumentTimestamp }
        assertEquals("document timestamps vs DSS", dssDocTs.size, ourDocTs.size)
        ourDocTs.forEach { t -> assertTrue(dssDocTs.any { it.isMessageImprintDataIntact && it.isSignatureValid } == (t.integrity == Integrity.INTACT)) }
    }

    private fun check(name: String, pdf: ByteArray, trusted: SignatureVerifier = verifier): VerificationReport {
        File(outDir, "$name.pdf").writeBytes(pdf)
        val report = trusted.verify(pdf)
        crossCheck(report, dssValidate(pdf))
        return report
    }

    // ---------------------------------------------------------------- tests

    @Test fun unsignedPdfHasNoSignatures() {
        val r = verifier.verify(samplePdf())
        assertFalse(r.hasSignatures); assertEquals(null, r.overall); assertFalse(r.unreadable)
    }

    @Test fun garbageIsUnreadable() {
        assertTrue(verifier.verify("not a pdf".toByteArray()).unreadable)
    }

    @Test fun basicSignatureIsValid() {
        val r = check("b-valid", sign())
        val s = r.signatures.single()
        assertEquals(VerificationStatus.VALID, s.status)
        assertEquals(Integrity.INTACT, s.integrity)
        assertEquals(ChainStatus.TRUSTED, s.chainStatus)
        assertEquals("José Núñez", s.signerName)
        assertEquals(0, s.pageIndex)
        assertTrue(s.coversWholeDocument)
        assertEquals(LaterChanges.NONE, s.laterChanges)
        assertEquals(TrustSource.USER, s.chain.last().trustSource)
        assertTrue(Finding.REVOCATION_NOT_CHECKED in s.findings)
        assertFalse(s.revocation.isLtv)
    }

    @Test fun timestampedEcSignatureIsValid() {
        val s = check("t-valid", sign(id = pki.signer(ec = true), timestamp = true)).signatures.single()
        assertEquals(VerificationStatus.VALID, s.status)
        val ts = assertNotNullAnd(s.timestamp)
        assertTrue(ts.valid && ts.trusted)
        assertEquals("Test TSA", ts.authority)
    }

    @Test fun alteredDocumentIsInvalid() {
        val pdf = sign()
        pdf[10] = (pdf[10].toInt() xor 0x01).toByte() // inside the binary comment of the header: still parses
        val s = check("altered", pdf).signatures.single()
        assertEquals(Integrity.ALTERED, s.integrity)
        assertEquals(VerificationStatus.INVALID, s.status)
        assertTrue(Finding.DOCUMENT_ALTERED in s.findings)
    }

    @Test fun corruptedSignatureValueIsInvalid() {
        val pdf = corruptSignatureValue(sign())
        val s = check("bad-signature-value", pdf).signatures.single()
        assertEquals(Integrity.BAD_SIGNATURE, s.integrity)
        assertEquals(VerificationStatus.INVALID, s.status)
    }

    @Test fun unknownRootIsUnknownTrust() {
        val s = check("untrusted", sign(id = otherPki.signer("Mallory"))).signatures.single()
        assertEquals(Integrity.INTACT, s.integrity)
        assertEquals(ChainStatus.UNTRUSTED_ROOT, s.chainStatus)
        assertEquals(VerificationStatus.UNKNOWN, s.status)
        assertEquals(2, s.chain.size)
    }

    @Test fun expiredCertificateWithoutTimestampIsUnknown() {
        val s = check("expired", sign(id = pki.signer("Old Key", validFromDays = -60, validToDays = -2))).signatures.single()
        assertTrue(Finding.CERTIFICATE_EXPIRED in s.findings)
        assertEquals(VerificationStatus.UNKNOWN, s.status)
    }

    @Test fun secondSignatureOnlyAddsSignatures() {
        val once = sign(id = pki.signer("Alice"), timestamp = true)
        val twice = sign(once, pki.signer("Bob"), page = 1, timestamp = true)
        val r = check("two-signatures", twice)
        assertEquals(listOf("Alice", "Bob"), r.signatures.map { it.signerName })
        val (alice, bob) = r.signatures
        assertEquals(LaterChanges.SIGNATURES_ONLY, alice.laterChanges)
        assertFalse(alice.coversWholeDocument)
        assertEquals(2, alice.revision); assertEquals(3, alice.totalRevisions) // unsigned original, Alice, Bob
        assertEquals(LaterChanges.NONE, bob.laterChanges)
        assertEquals(VerificationStatus.VALID, r.overall)
    }

    @Test fun contentChangedAfterSigningIsInvalid() {
        val signed = sign()
        val changed = incrementalUpdate(signed) { doc ->
            val page = doc.getPage(0)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true).use { cs ->
                cs.addRect(100f, 400f, 200f, 50f); cs.fill()
            }
            page.cosObject.isNeedToBeUpdated = true
        }
        val s = check("content-changed", changed).signatures.single()
        assertEquals(Integrity.INTACT, s.integrity) // the signed revision itself is untouched…
        assertEquals(LaterChanges.CONTENT, s.laterChanges) // …but the page was changed afterwards
        assertEquals(VerificationStatus.INVALID, s.status)
    }

    @Test fun commentAddedAfterSigningIsNotedButValid() {
        val changed = incrementalUpdate(sign()) { doc ->
            val page = doc.getPage(1)
            val note = PDAnnotationText().apply { rectangle = PDRectangle(100f, 700f, 20f, 20f); contents = "Looks good" }
            page.annotations = page.annotations + note
            page.cosObject.isNeedToBeUpdated = true
            (page.cosObject.getDictionaryObject(COSName.ANNOTS) as COSArray).isNeedToBeUpdated = true
        }
        val s = check("comment-added", changed).signatures.single()
        assertEquals(LaterChanges.FORM_FILL_OR_ANNOTATIONS, s.laterChanges)
        assertTrue(Finding.FORM_OR_ANNOTATIONS_CHANGED in s.findings)
        assertEquals(VerificationStatus.VALID, s.status)
    }

    @Test fun longTermValidationWithCrl() {
        val signed = sign(timestamp = true)
        val lt = dssExtend(signed, SignatureLevel.PAdES_BASELINE_LT, crl = pki.crl())
        val r = check("lt-crl", lt)
        val s = r.signatures.single()
        assertEquals(RevocationStatus.GOOD, s.revocation.status)
        assertEquals(RevocationSource.CRL, s.revocation.source)
        assertTrue(s.revocation.hasDss)
        assertTrue(s.revocation.isLtv)
        assertEquals(LaterChanges.SIGNATURES_ONLY, s.laterChanges) // DSS revision only
        assertEquals(VerificationStatus.VALID, s.status)
        assertEquals(Indication.TOTAL_PASSED, dssValidate(lt).simpleReport.getIndication(dssValidate(lt).diagnosticData.signatures.single().id))
    }

    @Test fun longTermArchiveAddsDocumentTimestamp() {
        val lta = dssExtend(sign(timestamp = true), SignatureLevel.PAdES_BASELINE_LTA, crl = pki.crl())
        val r = check("lta", lta)
        val docTs = r.signatures.single { it.kind == SignatureKind.DOCUMENT_TIMESTAMP }
        assertEquals(Integrity.INTACT, docTs.integrity)
        assertEquals("Test TSA", docTs.signerName)
        assertTrue(docTs.coversWholeDocument)
        assertEquals(VerificationStatus.VALID, r.signatures.first { it.kind == SignatureKind.SIGNATURE }.status)
    }

    @Test fun ocspGoodIsRecognised() {
        val id = pki.signer("Olga")
        val lt = dssExtend(sign(id = id, timestamp = true), SignatureLevel.PAdES_BASELINE_LT, ocsp = pki.ocsp(id.signerCertificate))
        val s = check("lt-ocsp", lt).signatures.single()
        assertEquals(RevocationStatus.GOOD, s.revocation.status)
        assertEquals(RevocationSource.OCSP, s.revocation.source)
        assertTrue(s.revocation.embeddedOcspResponses >= 1)
    }

    @Test fun revokedBeforeSigningIsInvalid() {
        val id = pki.signer("Revoked Rita")
        val revokedAt = Date(System.currentTimeMillis() - 3_600_000)
        val lt = dssExtend(sign(id = id, timestamp = true), SignatureLevel.PAdES_BASELINE_LT, crl = pki.crl(mapOf(id.signerCertificate to revokedAt)))
        val s = check("revoked", lt).signatures.single()
        assertEquals(RevocationStatus.REVOKED, s.revocation.status)
        assertTrue(Finding.CERTIFICATE_REVOKED in s.findings)
        assertEquals(VerificationStatus.INVALID, s.status)
    }

    // ---------------------------------------------------------------- helpers

    private fun <T> assertNotNullAnd(v: T?): T { assertNotNull(v); return v!! }

    private fun incrementalUpdate(pdf: ByteArray, edit: (PDDocument) -> Unit): ByteArray =
        PDDocument.load(pdf).use { doc ->
            edit(doc)
            // Incremental saves only write objects flagged as updated, on a path from the catalog.
            doc.documentCatalog.cosObject.isNeedToBeUpdated = true
            doc.pages.cosObject.isNeedToBeUpdated = true
            // PdfBox writes the original bytes followed by the new revision.
            ByteArrayOutputStream().also { doc.saveIncremental(it) }.toByteArray()
        }

    /** Flips a bit of the RSA signature value inside /Contents, keeping every byte offset intact. */
    private fun corruptSignatureValue(pdf: ByteArray): ByteArray {
        val br = PDDocument.load(pdf).use { it.signatureDictionaries.single().byteRange }
        val hexStart = br[1] + 1
        val hexEnd = br[2] - 1
        val hex = String(pdf, hexStart, hexEnd - hexStart)
        val der = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val ci = ContentInfo.getInstance(org.bouncycastle.asn1.ASN1InputStream(der).readObject())
        val sd = SignedData.getInstance(ci.content)
        val si = SignerInfo.getInstance(sd.signerInfos.getObjectAt(0))
        val value = si.encryptedDigest.octets.clone().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x40).toByte() }
        val badSi = SignerInfo(si.sid, si.digestAlgorithm, si.authenticatedAttributes, si.digestEncryptionAlgorithm, DEROctetString(value), si.unauthenticatedAttributes)
        val badSd = SignedData(sd.digestAlgorithms, sd.encapContentInfo, sd.certificates, sd.crLs, DERSet(badSi))
        val badDer = ContentInfo(ci.contentType, badSd).getEncoded("DER")
        val newHex = badDer.joinToString("") { "%02x".format(it) }.padEnd(hex.length, '0')
        require(newHex.length == hex.length)
        return pdf.clone().also { out -> newHex.toByteArray().copyInto(out, hexStart) }
    }
}
