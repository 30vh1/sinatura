package app.pdfsigner.core

import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Locale

/** A rectangle in PDF user space: origin at the bottom-left of the page, units are points (1/72 inch). */
data class PdfRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    init {
        require(width > 0f && height > 0f) { "Signature box must have a positive size" }
    }
}

/** Where and how the visible signature is drawn, plus the metadata stored in the signature dictionary. */
data class SignatureRequest(
    /** Zero-based page index. */
    val pageIndex: Int,
    /** Box on the page, in PDF user space of the unrotated page. */
    val rect: PdfRect,
    val reason: String? = null,
    val location: String? = null,
    val contactInfo: String? = null,
    /** Heading drawn on the stamp, already translated (e.g. "FIRMADO DIGITALMENTE"). */
    val stampLabel: String = "DIGITALLY SIGNED",
    /** Language used to format the date on the stamp. */
    val locale: Locale = Locale.US,
    /** Accent colour of the stamp (label and badge) as 0xRRGGBB; alpha is ignored. */
    val accentColor: Int = DEFAULT_ACCENT,
    /** Draw the round badge with the tick. */
    val showBadge: Boolean = true,
    /** Colour of the line around the stamp as 0xRRGGBB, or null for none. */
    val outlineColor: Int? = DEFAULT_OUTLINE,
) {
    companion object {
        const val DEFAULT_ACCENT: Int = 0x2563EB
        const val DEFAULT_OUTLINE: Int = 0xD5DDE8
    }
}

/**
 * The key and certificate chain used to sign. On Android these come from KeyChain; the private key
 * may live in hardware and never leave it, so we only ever use it through java.security.Signature.
 */
class SigningIdentity(
    val privateKey: PrivateKey,
    /** Signer certificate first, then its issuers. */
    val certificateChain: List<X509Certificate>,
) {
    init {
        require(certificateChain.isNotEmpty()) { "Certificate chain is empty" }
    }

    val signerCertificate: X509Certificate get() = certificateChain.first()
}
