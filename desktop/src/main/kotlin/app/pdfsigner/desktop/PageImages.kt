package app.pdfsigner.desktop

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The document's pages as bitmaps: large ones for the pages on screen, small ones for the sidebar. */
class PageImages(private val scope: CoroutineScope) {
    private class Image(val bitmap: ImageBitmap, val width: Int, val source: PageRenderer)

    private val large = mutableStateMapOf<Int, Image>()
    private val small = mutableStateMapOf<Int, Image>()
    private var renderer: PageRenderer? = null
    private var visible = IntRange.EMPTY
    private var width = 0
    private var loadJob: Job? = null
    private var renderJob: Job? = null

    fun page(index: Int): ImageBitmap? = large[index]?.bitmap
    fun thumbnail(index: Int): ImageBitmap? = small[index]?.bitmap

    /** Switches to another PDF. With [keepOld], the old images stay until the new ones are ready. */
    fun load(pdf: ByteArray?, keepOld: Boolean) {
        loadJob?.cancel(); renderJob?.cancel()
        renderer?.let { old -> scope.launch(Dispatchers.IO) { old.close() } }
        renderer = null
        if (!keepOld) { large.clear(); small.clear(); visible = IntRange.EMPTY }
        if (pdf == null) return
        loadJob = scope.launch {
            renderer = withContext(Dispatchers.IO) { runCatching { PageRenderer(pdf) }.getOrNull() }
            render()
        }
    }

    /** Tells which pages are on screen and how many pixels wide a page is there. */
    fun show(pages: IntRange, widthPx: Int) {
        if (pages == visible && widthPx == width) return
        visible = pages
        width = widthPx
        render()
    }

    private fun render() {
        val r = renderer ?: return
        renderJob?.cancel()
        val pages = visible
        val wanted = width
        if (pages.isEmpty() || wanted <= 0) return
        renderJob = scope.launch {
            // While zooming, the pages already shown are stretched until the zoom settles.
            if (pages.all { it in large }) delay(80)
            // The next and previous pages are ready before they're needed, unless they'd be huge.
            val near = if (wanted <= MAX_NEIGHBOUR_WIDTH) listOf(pages.last + 1, pages.first - 1) else emptyList()
            val all = (pages + near).filter { it in 0 until r.pageCount }
            large.keys.filter { it !in all }.forEach(large::remove)
            for (index in all) {
                val have = large[index]
                if (have?.width == wanted && have.source === r) continue
                draw(r, index, wanted)?.let { large[index] = it }
            }
            // Thumbnails of a document that has since been signed.
            for (index in small.filterValues { it.source !== r }.keys) draw(r, index, THUMBNAIL_WIDTH)?.let { small[index] = it }
        }
    }

    /** Draws a page's thumbnail if there isn't one. */
    suspend fun loadThumbnail(index: Int) {
        while (renderer == null) delay(30)
        val r = renderer ?: return
        if (index in small || index >= r.pageCount) return
        val image = draw(r, index, THUMBNAIL_WIDTH) ?: return
        if (small.size >= MAX_THUMBNAILS) small.keys.maxByOrNull { kotlin.math.abs(it - index) }?.let(small::remove)
        small[index] = image
    }

    private suspend fun draw(r: PageRenderer, index: Int, width: Int): Image? =
        withContext(Dispatchers.IO) { runCatching { r.render(index, width) }.getOrNull() }?.let { Image(it, width, r) }

    companion object {
        /** Caps zoomed pages (about 65 MB for A4). */
        const val MAX_WIDTH = 3400
        private const val MAX_NEIGHBOUR_WIDTH = 2000
        private const val THUMBNAIL_WIDTH = 208
        private const val MAX_THUMBNAILS = 200
    }
}
