package app.pdfsigner.core

import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.ByteArrayOutputStream

/**
 * Signatures are appended as incremental updates, which only work on a structurally sound file.
 * PdfBox happily opens damaged files by rebuilding their cross-reference table, but Acrobat
 * repairs them its own way, and the offsets of our update (xref, ByteRange) then no longer match:
 * Acrobat reports every signature as "errors in the formatting or information contained in this
 * signature". Seen in the wild with web exports (dompdf) served with bytes before "%PDF-" and the
 * end of the file cut off, so there is no startxref/%%EOF.
 *
 * [prepareForSigning] rewrites such files once, cleanly, before the first signature. Files that
 * already carry signatures are never rewritten, because that would break them.
 *
 * The iOS core (PDFStructure.swift) applies the same checks.
 */
object PdfStructure {

    fun prepareForSigning(pdf: ByteArray): ByteArray {
        if (isSound(pdf) || hasSignatures(pdf)) return pdf
        return PDDocument.load(pdf).use { doc ->
            ByteArrayOutputStream(pdf.size + 1024).also { doc.save(it) }.toByteArray()
        }
    }

    /**
     * True when the header is at byte 0 and the trailing `startxref … %%EOF` points at a
     * cross-reference section whose entries point at the objects they name, following /Prev.
     */
    fun isSound(pdf: ByteArray): Boolean {
        val text = String(pdf, Charsets.ISO_8859_1)
        if (!text.startsWith("%PDF-")) return false
        val tail = text.substring(maxOf(0, text.length - 1024))
        val m = Regex("startxref\\s+(\\d+)\\s+%%EOF\\s*$").find(tail) ?: return false
        var offset: Int? = m.groupValues[1].toIntOrNull() ?: return false
        val seen = HashSet<Int>()
        while (offset != null) {
            if (offset <= 0 || offset >= text.length || !seen.add(offset)) return false
            offset = when {
                text.startsWith("xref", offset) -> checkXrefTable(text, offset) ?: return false
                isObjectAt(text, offset, null) -> prevOfXrefStream(text, offset)
                else -> return false
            }.takeIf { it != NO_PREV }
        }
        return true
    }

    private const val NO_PREV = -1

    /** Checks a classic table; returns its /Prev (or [NO_PREV]), or null when an entry is wrong. */
    private fun checkXrefTable(text: String, offset: Int): Int? {
        val trailerAt = text.indexOf("trailer", offset)
        if (trailerAt < 0) return null
        val tokens = text.substring(offset + 4, trailerAt).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        var i = 0
        while (i < tokens.size) {
            val start = tokens[i].toIntOrNull() ?: return null
            val count = tokens.getOrNull(i + 1)?.toIntOrNull() ?: return null
            i += 2
            for (n in 0 until count) {
                val off = tokens.getOrNull(i)?.toIntOrNull() ?: return null
                val type = tokens.getOrNull(i + 2) ?: return null
                i += 3
                if (type == "n" && !isObjectAt(text, off, start + n)) return null
            }
        }
        val dictEnd = text.indexOf("startxref", trailerAt).takeIf { it > 0 } ?: text.length
        return prevIn(text.substring(trailerAt, dictEnd))
    }

    private fun prevOfXrefStream(text: String, offset: Int): Int {
        val end = text.indexOf("stream", offset).takeIf { it > 0 } ?: return NO_PREV
        return prevIn(text.substring(offset, end))
    }

    private fun prevIn(dict: String): Int =
        Regex("/Prev\\s+(\\d+)").find(dict)?.groupValues?.get(1)?.toIntOrNull() ?: NO_PREV

    private fun isObjectAt(text: String, offset: Int, number: Int?): Boolean {
        if (offset < 0 || offset >= text.length) return false
        val m = Regex("^(\\d+)\\s+\\d+\\s+obj").find(text.substring(offset, minOf(text.length, offset + 32))) ?: return false
        return number == null || m.groupValues[1].toInt() == number
    }

    private fun hasSignatures(pdf: ByteArray): Boolean = String(pdf, Charsets.ISO_8859_1).contains("/ByteRange")
}
