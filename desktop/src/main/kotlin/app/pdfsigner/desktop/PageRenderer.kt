package app.pdfsigner.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import java.io.Closeable

/** Renders PDF pages to bitmaps with Apache PDFBox. */
class PageRenderer(pdf: ByteArray) : Closeable {
    private val doc = Loader.loadPDF(pdf)
    private val renderer = PDFRenderer(doc).apply { isSubsamplingAllowed = true }

    val pageCount: Int get() = doc.numberOfPages

    @Synchronized
    fun render(index: Int, widthPx: Int): ImageBitmap {
        val page = doc.getPage(index)
        val sideways = page.rotation % 180 != 0
        val widthPt = if (sideways) page.cropBox.height else page.cropBox.width
        return renderer.renderImage(index, widthPx / widthPt, ImageType.RGB).toComposeImageBitmap()
    }

    @Synchronized
    override fun close() = doc.close()
}
