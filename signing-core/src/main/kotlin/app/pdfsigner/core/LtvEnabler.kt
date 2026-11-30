package app.pdfsigner.core

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.ocsp.BasicOCSPResp
import org.bouncycastle.cert.ocsp.OCSPResp
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.tsp.TimeStampToken
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.cert.X509Certificate

/**
 * Long-term validation (PAdES B-LT and B-LTA):
 * 1. [addValidationData] gathers every certificate used by the document's signatures and their
 *    timestamps, fetches OCSP responses or CRLs for them and stores everything in the document
 *    security store (/DSS) as an incremental update;
 * 2. [addDocumentTimestamp] seals the whole file, DSS included, with an RFC 3161 document timestamp.
 * Earlier signatures stay intact because both steps only append to the file.
 */
class LtvEnabler(private val revocation: RevocationSource) {

    /** Result of [addValidationData]: the new file, and certificates for which no revocation data was found. */
    class Result(val pdf: ByteArray, val missingRevocation: List<X509Certificate>)

    fun addValidationData(pdf: ByteArray): Result = PDDocument.load(pdf).use { doc ->
        val pool = LinkedHashMap<String, X509Certificate>()
        fun add(c: X509Certificate) { pool.putIfAbsent(fingerprint(c.encoded), c) }

        for (sig in doc.signatureDictionaries) {
            val contents = runCatching { sig.getContents(pdf) }.getOrNull() ?: continue
            val cms = runCatching { parseCms(contents) }.getOrNull() ?: continue
            certificatesOf(cms).forEach(::add)
            if (sig.subFilter == "ETSI.RFC3161") continue
            for (signer in cms.signerInfos.signers) {
                val attr = signer.unsignedAttributes?.get(PKCSObjectIdentifiers.id_aa_signatureTimeStampToken) ?: continue
                runCatching {
                    val token = TimeStampToken(CMSSignedData(attr.attrValues.getObjectAt(0).toASN1Primitive().encoded))
                    certificatesOf(token.toCMSSignedData()).forEach(::add)
                }
            }
        }

        val ocsps = mutableListOf<ByteArray>()
        val crls = mutableListOf<ByteArray>()
        val missing = mutableListOf<X509Certificate>()
        // Certificates added while processing (e.g. OCSP responder certificates) are handled too.
        val queue = ArrayDeque(pool.values)
        val done = HashSet<String>()
        while (queue.isNotEmpty()) {
            val cert = queue.removeFirst()
            if (!done.add(fingerprint(cert.encoded))) continue
            if (isSelfSigned(cert)) continue // roots are trusted directly, no revocation needed
            val issuer = pool.values.firstOrNull { it.subjectX500Principal == cert.issuerX500Principal && runCatching { cert.verify(it.publicKey) }.isSuccess }
            val ocsp = issuer?.let { runCatching { revocation.ocsp(cert, it) }.getOrNull() }
            if (ocsp != null) {
                ocsps += ocsp
                runCatching {
                    (OCSPResp(ocsp).responseObject as? BasicOCSPResp)?.certs?.forEach { h ->
                        val c = toX509(h); if (pool.putIfAbsent(fingerprint(c.encoded), c) == null) queue.add(c)
                    }
                }
                continue
            }
            val crl = runCatching { revocation.crl(cert) }.getOrNull()
            if (crl != null) crls += crl else missing += cert
        }

        val catalog = doc.documentCatalog.cosObject
        val dssName = COSName.getPDFName("DSS")
        val dss = catalog.getDictionaryObject(dssName) as? COSDictionary ?: COSDictionary().also { catalog.setItem(dssName, it) }
        fun appendStreams(key: String, items: Collection<ByteArray>) {
            if (items.isEmpty()) return
            val name = COSName.getPDFName(key)
            val array = dss.getDictionaryObject(name) as? COSArray ?: COSArray().also { dss.setItem(name, it) }
            val existing = (0 until array.size()).mapNotNull { i ->
                (array.getObject(i) as? COSStream)?.let { s -> s.createRawInputStream().use { fingerprint(it.readBytes()) } }
            }.toMutableSet()
            for (bytes in items) {
                if (!existing.add(fingerprint(bytes))) continue
                val stream = doc.document.createCOSStream()
                stream.createOutputStream().use { it.write(bytes) }
                stream.isNeedToBeUpdated = true
                array.add(stream)
            }
            array.isNeedToBeUpdated = true
        }
        appendStreams("Certs", pool.values.map { it.encoded })
        appendStreams("OCSPs", ocsps)
        appendStreams("CRLs", crls)
        dss.isNeedToBeUpdated = true
        catalog.isNeedToBeUpdated = true

        val out = ByteArrayOutputStream(pdf.size + 32 * 1024)
        doc.saveIncremental(out)
        Result(out.toByteArray(), missing)
    }

    /** Adds an invisible document timestamp (ETSI.RFC3161) covering the whole file. */
    fun addDocumentTimestamp(pdf: ByteArray, tsa: TimestampSource): ByteArray = PDDocument.load(pdf).use { doc ->
        val sig = PDSignature().apply {
            setType(COSName.getPDFName("DocTimeStamp"))
            setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
            setSubFilter(COSName.getPDFName("ETSI.RFC3161"))
        }
        val out = ByteArrayOutputStream(pdf.size + 32 * 1024)
        SignatureOptions().use { options ->
            options.preferredSignatureSize = 24_576
            doc.addSignature(sig, options)
            val external = doc.saveIncrementalForExternalSigning(out)
            val imprint = MessageDigest.getInstance("SHA-256").digest(external.content.readBytes())
            external.setSignature(tsa.timestamp(imprint).encoded)
        }
        out.toByteArray()
    }

    /** /Contents is zero-padded to its reserved size; read just the first DER object. */
    private fun parseCms(contents: ByteArray): CMSSignedData =
        CMSSignedData(org.bouncycastle.asn1.cms.ContentInfo.getInstance(org.bouncycastle.asn1.ASN1InputStream(contents).use { it.readObject() }))

    private fun certificatesOf(cms: CMSSignedData): List<X509Certificate> =
        cms.certificates.getMatches(null).mapNotNull { runCatching { toX509(it as X509CertificateHolder) }.getOrNull() }

    private fun toX509(h: X509CertificateHolder): X509Certificate = JcaX509CertificateConverter().getCertificate(h)

    private fun isSelfSigned(c: X509Certificate) =
        c.subjectX500Principal == c.issuerX500Principal && runCatching { c.verify(c.publicKey) }.isSuccess

    private fun fingerprint(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
