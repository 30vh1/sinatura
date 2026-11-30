package app.pdfsigner.core

import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.IssuerSerial
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cms.CMSAttributeTableGenerator
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.DefaultSignedAttributeTableGenerator
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.SignerInformationStore
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.ContentSigner
import org.bouncycastle.operator.DefaultSignatureAlgorithmIdentifierFinder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.Signature

/**
 * Builds a detached CAdES signature (CMS SignedData) suitable for PAdES baseline profiles:
 * - signed attributes: content-type, message-digest, signing-certificate-v2 (no signing-time,
 *   PAdES puts the claimed time in the PDF signature dictionary instead);
 * - optional RFC 3161 signature timestamp as an unsigned attribute (PAdES B-T).
 */
internal class CmsSigner(
    private val identity: SigningIdentity,
    private val timestampSource: TimestampSource?,
) {
    fun sign(content: ByteArray): ByteArray {
        val contentSigner = KeySigner(identity.privateKey, signatureAlgorithm(identity))
        val digestProvider = JcaDigestCalculatorProviderBuilder().build()

        val signedAttributes = PadesSignedAttributeGenerator(signingCertificateV2(identity))
        val signerInfoGenerator = JcaSignerInfoGeneratorBuilder(digestProvider)
            .setSignedAttributeGenerator(signedAttributes)
            .build(contentSigner, identity.signerCertificate)

        val generator = CMSSignedDataGenerator().apply {
            addSignerInfoGenerator(signerInfoGenerator)
            addCertificates(JcaCertStore(identity.certificateChain))
        }
        var signed = generator.generate(CMSProcessableByteArray(content), false)
        if (timestampSource != null) signed = addSignatureTimestamp(signed, timestampSource)
        return signed.toASN1Structure().getEncoded("DER")
    }

    private fun addSignatureTimestamp(signed: CMSSignedData, tsa: TimestampSource): CMSSignedData {
        val stamped = signed.signerInfos.signers.map { signer ->
            val imprint = MessageDigest.getInstance("SHA-256").digest(signer.signature)
            val token = tsa.timestamp(imprint)
            val tokenAttr = Attribute(
                PKCSObjectIdentifiers.id_aa_signatureTimeStampToken,
                DERSet(token.toCMSSignedData().toASN1Structure()),
            )
            val existing = signer.unsignedAttributes?.toASN1EncodableVector() ?: ASN1EncodableVector()
            existing.add(tokenAttr)
            SignerInformation.replaceUnsignedAttributes(signer, AttributeTable(existing))
        }
        return CMSSignedData.replaceSigners(signed, SignerInformationStore(stamped))
    }

    companion object {
        fun signatureAlgorithm(identity: SigningIdentity): String =
            when (val alg = identity.privateKey.algorithm.uppercase()) {
                "RSA" -> "SHA256withRSA"
                "EC", "ECDSA" -> "SHA256withECDSA"
                else -> throw UnsupportedKeyException("Unsupported key type: $alg")
            }

        private fun signingCertificateV2(identity: SigningIdentity): Attribute {
            val cert = identity.signerCertificate
            val hash = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            val issuerSerial = IssuerSerial(
                GeneralNames(GeneralName(X500Name.getInstance(cert.issuerX500Principal.encoded))),
                cert.serialNumber,
            )
            val certId = ESSCertIDv2(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256), hash, issuerSerial)
            return Attribute(
                PKCSObjectIdentifiers.id_aa_signingCertificateV2,
                DERSet(SigningCertificateV2(arrayOf(certId))),
            )
        }
    }
}

class UnsupportedKeyException(message: String) : Exception(message)

/** Adds signing-certificate-v2 and drops signing-time, which PAdES baseline forbids. */
private class PadesSignedAttributeGenerator(signingCert: Attribute) : CMSAttributeTableGenerator {
    private val delegate = DefaultSignedAttributeTableGenerator(AttributeTable(ASN1EncodableVector().apply { add(signingCert) }))

    override fun getAttributes(parameters: MutableMap<Any?, Any?>): AttributeTable =
        delegate.getAttributes(parameters).remove(CMSAttributes.signingTime)
}

/**
 * ContentSigner backed by a plain java.security.Signature, so that keys held by Android KeyChain /
 * AndroidKeyStore (which cannot be exported) are used through their own provider.
 */
private class KeySigner(
    private val key: java.security.PrivateKey,
    private val algorithm: String,
) : ContentSigner {
    private val buffer = ByteArrayOutputStream()
    override fun getAlgorithmIdentifier(): AlgorithmIdentifier =
        DefaultSignatureAlgorithmIdentifierFinder().find(algorithm)

    override fun getOutputStream(): OutputStream = buffer

    override fun getSignature(): ByteArray =
        Signature.getInstance(algorithm).run {
            initSign(key)
            update(buffer.toByteArray())
            sign()
        }
}
