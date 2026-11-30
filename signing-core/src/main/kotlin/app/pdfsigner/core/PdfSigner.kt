package app.pdfsigner.core

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Adds a visible PAdES signature to a PDF as an incremental update, so any signatures already
 * in the file stay valid.
 *
 * @param fontProvider opens a TrueType font used to draw the signature box (embedded as a subset).
 */
class PdfSigner(private val fontProvider: () -> InputStream) {

    fun sign(
        pdf: ByteArray,
        request: SignatureRequest,
        identity: SigningIdentity,
        timestampSource: TimestampSource? = null,
        signingTime: Calendar = Calendar.getInstance(),
    ): ByteArray {
        // Fail early on unsupported keys, before touching the document.
        CmsSigner.signatureAlgorithm(identity)

        val out = ByteArrayOutputStream(pdf.size + 64 * 1024)
        PDDocument.load(pdf).use { doc ->
            require(request.pageIndex in 0 until doc.numberOfPages) {
                "Page ${request.pageIndex + 1} does not exist (document has ${doc.numberOfPages} pages)"
            }
            checkCertificationAllowsSigning(doc)

            val signerName = commonName(identity)
            val signature = PDSignature().apply {
                setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
                setSubFilter(SUBFILTER_ETSI_CADES_DETACHED)
                name = signerName
                request.reason?.let { reason = it }
                request.location?.let { location = it }
                request.contactInfo?.let { contactInfo = it }
                signDate = signingTime
            }

            val appearance = buildAppearanceTemplate(doc.getPage(request.pageIndex), request, signerName, signingTime)
            SignatureOptions().use { options ->
                options.setVisualSignature(ByteArrayInputStream(appearance))
                options.page = request.pageIndex
                options.preferredSignatureSize = reservedSignatureSize(identity, timestampSource != null)
                doc.addSignature(signature, options)

                val external = doc.saveIncrementalForExternalSigning(out)
                val cms = CmsSigner(identity, timestampSource).sign(external.content.readBytes())
                external.setSignature(cms)
            }
        }
        return out.toByteArray()
    }

    /** Builds a one-page template PDF whose signature widget carries our appearance stream. */
    private fun buildAppearanceTemplate(
        target: PDPage,
        request: SignatureRequest,
        signerName: String,
        signingTime: Calendar,
    ): ByteArray = PDDocument().use { doc ->
        val page = PDPage(target.mediaBox)
        doc.addPage(page)
        val acroForm = PDAcroForm(doc)
        doc.documentCatalog.acroForm = acroForm
        val field = PDSignatureField(acroForm)
        val widget = field.widgets[0]
        acroForm.isSignaturesExist = true
        acroForm.isAppendOnly = true
        acroForm.cosObject.isDirect = true
        acroForm.fields.add(field)

        val r = request.rect
        widget.rectangle = PDRectangle(r.x, r.y, r.width, r.height)

        val form = PDFormXObject(PDStream(doc))
        form.resources = PDResources()
        form.formType = 1
        // Draw upright relative to how the page is displayed, even on rotated pages.
        val rotation = ((target.rotation % 360) + 360) % 360
        val (boxW, boxH) = if (rotation == 90 || rotation == 270) r.height to r.width else r.width to r.height
        form.bBox = PDRectangle(boxW, boxH)
        val matrix = when (rotation) {
            90 -> floatArrayOf(0f, 1f, -1f, 0f, r.width, 0f)
            180 -> floatArrayOf(-1f, 0f, 0f, -1f, r.width, r.height)
            270 -> floatArrayOf(0f, -1f, 1f, 0f, 0f, r.height)
            else -> null
        }
        matrix?.let { m -> form.cosObject.setItem(COSName.MATRIX, COSArray().apply { m.forEach { add(COSFloat(it)) } }) }

        val appearance = PDAppearanceDictionary()
        appearance.cosObject.isDirect = true
        val stream = PDAppearanceStream(form.cosObject)
        appearance.setNormalAppearance(stream)
        widget.appearance = appearance

        val font = fontProvider().use { PDType0Font.load(doc, it, true) }
        val lines = buildList {
            add(sanitize(font, "Digitally signed by"))
            add(sanitize(font, signerName))
            add(sanitize(font, "Date: " + DATE_FORMAT.format(signingTime.time)))
            request.reason?.takeIf { it.isNotBlank() }?.let { add(sanitize(font, "Reason: $it")) }
            request.location?.takeIf { it.isNotBlank() }?.let { add(sanitize(font, "Location: $it")) }
        }
        PDPageContentStream(doc, stream).use { cs -> drawBox(cs, font, lines, boxW, boxH) }

        ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
    }

    private fun drawBox(cs: PDPageContentStream, font: PDFont, lines: List<String>, w: Float, h: Float) {
        val border = 1f
        cs.setNonStrokingColor(0.95f, 0.97f, 1f)
        cs.addRect(0f, 0f, w, h)
        cs.fill()
        cs.setStrokingColor(0.15f, 0.3f, 0.6f)
        cs.setLineWidth(border)
        cs.addRect(border / 2, border / 2, w - border, h - border)
        cs.stroke()

        val padding = minOf(w, h) * 0.06f + 2f
        val availW = w - 2 * padding
        val availH = h - 2 * padding
        val lineSpacing = 1.2f
        val widest = lines.maxOf { font.getStringWidth(it) / 1000f }.coerceAtLeast(0.001f)
        val fontSize = minOf(availW / widest, availH / (lines.size * lineSpacing), 14f).coerceAtLeast(1f)
        val leading = fontSize * lineSpacing

        cs.setNonStrokingColor(0.1f, 0.1f, 0.1f)
        cs.beginText()
        cs.setFont(font, fontSize)
        cs.setLeading(leading)
        val textHeight = leading * lines.size
        cs.newLineAtOffset(padding, padding + (availH + textHeight) / 2 - fontSize)
        lines.forEach { cs.showText(it); cs.newLine() }
        cs.endText()
    }

    /** Replaces characters the embedded font cannot draw, so exotic names never break signing. */
    private fun sanitize(font: PDFont, text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val s = String(Character.toChars(cp))
            append(
                try {
                    font.encode(s); s
                } catch (e: Exception) {
                    "?"
                },
            )
            i += Character.charCount(cp)
        }
    }

    /** A document certified with "no changes allowed" (DocMDP P=1) must not get new signatures. */
    private fun checkCertificationAllowsSigning(doc: PDDocument) {
        val perms = doc.documentCatalog.cosObject.getCOSDictionary(COSName.PERMS) ?: return
        val docMdp = perms.getCOSDictionary(COSName.DOCMDP) ?: return
        val refs = docMdp.getCOSArray(COSName.REFERENCE) ?: return
        for (i in 0 until refs.size()) {
            val ref = refs.getObject(i) as? com.tom_roush.pdfbox.cos.COSDictionary ?: continue
            if (ref.getCOSName(COSName.TRANSFORM_METHOD) == COSName.DOCMDP) {
                val p = ref.getCOSDictionary(COSName.TRANSFORM_PARAMS)?.getInt(COSName.P, 2) ?: 2
                if (p == 1) throw DocumentLockedException()
            }
        }
    }

    private fun reservedSignatureSize(identity: SigningIdentity, withTimestamp: Boolean): Int =
        8192 + identity.certificateChain.sumOf { it.encoded.size } + if (withTimestamp) 24_576 else 0

    companion object {
        private val SUBFILTER_ETSI_CADES_DETACHED: COSName = COSName.getPDFName("ETSI.CAdES.detached")
        private val DATE_FORMAT get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)

        fun commonName(identity: SigningIdentity): String {
            val name = X500Name.getInstance(identity.signerCertificate.subjectX500Principal.encoded)
            val cn = name.getRDNs(BCStyle.CN).firstOrNull()?.first?.value
            return cn?.let { IETFUtils.valueToString(it) } ?: name.toString()
        }
    }
}

class DocumentLockedException : Exception("This document is certified and does not allow further signatures")
