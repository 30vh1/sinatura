package app.pdfsigner.core

import eu.europa.esig.dss.enumerations.Indication
import eu.europa.esig.dss.enumerations.SignatureLevel
import eu.europa.esig.dss.model.InMemoryDocument
import eu.europa.esig.dss.model.x509.CertificateToken
import eu.europa.esig.dss.spi.DSSUtils
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier
import eu.europa.esig.dss.spi.x509.CommonTrustedCertificateSource
import eu.europa.esig.dss.validation.SignedDocumentValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Validates PDFs signed by the iOS core (ios/SinaturaCore, `swift test`) with EU DSS.
 * Runs only when SINATURA_IOS_OUT points to the folder the Swift tests wrote.
 */
class IosInteropTest {
    @Test fun iosSignedPdfsPassDss() {
        val dir = System.getenv("SINATURA_IOS_OUT")?.let(::File)
        assumeTrue("SINATURA_IOS_OUT not set", dir != null && dir.isDirectory)
        val root = DSSUtils.loadCertificate(File(dir, "root.der").readBytes())
        val expected = mapOf(
            "ios-rsa-t.pdf" to listOf(SignatureLevel.PAdES_BASELINE_T),
            "ios-ec-b.pdf" to listOf(SignatureLevel.PAdES_BASELINE_B),
            "ios-rotated.pdf" to listOf(SignatureLevel.PAdES_BASELINE_B),
            "ios-two-signatures.pdf" to listOf(SignatureLevel.PAdES_BASELINE_B, SignatureLevel.PAdES_BASELINE_B),
            "ios-rsa-lta.pdf" to listOf(SignatureLevel.PAdES_BASELINE_LTA),
            "ios-damaged-lta.pdf" to listOf(SignatureLevel.PAdES_BASELINE_LTA),
            "ios-damaged-xrefstream.pdf" to listOf(SignatureLevel.PAdES_BASELINE_B),
        )
        for ((name, levels) in expected) {
            val verifier = CommonCertificateVerifier().apply {
                setTrustedCertSources(CommonTrustedCertificateSource().apply { addCertificate(root) })
                aiaSource = null; ocspSource = null; crlSource = null
            }
            val validator = SignedDocumentValidator.fromDocument(InMemoryDocument(File(dir, name).readBytes()))
            validator.setCertificateVerifier(verifier)
            val reports = validator.validateDocument()
            val sigs = reports.diagnosticData.signatures
            assertEquals(name, levels.size, sigs.size)
            sigs.forEachIndexed { i, s ->
                val ind = reports.simpleReport.getIndication(s.id)
                val errors = reports.simpleReport.getAdESValidationErrors(s.id).map { it.value }
                println("DSS iOS $name: ${s.signingCertificate.commonName} ${s.signatureFormat} -> $ind / ${reports.simpleReport.getSubIndication(s.id)} $errors")
                assertTrue("$name intact", s.isSignatureIntact)
                assertTrue("$name value", s.isSignatureValid)
                assertTrue("$name trusted chain", s.certificateChain.last().isTrusted)
                assertEquals(name, levels[i], s.signatureFormat)
                if (levels[i] == SignatureLevel.PAdES_BASELINE_LTA) {
                    assertEquals("$name LTA passes offline", Indication.TOTAL_PASSED, ind)
                } else if (ind != Indication.TOTAL_PASSED) {
                    assertEquals(Indication.INDETERMINATE, ind)
                    assertTrue("$name: only missing revocation may fail offline: $errors",
                        errors.all { "revocation" in it || "not conclusive" in it })
                }
            }
        }
    }
}
