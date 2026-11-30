package app.pdfsigner.core

import com.tom_roush.pdfbox.pdmodel.PDDocument

/**
 * Size, origin and rotation of a page, used to turn a box placed on screen (as the user sees the
 * page) into a rectangle in the page's own PDF coordinates.
 */
data class PageGeometry(
    val cropX: Float,
    val cropY: Float,
    val cropWidth: Float,
    val cropHeight: Float,
    /** Clockwise display rotation: 0, 90, 180 or 270. */
    val rotation: Int,
) {
    private val sideways get() = rotation == 90 || rotation == 270

    /** Width of the page as displayed, in points. */
    val displayWidth: Float get() = if (sideways) cropHeight else cropWidth

    /** Height of the page as displayed, in points. */
    val displayHeight: Float get() = if (sideways) cropWidth else cropHeight

    /**
     * Converts a box given as fractions of the displayed page (origin at the top-left, as on
     * screen) to a rectangle in unrotated PDF user space.
     */
    fun toPdfRect(left: Float, top: Float, width: Float, height: Float): PdfRect {
        val dx = left * displayWidth
        val dy = top * displayHeight
        val dw = width * displayWidth
        val dh = height * displayHeight
        val w = cropWidth
        val h = cropHeight
        return when (rotation) {
            90 -> PdfRect(cropX + dy, cropY + dx, dh, dw)
            180 -> PdfRect(cropX + w - dx - dw, cropY + dy, dw, dh)
            270 -> PdfRect(cropX + w - dy - dh, cropY + h - dx - dw, dh, dw)
            else -> PdfRect(cropX + dx, cropY + h - dy - dh, dw, dh)
        }
    }

    companion object {
        /** Reads the geometry of every page. */
        fun readAll(pdf: ByteArray): List<PageGeometry> = PDDocument.load(pdf).use { doc ->
            doc.pages.map { page ->
                val box = page.cropBox
                PageGeometry(box.lowerLeftX, box.lowerLeftY, box.width, box.height, ((page.rotation % 360) + 360) % 360)
            }
        }
    }
}
