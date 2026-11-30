package app.pdfsigner.core.verify

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import java.security.cert.X509Certificate
import java.util.Date

/**
 * Builds certificate paths from a leaf up to a trust anchor. Written by hand (rather than the JDK's
 * CertPathBuilder) so it behaves the same on every Android version and keeps going when the root is
 * unknown, which lets us still show the chain to the user.
 */
internal class CertificateChains(private val anchors: List<TrustAnchor>) {

    class Path(val certificates: List<X509Certificate>, val status: ChainStatus, val anchor: TrustAnchor?)

    fun build(leaf: X509Certificate, pool: Collection<X509Certificate>): Path {
        val chain = mutableListOf(leaf)
        var current = leaf
        while (chain.size < MAX_DEPTH) {
            anchorFor(current)?.let { return Path(chain, ChainStatus.TRUSTED, it) }

            // Issued directly by an anchor?
            val anchorIssuer = anchors.firstOrNull { isIssuedBy(current, it.certificate) }
            if (anchorIssuer != null) {
                if (!sameCert(anchorIssuer.certificate, current)) chain += anchorIssuer.certificate
                return Path(chain, ChainStatus.TRUSTED, anchorIssuer)
            }
            if (isSelfSigned(current)) return Path(chain, ChainStatus.UNTRUSTED_ROOT, null)

            val issuer = pool.firstOrNull { c -> chain.none { sameCert(it, c) } && isIssuedBy(current, c) }
                ?: return Path(chain, ChainStatus.INCOMPLETE, null)
            chain += issuer
            current = issuer
        }
        return Path(chain, ChainStatus.INCOMPLETE, null)
    }

    /** The certificate itself is a trust anchor (same subject and key). */
    fun anchorFor(cert: X509Certificate): TrustAnchor? =
        anchors.firstOrNull { sameCert(it.certificate, cert) || (it.certificate.subjectX500Principal == cert.subjectX500Principal && it.certificate.publicKey == cert.publicKey) }

    companion object {
        private const val MAX_DEPTH = 12

        fun isIssuedBy(cert: X509Certificate, issuer: X509Certificate): Boolean =
            cert.issuerX500Principal == issuer.subjectX500Principal && verifies(cert, issuer)

        fun isSelfSigned(cert: X509Certificate): Boolean =
            cert.issuerX500Principal == cert.subjectX500Principal && verifies(cert, cert)

        private fun verifies(cert: X509Certificate, issuer: X509Certificate): Boolean =
            runCatching { cert.verify(issuer.publicKey, BC) }.isSuccess || runCatching { cert.verify(issuer.publicKey) }.isSuccess

        fun sameCert(a: X509Certificate, b: X509Certificate): Boolean = a == b || a.encoded.contentEquals(b.encoded)

        fun validAt(cert: X509Certificate, time: Date): Boolean = !time.before(cert.notBefore) && !time.after(cert.notAfter)

        fun commonName(principal: javax.security.auth.x500.X500Principal): String {
            val name = X500Name.getInstance(principal.encoded)
            return rdn(name, BCStyle.CN) ?: rdn(name, BCStyle.O) ?: rdn(name, BCStyle.OU) ?: name.toString()
        }

        fun organization(principal: javax.security.auth.x500.X500Principal): String? =
            rdn(X500Name.getInstance(principal.encoded), BCStyle.O)

        private fun rdn(name: X500Name, oid: org.bouncycastle.asn1.ASN1ObjectIdentifier): String? =
            name.getRDNs(oid).firstOrNull()?.first?.value?.let { IETFUtils.valueToString(it) }

        fun summary(cert: X509Certificate, anchor: TrustAnchor?) = CertificateSummary(
            commonName = commonName(cert.subjectX500Principal),
            organization = organization(cert.subjectX500Principal),
            issuerCommonName = commonName(cert.issuerX500Principal),
            serialNumberHex = cert.serialNumber.toString(16).uppercase(),
            notBefore = cert.notBefore,
            notAfter = cert.notAfter,
            trustSource = anchor?.source,
            certificate = cert,
        )
    }
}

/**
 * A private Bouncy Castle provider instance, used without registering it globally (Android ships
 * its own trimmed "BC"). It gives us every algorithm found in the wild, e.g. RSASSA-PSS or SHA-1.
 */
internal val BC = org.bouncycastle.jce.provider.BouncyCastleProvider()
