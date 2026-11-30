package app.pdfsigner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File

/** Renders PDF pages to bitmaps with the platform PdfRenderer (needs a seekable file). */
class PageRenderer(context: Context, pdf: ByteArray) : Closeable {
    private val file = File.createTempFile("view", ".pdf", context.cacheDir).apply { writeBytes(pdf) }
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)

    val pageCount: Int get() = renderer.pageCount

    @Synchronized
    fun render(index: Int, widthPx: Int): Bitmap = renderer.openPage(index).use { page ->
        val heightPx = (widthPx.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
        Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888).also { bmp ->
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }

    @Synchronized
    override fun close() {
        renderer.close(); fd.close(); file.delete()
    }
}
