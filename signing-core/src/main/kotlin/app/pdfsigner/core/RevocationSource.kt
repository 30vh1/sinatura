package app.pdfsigner.core

import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.x509.AccessDescription
import org.bouncycastle.asn1.x509.AuthorityInformationAccess
import org.bouncycastle.asn1.x509.CRLDistPoint
import org.bouncycastle.asn1.x509.DistributionPointName
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.bouncycastle.cert.ocsp.CertificateID
import org.bouncycastle.cert.ocsp.OCSPReqBuilder
import org.bouncycastle.cert.ocsp.OCSPResp
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.cert.X509Certificate

/** Supplies revocation evidence for a certificate, as DER bytes, or null if none is available. */
interface RevocationSource {
    /** A full DER-encoded OCSPResponse for [cert], issued by [issuer]'s responder. */
    fun ocsp(cert: X509Certificate, issuer: X509Certificate): ByteArray?

    /** A DER-encoded CRL covering [cert]. */
    fun crl(cert: X509Certificate): ByteArray?
}

/**
 * Fetches OCSP responses and CRLs from the URLs inside the certificates (Authority Information
 * Access and CRL Distribution Points). Responses are signed by the CA, so plain HTTP is fine and is
 * what most CAs publish. Only certificate serial numbers / issuer hashes are sent, never documents.
 */
class HttpRevocationSource(private val timeoutMillis: Int = 15_000) : RevocationSource {

    override fun ocsp(cert: X509Certificate, issuer: X509Certificate): ByteArray? {
        val url = ocspUrls(cert).firstOrNull() ?: return null
        val digest = JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1)
        val id = CertificateID(digest, JcaX509CertificateHolder(issuer), cert.serialNumber)
        val request = OCSPReqBuilder().addRequest(id).build().encoded
        val body = runCatching { post(url, "application/ocsp-request", request) }.getOrNull() ?: return null
        val resp = runCatching { OCSPResp(body) }.getOrNull() ?: return null
        return if (resp.status == OCSPResp.SUCCESSFUL) body else null
    }

    override fun crl(cert: X509Certificate): ByteArray? =
        crlUrls(cert).firstNotNullOfOrNull { runCatching { get(it) }.getOrNull() }

    private fun post(url: String, type: String, body: ByteArray): ByteArray {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = timeoutMillis; readTimeout = timeoutMillis
            setRequestProperty("Content-Type", type)
        }
        try {
            c.outputStream.use { it.write(body) }
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    private fun get(url: String): ByteArray {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMillis; readTimeout = timeoutMillis
        }
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    companion object {
        private fun extension(cert: X509Certificate, oid: String): ASN1Primitive? =
            cert.getExtensionValue(oid)?.let { ASN1Primitive.fromByteArray(ASN1OctetString.getInstance(it).octets) }

        fun ocspUrls(cert: X509Certificate): List<String> {
            val aia = extension(cert, Extension.authorityInfoAccess.id) ?: return emptyList()
            return AuthorityInformationAccess.getInstance(aia).accessDescriptions
                .filter { it.accessMethod == AccessDescription.id_ad_ocsp }
                .mapNotNull { uri(it.accessLocation) }
        }

        fun crlUrls(cert: X509Certificate): List<String> {
            val cdp = extension(cert, Extension.cRLDistributionPoints.id) ?: return emptyList()
            return CRLDistPoint.getInstance(cdp).distributionPoints.flatMap { dp ->
                val name = dp.distributionPoint
                if (name?.type == DistributionPointName.FULL_NAME) {
                    org.bouncycastle.asn1.x509.GeneralNames.getInstance(name.name).names.mapNotNull { uri(it) }
                } else emptyList()
            }.filter { it.startsWith("http") }
        }

        private fun uri(name: GeneralName): String? =
            if (name.tagNo == GeneralName.uniformResourceIdentifier) name.name.toString() else null
    }
}
