package app.pdfsigner.core

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.tsp.TSPAlgorithms
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.asn1.x509.CRLReason
import org.bouncycastle.cert.X509v2CRLBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.bouncycastle.cert.ocsp.BasicOCSPRespBuilder
import org.bouncycastle.cert.ocsp.CertificateID
import org.bouncycastle.cert.ocsp.CertificateStatus
import org.bouncycastle.cert.ocsp.OCSPRespBuilder
import org.bouncycastle.cert.ocsp.RespID
import org.bouncycastle.cert.ocsp.RevokedStatus
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.concurrent.atomic.AtomicLong

/** A throwaway PKI for tests: root CA, a signer (RSA or EC) and a timestamping authority. */
const val CRL_URL = "http://crl.test.invalid/root.crl"

class TestPki {
    private val serials = AtomicLong(1000)
    private val now = System.currentTimeMillis()

    val rootKeys: KeyPair = rsa()
    val root: X509Certificate = issue("CN=Test Root CA,O=PDF Signer Tests", rootKeys, null, rootKeys, ca = true, validFromDays = -400, validToDays = 3650)

    fun signer(cn: String = "José Núñez", ec: Boolean = false, validFromDays: Int = -1, validToDays: Int = 365): SigningIdentity {
        val keys = if (ec) ec() else rsa()
        val cert = issue("CN=$cn,O=PDF Signer Tests,C=ES", keys, root, rootKeys, ca = false,
            keyUsage = KeyUsage.digitalSignature or KeyUsage.nonRepudiation, validFromDays = validFromDays, validToDays = validToDays)
        return SigningIdentity(keys.private, listOf(cert, root))
    }

    /** A CRL from the root listing [revoked] certificates with their revocation dates. */
    fun crl(revoked: Map<X509Certificate, Date> = emptyMap()): ByteArray {
        val builder = X509v2CRLBuilder(X500Name.getInstance(root.subjectX500Principal.encoded), Date(now - 60_000))
        builder.setNextUpdate(Date(now + 7 * 86_400_000L))
        revoked.forEach { (cert, at) -> builder.addCRLEntry(cert.serialNumber, at, CRLReason.keyCompromise) }
        return builder.build(JcaContentSignerBuilder("SHA256withRSA").build(rootKeys.private)).encoded
    }

    /** An OCSP response signed directly by the root (the issuer) for [cert]. */
    fun ocsp(cert: X509Certificate, revokedAt: Date? = null): ByteArray {
        val digest = JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1)
        val id = CertificateID(digest, JcaX509CertificateHolder(root), cert.serialNumber)
        val builder = BasicOCSPRespBuilder(RespID(X500Name.getInstance(root.subjectX500Principal.encoded)))
        val status = revokedAt?.let { RevokedStatus(it, CRLReason.keyCompromise) } ?: CertificateStatus.GOOD
        builder.addResponse(id, status, Date(now - 60_000), Date(now + 86_400_000L))
        val basic = builder.build(JcaContentSignerBuilder("SHA256withRSA").build(rootKeys.private), arrayOf(JcaX509CertificateHolder(root)), Date())
        return OCSPRespBuilder().build(OCSPRespBuilder.SUCCESSFUL, basic).encoded
    }

    private val tsaKeys = rsa()
    val tsaCert: X509Certificate = issue("CN=Test TSA,O=PDF Signer Tests", tsaKeys, root, rootKeys, ca = false, keyUsage = KeyUsage.digitalSignature, tsa = true)

    /** An in-process RFC 3161 TSA, so tests do not depend on the network. */
    val tsa = TimestampSource { imprint ->
        val signerInfo = JcaSimpleSignerInfoGeneratorBuilder().build("SHA256withRSA", tsaKeys.private, tsaCert)
        val sha256 = JcaDigestCalculatorProviderBuilder().build().get(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256))
        val gen = TimeStampTokenGenerator(signerInfo, sha256, ASN1ObjectIdentifier("1.2.3.4.5"))
        gen.addCertificates(JcaCertStore(listOf(tsaCert, root)))
        val req = TimeStampRequestGenerator().apply { setCertReq(true) }.generate(TSPAlgorithms.SHA256, imprint)
        gen.generate(req, BigInteger.valueOf(serials.incrementAndGet()), Date())
    }

    /** CRLs fetched by URL, as a real CA would publish them; a test can revoke serials. */
    val revokedSerials = mutableSetOf<BigInteger>()
    var crlRequests = 0
    val revocation = object : RevocationSource {
        override fun ocsp(cert: X509Certificate, issuer: X509Certificate): ByteArray? = null
        override fun crl(cert: X509Certificate): ByteArray? {
            if (HttpRevocationSource.crlUrls(cert) != listOf(CRL_URL)) return null
            crlRequests++
            val now = Date()
            val b = org.bouncycastle.cert.X509v2CRLBuilder(X500Name.getInstance(root.subjectX500Principal.encoded), now)
            b.setNextUpdate(Date(now.time + 7 * 86_400_000L))
            revokedSerials.forEach { b.addCRLEntry(it, now, org.bouncycastle.asn1.x509.CRLReason.keyCompromise) }
            return b.build(JcaContentSignerBuilder("SHA256withRSA").build(rootKeys.private)).encoded
        }
    }

    private fun issue(
        subject: String, subjectKeys: KeyPair, issuer: X509Certificate?, issuerKeys: KeyPair,
        ca: Boolean, keyUsage: Int = KeyUsage.keyCertSign or KeyUsage.cRLSign, tsa: Boolean = false,
        validFromDays: Int = -1, validToDays: Int = 365,
    ): X509Certificate {
        val issuerName = issuer?.let { X500Name.getInstance(it.subjectX500Principal.encoded) } ?: X500Name(subject)
        val builder = JcaX509v3CertificateBuilder(
            issuerName, BigInteger.valueOf(serials.incrementAndGet()),
            Date(now + validFromDays * 86_400_000L), Date(now + validToDays * 86_400_000L), X500Name(subject), subjectKeys.public,
        )
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(ca))
        builder.addExtension(Extension.keyUsage, true, KeyUsage(keyUsage))
        if (tsa) builder.addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
        if (!ca) builder.addExtension(
            Extension.cRLDistributionPoints, false,
            org.bouncycastle.asn1.x509.CRLDistPoint(arrayOf(org.bouncycastle.asn1.x509.DistributionPoint(
                org.bouncycastle.asn1.x509.DistributionPointName(org.bouncycastle.asn1.x509.GeneralNames(
                    org.bouncycastle.asn1.x509.GeneralName(org.bouncycastle.asn1.x509.GeneralName.uniformResourceIdentifier, CRL_URL))),
                null, null))),
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(issuerKeys.private)
        return JcaX509CertificateConverter().getCertificate(builder.build(signer))
    }

    private fun rsa() = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private fun ec() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
}
