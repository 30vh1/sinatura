package app.pdfsigner.core.verify

import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.ASN1TaggedObject
import org.bouncycastle.asn1.ocsp.OCSPObjectIdentifiers
import org.bouncycastle.asn1.ocsp.OCSPResponse
import org.bouncycastle.asn1.x509.CertificateList
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.X509CRLHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.bouncycastle.cert.ocsp.BasicOCSPResp
import org.bouncycastle.cert.ocsp.CertificateID
import org.bouncycastle.cert.ocsp.OCSPResp
import org.bouncycastle.cert.ocsp.RevokedStatus
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import java.security.cert.X509Certificate
import java.util.Date

/** Revocation material found in the PDF (DSS dictionary) and inside the CMS signature. */
internal class RevocationData(
    val crls: List<X509CRLHolder>,
    val ocsps: List<BasicOCSPResp>,
) {
    operator fun plus(other: RevocationData) = RevocationData(crls + other.crls, ocsps + other.ocsps)

    /** Every certificate carried inside the OCSP responses (responder certs). */
    val ocspCertificates: List<X509Certificate>
        get() = ocsps.flatMap { r -> r.certs.mapNotNull { runCatching { converter.getCertificate(it) }.getOrNull() } }

    class Answer(val status: RevocationStatus, val source: RevocationSource?, val revokedAt: Date?, val producedAt: Date?)

    /** Revocation status of [cert] issued by [issuer], using only signed, matching data. OCSP wins over CRL. */
    fun statusOf(cert: X509Certificate, issuer: X509Certificate): Answer {
        ocspStatus(cert, issuer)?.let { return it }
        crlStatus(cert, issuer)?.let { return it }
        return Answer(RevocationStatus.NOT_CHECKED, null, null, null)
    }

    private fun ocspStatus(cert: X509Certificate, issuer: X509Certificate): Answer? {
        val issuerHolder = JcaX509CertificateHolder(issuer)
        for (resp in ocsps) {
            for (single in resp.responses) {
                val id = single.certID
                if (id.serialNumber != cert.serialNumber) continue
                val matches = runCatching { id.matchesIssuer(issuerHolder, digests) }.getOrDefault(false)
                if (!matches || !ocspSignedByAuthorisedResponder(resp, issuer)) continue
                // In Bouncy Castle a null status means "good"; UnknownStatus falls through to the next source.
                val s = single.certStatus
                if (s == null) return Answer(RevocationStatus.GOOD, RevocationSource.OCSP, null, resp.producedAt)
                if (s is RevokedStatus) return Answer(RevocationStatus.REVOKED, RevocationSource.OCSP, s.revocationTime, resp.producedAt)
            }
        }
        return null
    }

    private fun ocspSignedByAuthorisedResponder(resp: BasicOCSPResp, issuer: X509Certificate): Boolean {
        val candidates = listOf(issuer) + resp.certs.mapNotNull { runCatching { converter.getCertificate(it) }.getOrNull() }
        return candidates.any { responder ->
            val authorised = CertificateChains.sameCert(responder, issuer) || (
                CertificateChains.isIssuedBy(responder, issuer) &&
                    (runCatching { responder.extendedKeyUsage }.getOrNull()?.contains(KeyPurposeId.id_kp_OCSPSigning.id) == true)
                )
            authorised && runCatching { resp.isSignatureValid(JcaContentVerifierProviderBuilder().setProvider(BC).build(responder.publicKey)) }.getOrDefault(false)
        }
    }

    private fun crlStatus(cert: X509Certificate, issuer: X509Certificate): Answer? {
        val issuerName = org.bouncycastle.asn1.x500.X500Name.getInstance(issuer.subjectX500Principal.encoded)
        val usable = crls.filter { crl ->
            crl.issuer == issuerName &&
                runCatching { crl.isSignatureValid(JcaContentVerifierProviderBuilder().setProvider(BC).build(issuer.publicKey)) }.getOrDefault(false)
        }
        if (usable.isEmpty()) return null
        val newest = usable.maxBy { it.thisUpdate }
        val entry = usable.firstNotNullOfOrNull { it.getRevokedCertificate(cert.serialNumber) }
        return if (entry != null) Answer(RevocationStatus.REVOKED, RevocationSource.CRL, entry.revocationDate, newest.thisUpdate)
        else Answer(RevocationStatus.GOOD, RevocationSource.CRL, null, newest.thisUpdate)
    }

    companion object {
        val EMPTY = RevocationData(emptyList(), emptyList())
        private val converter = JcaX509CertificateConverter()
        private val digests = JcaDigestCalculatorProviderBuilder().setProvider(BC).build()

        fun crl(der: ByteArray): X509CRLHolder? = runCatching { X509CRLHolder(der) }.getOrNull()

        /** Accepts either a full OCSPResponse or a bare BasicOCSPResponse. */
        fun ocsp(der: ByteArray): BasicOCSPResp? =
            runCatching { OCSPResp(der).responseObject as? BasicOCSPResp }.getOrNull()
                ?: runCatching { BasicOCSPResp(org.bouncycastle.asn1.ocsp.BasicOCSPResponse.getInstance(der)) }.getOrNull()

        /**
         * Adobe's adbe-revocationInfoArchival signed attribute:
         * RevocationInfoArchival ::= SEQUENCE { crl [0] EXPLICIT SEQUENCE OF CRLs OPTIONAL,
         *   ocsp [1] EXPLICIT SEQUENCE OF OCSPResponse OPTIONAL, otherRevInfo [2] ... OPTIONAL }
         */
        fun fromAdobeArchival(value: ASN1Encodable): RevocationData {
            val crls = mutableListOf<X509CRLHolder>()
            val ocsps = mutableListOf<BasicOCSPResp>()
            val seq = ASN1Sequence.getInstance(value)
            for (item in seq) {
                val tagged = item as? ASN1TaggedObject ?: continue
                val inner = ASN1Sequence.getInstance(tagged.explicitBaseObject)
                for (e in inner) {
                    when (tagged.tagNo) {
                        0 -> runCatching { crls += X509CRLHolder(CertificateList.getInstance(e)) }
                        1 -> runCatching { (OCSPResp(OCSPResponse.getInstance(e)).responseObject as? BasicOCSPResp)?.let { ocsps += it } }
                    }
                }
            }
            return RevocationData(crls, ocsps)
        }

        /** CMS RevocationInfoChoices: plain CRLs plus "other" entries carrying OCSP responses. */
        fun fromCms(signed: org.bouncycastle.cms.CMSSignedData): RevocationData {
            val crls = runCatching { signed.crLs.getMatches(null).filterIsInstance<X509CRLHolder>() }.getOrDefault(emptyList())
            val ocsps = listOf(OCSPObjectIdentifiers.id_pkix_ocsp_response, CMS_OCSP_RI).flatMap { oid ->
                runCatching { signed.getOtherRevocationInfo(oid).getMatches(null).mapNotNull { e -> ocsp((e as ASN1Encodable).toASN1Primitive().encoded) } }
                    .getOrDefault(emptyList())
            }
            return RevocationData(crls, ocsps)
        }

        /** id-ri-ocsp-response (RFC 5940). */
        private val CMS_OCSP_RI = org.bouncycastle.asn1.ASN1ObjectIdentifier("1.3.6.1.5.5.7.16.2")
    }
}
