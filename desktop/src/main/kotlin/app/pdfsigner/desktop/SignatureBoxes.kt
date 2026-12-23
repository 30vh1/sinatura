package app.pdfsigner.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import app.pdfsigner.BoxPlacement
import app.pdfsigner.core.PageGeometry
import app.pdfsigner.core.PdfRect
import org.apache.pdfbox.Loader
import kotlin.math.abs

/** Where a signature shows: its page, and its area as fractions of the page as displayed. */
data class SignatureBox(val page: Int, val area: Rect)

object SignatureBoxes {
    /** The visible signatures in a PDF, by the name of their form field. */
    fun read(pdf: ByteArray): Map<String, SignatureBox> {
        val pages = PageGeometry.readAll(pdf)
        return Loader.loadPDF(pdf).use { doc ->
            doc.signatureFields.mapNotNull { field ->
                val widget = field.widgets.firstOrNull() ?: return@mapNotNull null
                val page = widget.page?.let(doc.pages::indexOf)?.takeIf { it in pages.indices } ?: return@mapNotNull null
                val r = widget.rectangle?.takeIf { it.width > 1 && it.height > 1 } ?: return@mapNotNull null
                field.fullyQualifiedName to SignatureBox(page, pages[page].toDisplay(PdfRect(r.lowerLeftX, r.lowerLeftY, r.width, r.height)))
            }.toMap()
        }
    }

    /** The reverse of [PageGeometry.toPdfRect]. */
    internal fun PageGeometry.toDisplay(r: PdfRect): Rect {
        val left = r.x - cropX; val right = cropX + cropWidth - r.x - r.width
        val bottom = r.y - cropY; val top = cropY + cropHeight - r.y - r.height
        val (x, y) = when (rotation) { 90 -> bottom to left; 180 -> right to bottom; 270 -> top to right; else -> left to top }
        val (w, h) = if (rotation == 90 || rotation == 270) r.height to r.width else r.width to r.height
        return Rect(Offset(x / displayWidth, y / displayHeight), Size(w / displayWidth, h / displayHeight))
    }

    /** Moves [box] to the nearest place, first in its own column, where it covers none of [taken]. Stays put if there is none. */
    fun avoid(box: BoxPlacement, taken: List<Rect>) {
        fun free(x: Float, y: Float) = Rect(Offset(x, y), Size(box.width, box.height)).inflate(0.008f).let { r -> taken.none(r::overlaps) }
        if (free(box.left, box.top)) return
        val start = box.top
        val rows = (3..97).map { it / 100f }.filter { it + box.height <= 0.97f }.sortedBy { abs(it - start) }
        for (x in listOf(box.left, 1f - box.left - box.width, (1f - box.width) / 2)) {
            val y = rows.firstOrNull { free(x, it) } ?: continue
            box.left = x; box.top = y
            return
        }
    }
}
