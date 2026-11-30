package app.pdfsigner.core.verify

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import java.security.MessageDigest

/**
 * Compares the document as it was when a signature was made (the signed revision) with the
 * document as it is now, and classifies what changed in between. Signature fields, their
 * appearances and validation data (DSS) are expected additions and count as [LaterChanges.SIGNATURES_ONLY].
 */
internal object RevisionDiff {

    fun classify(signedRevision: PDDocument, current: PDDocument): LaterChanges {
        if (signedRevision.numberOfPages != current.numberOfPages) return LaterChanges.CONTENT
        for (i in 0 until current.numberOfPages) {
            if (pageFingerprint(signedRevision.getPage(i)) != pageFingerprint(current.getPage(i))) return LaterChanges.CONTENT
        }
        val annotationsChanged = (0 until current.numberOfPages).any { i ->
            annotationFingerprints(signedRevision.getPage(i)) != annotationFingerprints(current.getPage(i))
        }
        if (annotationsChanged || formValues(signedRevision) != formValues(current)) return LaterChanges.FORM_FILL_OR_ANNOTATIONS
        return LaterChanges.SIGNATURES_ONLY
    }

    /** What the page shows by itself: geometry, content streams and resources (fonts, images…). */
    private fun pageFingerprint(page: PDPage): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("${page.mediaBox} ${page.cropBox} ${page.rotation}".toByteArray())
        runCatching { page.contents.use { md.update(it.readBytes()) } }
        page.cosObject.getDictionaryObject(COSName.RESOURCES)?.let { hashCos(it, md, HashSet()) }
        return md.digest().toHex()
    }

    /** Non-signature annotations on the page (comments, highlights, links, form widgets' geometry). */
    private fun annotationFingerprints(page: PDPage): List<String> {
        val annots = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: return emptyList()
        return (0 until annots.size()).mapNotNull { i ->
            val dict = annots.getObject(i) as? COSDictionary ?: return@mapNotNull null
            if (isSignatureWidget(dict)) return@mapNotNull null
            val md = MessageDigest.getInstance("SHA-256")
            // Skip /P (page back-reference) to avoid walking the whole page tree.
            hashCos(dict, md, HashSet(), skip = setOf(COSName.P, COSName.PARENT))
            md.digest().toHex()
        }.sorted()
    }

    /** Values of the non-signature form fields, by fully qualified name. */
    private fun formValues(doc: PDDocument): Map<String, String> {
        val form = doc.documentCatalog.acroForm ?: return emptyMap()
        return form.fieldTree.filter { it.fieldType != "Sig" }
            .associate { it.fullyQualifiedName to (runCatching { it.valueAsString }.getOrNull() ?: "") }
    }

    fun isSignatureWidget(dict: COSDictionary): Boolean {
        var d: COSDictionary? = dict
        var depth = 0
        while (d != null && depth++ < 10) {
            if (d.getCOSName(COSName.FT) == COSName.SIG) return true
            d = d.getDictionaryObject(COSName.PARENT) as? COSDictionary
        }
        return false
    }

    /** Hashes a COS object graph deterministically, following references once each. */
    private fun hashCos(obj: COSBase, md: MessageDigest, seen: MutableSet<COSBase>, skip: Set<COSName> = emptySet()) {
        val o = if (obj is COSObject) obj.`object` ?: return else obj
        when (o) {
            is COSStream -> {
                if (!seen.add(o)) return
                hashDict(o, md, seen, skip)
                runCatching { o.createRawInputStream().use { md.update(it.readBytes()) } }
            }
            is COSDictionary -> { if (seen.add(o)) hashDict(o, md, seen, skip) }
            is COSArray -> { md.update('['.code.toByte()); for (i in 0 until o.size()) hashCos(o.get(i), md, seen, skip); md.update(']'.code.toByte()) }
            else -> md.update(o.toString().toByteArray())
        }
    }

    private fun hashDict(d: COSDictionary, md: MessageDigest, seen: MutableSet<COSBase>, skip: Set<COSName>) {
        md.update('<'.code.toByte())
        for (key in d.keySet().sortedBy { it.name }) {
            if (key in skip || key == COSName.LENGTH) continue
            md.update(key.name.toByteArray())
            d.getItem(key)?.let { hashCos(it, md, seen, skip) }
        }
        md.update('>'.code.toByte())
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
