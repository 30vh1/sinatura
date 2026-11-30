package app.pdfsigner.core.verify

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.operator.DefaultDigestAlgorithmIdentifierFinder
import org.bouncycastle.tsp.TimeStampToken
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Date

/**
 * Checks every signature and document timestamp embedded in a PDF, offline:
 * - integrity: the signed byte ranges still hash to the signed digest and the signature value verifies;
 * - trust: the signer certificate chains to [trustAnchors] (on Android: system + user CA store) and
 *   was valid at the signing time (proven by a timestamp when present, otherwise now);
 * - timestamps (RFC 3161 signature and document timestamps);
 * - revocation, using only data embedded in the file (DSS dictionary / CMS), and LTV material;
 * - what was changed in revisions saved after each signature, including certification (DocMDP) limits.
 *
 * Nothing is sent over the network.
 */
class SignatureVerifier(
    private val trustAnchors: List<TrustAnchor>,
    private val now: () -> Date = { Date() },
) {
    private val chains = CertificateChains(trustAnchors)
    private val converter = JcaX509CertificateConverter().setProvider(BC)

    fun verify(pdf: ByteArray): VerificationReport {
        val doc = runCatching { PDDocument.load(pdf) }.getOrElse { return VerificationReport(emptyList(), unreadable = true) }
        return doc.use { verify(pdf, it) }
    }

    private fun verify(pdf: ByteArray, doc: PDDocument): VerificationReport {
        val dss = readDss(doc)
        val fields = doc.signatureFields.mapNotNull { f -> f.signature?.let { f to it } }
        val revisionEnds = revisionEnds(pdf)
        val certification = certificationSignature(doc)

        val results = fields.map { (field, sig) ->
            val page = field.widgets.firstOrNull()?.page?.let { p -> doc.pages.indexOf(p).takeIf { it >= 0 } }
            runCatching { verifyOne(pdf, doc, field.fullyQualifiedName, sig, page, dss, revisionEnds, certification) }
                .getOrElse { malformed(field.fullyQualifiedName, sig, page, revisionEnds) }
        }
        // Oldest first, as they were applied.
        return VerificationReport(results.sortedBy { it.revision })
    }

    // ------------------------------------------------------------------ one signature

    private fun verifyOne(
        pdf: ByteArray, doc: PDDocument, name: String, sig: PDSignature, page: Int?,
        dss: Dss, revisionEnds: List<Long>, certification: COSDictionary?,
    ): SignatureVerification {
        val byteRange = sig.byteRange
        require(byteRange.size == 4) { "Bad ByteRange" }
        val signedEnd = byteRange[2].toLong() + byteRange[3]
        require(byteRange[0] == 0 && signedEnd <= pdf.size && byteRange[1] <= byteRange[2]) { "ByteRange out of file" }
        val signedContent = sig.getSignedContent(pdf)
        val contents = sig.getContents(pdf)
        val subFilter = sig.subFilter
        val revision = revisionEnds.indexOfFirst { it >= signedEnd }.let { if (it < 0) revisionEnds.size else it + 1 }
        val covers = pdf.size - signedEnd <= TRAILING_SLACK && trailingIsWhitespace(pdf, signedEnd)

        val findings = mutableListOf<Finding>()
        val isDocTimestamp = subFilter == "ETSI.RFC3161" || sig.cosObject.getCOSName(COSName.TYPE)?.name == "DocTimeStamp"
        val isCert = certification != null && certification === sig.cosObject

        // ----- Parse and check integrity
        var integrity: Integrity
        val signerCert: X509Certificate?
        val pool = ArrayList<X509Certificate>(dss.certificates)
        var timestamp: TimestampResult? = null
        var tsToken: TimeStampToken? = null
        var cmsRevocation = RevocationData.EMPTY

        if (isDocTimestamp) {
            val token = TimeStampToken(ContentInfo.getInstance(contents.trimDer()))
            tsToken = token
            pool += certsOf(token.certificates)
            signerCert = signerOf(token.sid, pool)
            val imprintOk = imprintMatches(token, signedContent)
            val sigOk = signerCert != null && runCatching { token.validate(JcaSimpleSignerInfoVerifierBuilder().setProvider(BC).build(signerCert)); true }.getOrDefault(false)
            integrity = when { !imprintOk -> Integrity.ALTERED; !sigOk -> Integrity.BAD_SIGNATURE; else -> Integrity.INTACT }
        } else if (subFilter in CMS_SUBFILTERS) {
            val cms = CMSSignedData(contents.trimDer())
            val signer = cms.signerInfos.signers.singleOrNull() ?: error("Expected one SignerInfo")
            pool += certsOf(cms.certificates)
            signerCert = signerOf(signer.sid, pool)
            cmsRevocation = RevocationData.fromCms(cms)
            signer.signedAttributes?.get(ADBE_REVOCATION)?.attrValues?.let { values ->
                values.forEach { v -> cmsRevocation += RevocationData.fromAdobeArchival(v) }
            }

            integrity = if (subFilter == "adbe.pkcs7.sha1") {
                // Legacy: the signed data is the SHA-1 of the byte ranges, encapsulated in the CMS.
                val encapsulated = cms.signedContent?.content as? ByteArray
                val digestOk = encapsulated != null && MessageDigest.getInstance("SHA-1").digest(signedContent).contentEquals(encapsulated)
                if (!digestOk) Integrity.ALTERED else checkSignerInfo(signer, signerCert)
            } else {
                val digestOk = runCatching {
                    digestOf(signer.digestAlgorithmID, signedContent).contentEquals(messageDigestAttr(signer))
                }.onFailure { debug(it) }.getOrDefault(false)
                if (!digestOk) Integrity.ALTERED else checkSignerInfo(signer, signerCert, signedContent, contents)
            }

            // Signature timestamp (unsigned attribute)
            signer.unsignedAttributes?.get(PKCSObjectIdentifiers.id_aa_signatureTimeStampToken)?.attrValues?.firstOrNull()?.let { v ->
                val token = runCatching { TimeStampToken(ContentInfo.getInstance(v)) }.getOrNull()
                if (token != null) {
                    pool += certsOf(token.certificates)
                    timestamp = checkTimestamp(token, signer.signature, pool)
                }
            }
        } else {
            return unsupported(name, sig, page, revision, revisionEnds.size, covers)
        }

        when (integrity) {
            Integrity.ALTERED -> findings += Finding.DOCUMENT_ALTERED
            Integrity.BAD_SIGNATURE -> findings += Finding.SIGNATURE_VALUE_INVALID
            Integrity.MALFORMED -> findings += Finding.MALFORMED
            Integrity.UNSUPPORTED -> findings += Finding.UNSUPPORTED_FORMAT
            Integrity.INTACT -> {}
        }

        if (isDocTimestamp) {
            val token = tsToken!!
            val tsaChain = signerCert?.let { chains.build(it, pool) }
            timestamp = TimestampResult(token.timeStampInfo.genTime, tsaName(token, signerCert), integrity == Integrity.INTACT, tsaChain?.status == ChainStatus.TRUSTED)
        }

        // ----- Trust
        val validationTime = timestamp?.takeIf { it.valid }?.time ?: now()
        val revocation = cmsRevocation + dss.revocation
        val path = signerCert?.let { chains.build(it, pool + revocation.ocspCertificates) }
        val chainStatus = path?.status
        when (chainStatus) {
            ChainStatus.UNTRUSTED_ROOT -> findings += Finding.ROOT_NOT_TRUSTED
            ChainStatus.INCOMPLETE, null -> findings += Finding.CHAIN_INCOMPLETE
            ChainStatus.TRUSTED -> {}
        }
        path?.certificates?.forEach { c ->
            if (chains.anchorFor(c) != null) return@forEach // roots are trusted as configured
            when {
                validationTime.before(c.notBefore) -> findings += Finding.CERTIFICATE_NOT_YET_VALID
                validationTime.after(c.notAfter) -> findings += Finding.CERTIFICATE_EXPIRED
            }
        }
        if (timestamp != null && !timestamp!!.valid && !isDocTimestamp) findings += Finding.TIMESTAMP_INVALID
        if (timestamp != null && timestamp!!.valid && !timestamp!!.trusted && !isDocTimestamp) findings += Finding.TIMESTAMP_NOT_TRUSTED

        // ----- Revocation (embedded data only)
        val revocationResult = revocationOf(path, revocation, dss, timestamp, findings)

        // ----- Later revisions
        val laterChanges = if (covers) LaterChanges.NONE else classifyLater(pdf, signedEnd, doc)
        when (laterChanges) {
            LaterChanges.CONTENT -> findings += Finding.CHANGED_AFTER_SIGNING
            LaterChanges.FORM_FILL_OR_ANNOTATIONS -> findings += Finding.FORM_OR_ANNOTATIONS_CHANGED
            else -> {}
        }
        if (isCert && docMdpViolated(certification!!, laterChanges)) findings += Finding.CERTIFICATION_VIOLATED

        val chain = path?.certificates?.map { CertificateChains.summary(it, chains.anchorFor(it)) }
            ?: signerCert?.let { listOf(CertificateChains.summary(it, null)) } ?: emptyList()

        return SignatureVerification(
            fieldName = name,
            kind = if (isDocTimestamp) SignatureKind.DOCUMENT_TIMESTAMP else SignatureKind.SIGNATURE,
            isCertification = isCert,
            subFilter = subFilter,
            signerName = if (isDocTimestamp) timestamp?.authority.orEmpty() else signerCert?.let { CertificateChains.commonName(it.subjectX500Principal) } ?: sig.name.orEmpty(),
            chain = chain,
            claimedSigningTime = sig.signDate?.time,
            reason = sig.reason,
            location = sig.location,
            pageIndex = page,
            integrity = integrity,
            chainStatus = chainStatus,
            timestamp = timestamp,
            revocation = revocationResult,
            coversWholeDocument = covers,
            laterChanges = laterChanges,
            revision = revision,
            totalRevisions = revisionEnds.size,
            findings = findings.distinct(),
        )
    }

    private fun checkSignerInfo(signer: SignerInformation, cert: X509Certificate?, signedContent: ByteArray? = null, contents: ByteArray? = null): Integrity {
        cert ?: return Integrity.BAD_SIGNATURE
        val verifier = JcaSimpleSignerInfoVerifierBuilder().setProvider(BC).build(cert)
        return runCatching {
            // Re-attach the detached content so Bouncy Castle checks digest and signature together.
            val ok = if (signedContent != null && contents != null) {
                val withContent = CMSSignedData(CMSProcessableByteArray(signedContent), contents.trimDer())
                withContent.signerInfos.signers.single().verify(verifier)
            } else signer.verify(verifier)
            if (ok) Integrity.INTACT else Integrity.BAD_SIGNATURE
        }.getOrElse { e ->
            debug(e)
            // BC throws on digest mismatch too; we already checked the digest, so it is the signature.
            if (e is org.bouncycastle.cms.CMSSignerDigestMismatchException) Integrity.ALTERED else Integrity.BAD_SIGNATURE
        }
    }

    private fun messageDigestAttr(signer: SignerInformation): ByteArray =
        (signer.signedAttributes.get(PKCSObjectIdentifiers.pkcs_9_at_messageDigest).attrValues.getObjectAt(0) as org.bouncycastle.asn1.ASN1OctetString).octets

    private fun checkTimestamp(token: TimeStampToken, signatureValue: ByteArray, pool: List<X509Certificate>): TimestampResult {
        val tsaCert = signerOf(token.sid, pool)
        val imprintOk = imprintMatches(token, signatureValue)
        val sigOk = tsaCert != null && runCatching { token.validate(JcaSimpleSignerInfoVerifierBuilder().setProvider(BC).build(tsaCert)); true }.getOrDefault(false)
        val trusted = tsaCert?.let { chains.build(it, pool).status == ChainStatus.TRUSTED } ?: false
        return TimestampResult(token.timeStampInfo.genTime, tsaName(token, tsaCert), imprintOk && sigOk, trusted)
    }

    private fun imprintMatches(token: TimeStampToken, data: ByteArray): Boolean = runCatching {
        digestOf(token.timeStampInfo.hashAlgorithm, data).contentEquals(token.timeStampInfo.messageImprintDigest)
    }.onFailure { debug(it) }.getOrDefault(false)

    private fun digestOf(alg: org.bouncycastle.asn1.x509.AlgorithmIdentifier, data: ByteArray): ByteArray {
        val calc = digestProvider.get(alg)
        calc.outputStream.use { it.write(data) }
        return calc.digest
    }

    private val digestProvider = org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder().setProvider(BC).build()

    private fun debug(t: Throwable) { if (DEBUG) t.printStackTrace() }

    private fun tsaName(token: TimeStampToken, cert: X509Certificate?): String =
        cert?.let { CertificateChains.commonName(it.subjectX500Principal) }
            ?: token.timeStampInfo.tsa?.name?.toString() ?: "?"

    private fun revocationOf(
        path: CertificateChains.Path?, data: RevocationData, dss: Dss, timestamp: TimestampResult?, findings: MutableList<Finding>,
    ): RevocationResult {
        val certs = path?.certificates.orEmpty()
        val answers = certs.mapIndexedNotNull { i, c ->
            val issuer = certs.getOrNull(i + 1) ?: if (CertificateChains.isSelfSigned(c)) null else return@mapIndexedNotNull null
            if (issuer == null || chains.anchorFor(c) != null) null else c to data.statusOf(c, issuer)
        }
        val signerAnswer = answers.firstOrNull()?.second
        val provenTime = timestamp?.takeIf { it.valid }?.time
        for ((_, a) in answers) {
            if (a.status != RevocationStatus.REVOKED) continue
            // Revoked after a timestamp-proven signing time: the signature stays valid.
            if (provenTime != null && a.revokedAt != null && a.revokedAt.after(provenTime)) findings += Finding.CERTIFICATE_REVOKED_AFTER_SIGNING
            else findings += Finding.CERTIFICATE_REVOKED
        }
        val allChecked = answers.isNotEmpty() && answers.all { it.second.status != RevocationStatus.NOT_CHECKED }
        if (signerAnswer == null || signerAnswer.status == RevocationStatus.NOT_CHECKED) findings += Finding.REVOCATION_NOT_CHECKED
        return RevocationResult(
            status = signerAnswer?.status ?: RevocationStatus.NOT_CHECKED,
            source = signerAnswer?.source,
            revokedAt = signerAnswer?.revokedAt,
            checkedAt = signerAnswer?.producedAt,
            hasDss = dss.present,
            embeddedCrls = data.crls.size,
            embeddedOcspResponses = data.ocsps.size,
            isLtv = allChecked && timestamp?.valid == true && path?.status == ChainStatus.TRUSTED,
        )
    }

    private fun classifyLater(pdf: ByteArray, signedEnd: Long, current: PDDocument): LaterChanges =
        runCatching {
            PDDocument.load(pdf.copyOfRange(0, signedEnd.toInt())).use { RevisionDiff.classify(it, current) }
        }.getOrDefault(LaterChanges.CONTENT)

    /** DocMDP P: 1 = no changes, 2 = form fill + signatures, 3 = also annotations. */
    private fun docMdpViolated(sigDict: COSDictionary, changes: LaterChanges): Boolean {
        val refs = sigDict.getDictionaryObject(COSName.REFERENCE) as? COSArray
        val p = (0 until (refs?.size() ?: 0)).firstNotNullOfOrNull { i ->
            val ref = refs!!.getObject(i) as? COSDictionary
            if (ref?.getCOSName(COSName.TRANSFORM_METHOD) == COSName.DOCMDP) ref.getCOSDictionary(COSName.TRANSFORM_PARAMS)?.getInt(COSName.P, 2) ?: 2 else null
        } ?: 2
        return when (p) {
            1 -> changes != LaterChanges.NONE && changes != LaterChanges.SIGNATURES_ONLY
            2 -> changes == LaterChanges.CONTENT // annotations are not allowed either, but DSS/Adobe only warn; keep it lenient
            else -> changes == LaterChanges.CONTENT
        }
    }

    // ------------------------------------------------------------------ fallbacks

    private fun base(name: String, sig: PDSignature, page: Int?, revision: Int, total: Int, covers: Boolean, integrity: Integrity, finding: Finding) =
        SignatureVerification(
            fieldName = name, kind = SignatureKind.SIGNATURE, isCertification = false, subFilter = sig.subFilter,
            signerName = sig.name.orEmpty(), chain = emptyList(), claimedSigningTime = sig.signDate?.time,
            reason = sig.reason, location = sig.location, pageIndex = page, integrity = integrity, chainStatus = null,
            timestamp = null,
            revocation = RevocationResult(RevocationStatus.NOT_CHECKED, null, null, null, false, 0, 0, false),
            coversWholeDocument = covers, laterChanges = LaterChanges.NONE, revision = revision, totalRevisions = total,
            findings = listOf(finding),
        )

    private fun unsupported(name: String, sig: PDSignature, page: Int?, revision: Int, total: Int, covers: Boolean) =
        base(name, sig, page, revision, total, covers, Integrity.UNSUPPORTED, Finding.UNSUPPORTED_FORMAT)

    private fun malformed(name: String, sig: PDSignature, page: Int?, revisionEnds: List<Long>) =
        base(name, sig, page, revisionEnds.size, revisionEnds.size, false, Integrity.MALFORMED, Finding.MALFORMED)

    // ------------------------------------------------------------------ PDF helpers

    private class Dss(val present: Boolean, val certificates: List<X509Certificate>, val revocation: RevocationData)

    private fun readDss(doc: PDDocument): Dss {
        val dss = doc.documentCatalog.cosObject.getDictionaryObject(COSName.getPDFName("DSS")) as? COSDictionary
            ?: return Dss(false, emptyList(), RevocationData.EMPTY)
        fun streams(key: String): List<ByteArray> {
            val arr = dss.getDictionaryObject(COSName.getPDFName(key)) as? COSArray ?: return emptyList()
            return (0 until arr.size()).mapNotNull { i -> (arr.getObject(i) as? COSStream)?.let { s -> runCatching { s.createInputStream().use { it.readBytes() } }.getOrNull() } }
        }
        val certs = streams("Certs").mapNotNull { runCatching { converter.getCertificate(X509CertificateHolder(it)) }.getOrNull() }
        val crls = streams("CRLs").mapNotNull { RevocationData.crl(it) }
        val ocsps = streams("OCSPs").mapNotNull { RevocationData.ocsp(it) }
        return Dss(true, certs, RevocationData(crls, ocsps))
    }

    /** The signature dictionary referenced from /Perms /DocMDP, if the document is certified. */
    private fun certificationSignature(doc: PDDocument): COSDictionary? {
        val perms = doc.documentCatalog.cosObject.getDictionaryObject(COSName.PERMS) as? COSDictionary ?: return null
        return perms.getDictionaryObject(COSName.DOCMDP) as? COSDictionary
    }

    private fun certsOf(store: org.bouncycastle.util.Store<X509CertificateHolder>): List<X509Certificate> =
        store.getMatches(null).mapNotNull { runCatching { converter.getCertificate(it) }.getOrNull() }

    private fun signerOf(sid: org.bouncycastle.cms.SignerId, pool: List<X509Certificate>): X509Certificate? =
        pool.firstOrNull { c -> runCatching { sid.match(X509CertificateHolder(c.encoded)) }.getOrDefault(false) }

    private fun ByteArray.trimDer(): ByteArray {
        // /Contents is zero-padded; cut at the end of the outer DER element.
        return runCatching { org.bouncycastle.asn1.ASN1Primitive.fromByteArray(this).encoded }.getOrElse {
            org.bouncycastle.asn1.ASN1InputStream(this).readObject().encoded
        }
    }

    companion object {
        private val CMS_SUBFILTERS = setOf("adbe.pkcs7.detached", "ETSI.CAdES.detached", "adbe.pkcs7.sha1")
        private val ADBE_REVOCATION = ASN1ObjectIdentifier("1.2.840.113583.1.1.8")
        private const val TRAILING_SLACK = 4
        internal var DEBUG = false

        private fun trailingIsWhitespace(pdf: ByteArray, from: Long): Boolean =
            (from until pdf.size).all { pdf[it.toInt()].toInt().toChar().isWhitespace() || pdf[it.toInt()] == 0.toByte() }

        /** Byte offsets right after each %%EOF marker: the end of each saved revision. */
        internal fun revisionEnds(pdf: ByteArray): List<Long> {
            val marker = "%%EOF".toByteArray()
            val ends = mutableListOf<Long>()
            var i = 0
            while (i <= pdf.size - marker.size) {
                if (pdf[i] == marker[0] && (0 until marker.size).all { pdf[i + it] == marker[it] }) {
                    var end = i + marker.size
                    // include the end-of-line that belongs to this revision
                    if (end < pdf.size && pdf[end] == '\r'.code.toByte()) end++
                    if (end < pdf.size && pdf[end] == '\n'.code.toByte()) end++
                    ends += end.toLong()
                    i = end
                } else i++
            }
            if (ends.isEmpty() || ends.last() < pdf.size - TRAILING_SLACK) ends += pdf.size.toLong()
            return ends
        }
    }
}
