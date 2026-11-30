package app.pdfsigner.core.verify

import java.security.cert.X509Certificate
import java.util.Date

/** Headline state shown to the user for one signature (and for the whole document). */
enum class VerificationStatus {
    /** Intact, signer certificate chains to a trusted root, nothing disqualifying found. */
    VALID,
    /** Intact, but trust could not be established (unknown root, expired without timestamp, unsupported format…). */
    UNKNOWN,
    /** Broken: the signed bytes changed, the signature value is wrong, the certificate was revoked, or forbidden changes were made. */
    INVALID,
}

/** Why a signature is not plain VALID, or something worth telling the user. Mapped to text by the app. */
enum class Finding(val severity: VerificationStatus?) {
    // Integrity
    DOCUMENT_ALTERED(VerificationStatus.INVALID),
    SIGNATURE_VALUE_INVALID(VerificationStatus.INVALID),
    MALFORMED(VerificationStatus.INVALID),
    UNSUPPORTED_FORMAT(VerificationStatus.UNKNOWN),

    // Certificate
    CERTIFICATE_REVOKED(VerificationStatus.INVALID),
    CHAIN_INCOMPLETE(VerificationStatus.UNKNOWN),
    ROOT_NOT_TRUSTED(VerificationStatus.UNKNOWN),
    CERTIFICATE_EXPIRED(VerificationStatus.UNKNOWN),
    CERTIFICATE_NOT_YET_VALID(VerificationStatus.INVALID),

    // Timestamp
    TIMESTAMP_INVALID(VerificationStatus.INVALID),
    TIMESTAMP_NOT_TRUSTED(null),

    // Later revisions
    CHANGED_AFTER_SIGNING(VerificationStatus.INVALID),
    FORM_OR_ANNOTATIONS_CHANGED(null),
    CERTIFICATION_VIOLATED(VerificationStatus.INVALID),

    // Informative
    REVOCATION_NOT_CHECKED(null),
    CERTIFICATE_REVOKED_AFTER_SIGNING(null),
}

enum class SignatureKind {
    /** An approval or certification signature made with a person's/organisation's certificate. */
    SIGNATURE,
    /** An RFC 3161 document timestamp (PAdES-LTA); it proves the document existed at a time, it names no signer. */
    DOCUMENT_TIMESTAMP,
}

/** Where a trust anchor came from on the device. */
enum class TrustSource { SYSTEM, USER }

class TrustAnchor(val certificate: X509Certificate, val source: TrustSource)

enum class Integrity {
    /** The signed byte ranges hash to the value in the signature and the signature value checks out. */
    INTACT,
    /** The bytes covered by the signature were changed. */
    ALTERED,
    /** The digest matches but the cryptographic signature does not verify with the signer's key. */
    BAD_SIGNATURE,
    /** The signature container could not be parsed. */
    MALFORMED,
    /** A legacy or unknown signature format we do not check. */
    UNSUPPORTED,
}

enum class ChainStatus {
    /** Chains to a root in the device trust store (system or user-installed). */
    TRUSTED,
    /** Complete chain up to a self-signed root that is not in the trust store. */
    UNTRUSTED_ROOT,
    /** Could not find the issuer of some certificate in the chain. */
    INCOMPLETE,
}

enum class RevocationStatus { GOOD, REVOKED, NOT_CHECKED }

enum class RevocationSource { OCSP, CRL }

/** Changes made in revisions saved after this signature, from least to most worrying. */
enum class LaterChanges {
    NONE,
    /** Only further signatures, document timestamps or validation data (DSS) were added. Normal. */
    SIGNATURES_ONLY,
    /** Form fields were filled or annotations/comments were added or edited. */
    FORM_FILL_OR_ANNOTATIONS,
    /** Pages or their content were changed, added or removed. */
    CONTENT,
}

data class CertificateSummary(
    val commonName: String,
    val organization: String?,
    val issuerCommonName: String,
    val serialNumberHex: String,
    val notBefore: Date,
    val notAfter: Date,
    /** Set when this certificate is a root/anchor taken from the device trust store. */
    val trustSource: TrustSource?,
    val certificate: X509Certificate,
)

data class TimestampResult(
    val time: Date,
    val authority: String,
    /** The token's signature verifies and its message imprint matches what it claims to cover. */
    val valid: Boolean,
    /** The timestamp authority's certificate chains to the device trust store. */
    val trusted: Boolean,
)

data class RevocationResult(
    /** Status of the signer certificate according to revocation data embedded in the PDF. */
    val status: RevocationStatus,
    val source: RevocationSource?,
    val revokedAt: Date?,
    /** When the revocation data used was produced (OCSP producedAt / CRL thisUpdate). */
    val checkedAt: Date?,
    /** The PDF carries a DSS dictionary (validation data added for long-term validation). */
    val hasDss: Boolean,
    val embeddedCrls: Int,
    val embeddedOcspResponses: Int,
    /**
     * Long-term validation material is present: a trusted timestamp plus revocation data for every
     * certificate in the chain below the root.
     */
    val isLtv: Boolean,
)

data class SignatureVerification(
    val fieldName: String,
    val kind: SignatureKind,
    /** This is a certification (DocMDP) signature, i.e. the author certified the document. */
    val isCertification: Boolean,
    val subFilter: String?,
    /** Signer's common name, or the TSA name for document timestamps. */
    val signerName: String,
    val chain: List<CertificateSummary>,
    /** Time written by the signer's device (not proof by itself). */
    val claimedSigningTime: Date?,
    val reason: String?,
    val location: String?,
    /** Zero-based page of the visible signature, or null when it is invisible. */
    val pageIndex: Int?,
    val integrity: Integrity,
    val chainStatus: ChainStatus?,
    val timestamp: TimestampResult?,
    val revocation: RevocationResult,
    /** The signature covers the whole file as it is now (no later revisions). */
    val coversWholeDocument: Boolean,
    val laterChanges: LaterChanges,
    /** Revision number (1 = first) that this signature closes, out of [totalRevisions]. */
    val revision: Int,
    val totalRevisions: Int,
    val findings: List<Finding>,
) {
    val status: VerificationStatus = statusOf(findings)

    /** The best proven signing time: the timestamp when valid, else the claimed time. */
    val signingTime: Date? get() = timestamp?.takeIf { it.valid }?.time ?: claimedSigningTime

    val signerCertificate: CertificateSummary? get() = chain.firstOrNull()
}

data class VerificationReport(
    val signatures: List<SignatureVerification>,
    /** The file could not be read as a PDF at all. */
    val unreadable: Boolean = false,
) {
    val hasSignatures: Boolean get() = signatures.isNotEmpty()

    /** Worst status among all signatures; null when there are none. */
    val overall: VerificationStatus?
        get() = signatures.map { it.status }.maxByOrNull { it.ordinal }
}

internal fun statusOf(findings: List<Finding>): VerificationStatus =
    findings.mapNotNull { it.severity }.maxByOrNull { it.ordinal } ?: VerificationStatus.VALID
