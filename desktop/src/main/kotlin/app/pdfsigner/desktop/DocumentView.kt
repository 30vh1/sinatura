package app.pdfsigner.desktop

import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/** Displayed size of a page in points. */
data class PageSize(val width: Float, val height: Float)

enum class ZoomMode { FIT_PAGE, FIT_WIDTH, CUSTOM }

/**
 * Scroll and zoom of the open document: all pages in one column, centred. Positions are in view
 * pixels; a zoom of 1 is 100%, the page at its printed size on a 96 dpi screen.
 */
@Stable
class DocumentView(val pages: List<PageSize>) {
    private var width by mutableFloatStateOf(800f)
    private var height by mutableFloatStateOf(600f)
    private var density by mutableFloatStateOf(1f)
    private var customZoom by mutableFloatStateOf(1f)
    private var rawX by mutableFloatStateOf(0f)
    private var rawY by mutableFloatStateOf(0f)
    /** A page the user asked for, which may be too near the end to be scrolled to the middle. */
    private var requestedPage by mutableStateOf<Int?>(0)

    var mode by mutableStateOf(ZoomMode.FIT_PAGE)
        private set

    private val maxPageWidth = pages.maxOf { it.width }
    private val maxPageHeight = pages.maxOf { it.height }
    /** Height in points of all the pages before each one, and of all of them at the end. */
    private val heightBefore = pages.runningFold(0f) { sum, page -> sum + page.height }

    private val gap get() = 16f * density
    private val pixelsPerPoint get() = density * 96f / 72f

    val zoom: Float
        get() {
            val fitWidth = (width - 2 * gap) / (maxPageWidth * pixelsPerPoint)
            val fitHeight = (height - 2 * gap) / (maxPageHeight * pixelsPerPoint)
            return when (mode) {
                ZoomMode.FIT_PAGE -> minOf(fitWidth, fitHeight)
                ZoomMode.FIT_WIDTH -> fitWidth
                ZoomMode.CUSTOM -> customZoom
            }.coerceIn(MIN_ZOOM, MAX_ZOOM)
        }

    private val scale get() = zoom * pixelsPerPoint
    val viewportWidth get() = width
    val viewportHeight get() = height
    val contentWidth get() = maxOf(width, maxPageWidth * scale + 2 * gap)
    val contentHeight get() = maxOf(height, heightBefore.last() * scale + (pages.size + 1) * gap)
    val scrollX get() = rawX.coerceIn(0f, contentWidth - width)
    val scrollY get() = rawY.coerceIn(0f, contentHeight - height)

    /** Where a page is in the viewport. */
    fun pageRect(index: Int): Rect {
        val w = pages[index].width * scale
        val h = pages[index].height * scale
        // Short documents sit in the middle instead of hugging the top.
        val spare = (height - (heightBefore.last() * scale + (pages.size + 1) * gap)).coerceAtLeast(0f) / 2
        val left = (contentWidth - w) / 2 - scrollX
        val top = spare + gap + heightBefore[index] * scale + index * gap - scrollY
        return Rect(left, top, left + w, top + h)
    }

    val visiblePages: IntRange
        get() {
            val first = pages.indices.firstOrNull { pageRect(it).bottom > 0f } ?: pages.lastIndex
            var last = first
            while (last < pages.lastIndex && pageRect(last + 1).top < height) last++
            return first..last
        }

    /** The page the user is looking at. */
    val currentPage: Int get() = requestedPage ?: pageNear(height / 2)

    private fun pageNear(y: Float): Int = visiblePages.minBy {
        val r = pageRect(it)
        if (y in r.top..r.bottom) 0f else minOf(abs(y - r.top), abs(y - r.bottom))
    }

    fun resize(width: Float, height: Float, density: Float) {
        if (width <= 0 || height <= 0) return
        if (width == this.width && height == this.height && density == this.density) return
        goal?.let { stopMotion(); moveTo(it) }
        keeping(this.width / 2, this.height / 2, width / 2, height / 2) {
            this.width = width; this.height = height; this.density = density
        }
    }

    fun scrollBy(dx: Float, dy: Float) = scrollTo(scrollX + dx, scrollY + dy)

    fun scrollTo(x: Float, y: Float) {
        val oldX = scrollX; val oldY = scrollY
        rawX = x.coerceIn(0f, contentWidth - width)
        rawY = y.coerceIn(0f, contentHeight - height)
        if (rawX != oldX || rawY != oldY) requestedPage = null
    }

    fun goTo(page: Int) {
        if (page !in pages.indices) return
        rawY = (scrollY + pageRect(page).top - gap).coerceIn(0f, contentHeight - height)
        requestedPage = page
    }

    /** Zooms to [zoom], keeping the point at [x], [y] in place. */
    fun zoomTo(zoom: Float, x: Float = width / 2, y: Float = height / 2) = keeping(x, y, x, y) {
        customZoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        mode = ZoomMode.CUSTOM
    }

    fun zoomIn() = smoothly { zoomTo(STEPS.firstOrNull { it > zoom * 1.01f } ?: MAX_ZOOM) }
    fun zoomOut() = smoothly { zoomTo(STEPS.lastOrNull { it < zoom * 0.99f } ?: MIN_ZOOM) }

    /** Where the mouse is, while it is over the document. */
    var pointer: Offset? = null

    /** Two fingers moved apart ([amount] > 0) or together: zooms at the pointer, directly under the fingers. */
    fun pinch(amount: Float) {
        stopMotion()
        val at = pointer ?: Offset(width / 2, height / 2)
        zoomTo(zoom * (1 + amount).coerceIn(0.5f, 2f), at.x, at.y)
    }

    /** Scrolls to an area of a page (fractions of it), unless it is in view already. */
    fun reveal(page: Int, area: Rect) {
        fun centre() = pageRect(page).let { Offset(it.left + area.center.x * it.width, it.top + area.center.y * it.height) }
        val margin = height * 0.08f
        fun inView() = centre().let { it.y in margin..height - margin && it.x in 0f..width }
        if (inView()) return
        goTo(page)
        if (!inView()) centre().let { scrollBy(it.x - width / 2, it.y - height / 2) }
    }

    // ------------------------------------------------------------ motion

    private class Position(val x: Float, val y: Float, val zoom: Float, val mode: ZoomMode, val page: Int?)

    /** Runs an animation, stopping the one before. Without it (no window yet), changes are immediate. */
    var animator: ((suspend () -> Unit) -> Unit)? = null
    /** Where the running animation ends. */
    private var goal: Position? = null

    private fun position() = Position(scrollX, scrollY, zoom, mode, requestedPage)

    private fun moveTo(p: Position) {
        mode = p.mode; customZoom = p.zoom
        rawX = p.x; rawY = p.y; requestedPage = p.page
    }

    /** Applies [change] (a scroll, zoom or jump) as a short glide. Changes made on the way add up. */
    fun smoothly(millis: Int = 200, change: () -> Unit) {
        val run = animator ?: return change()
        val from = position()
        goal?.let(::moveTo)
        change()
        val to = position()
        val page = currentPage
        val end = pageRect(page)
        moveTo(from)
        val start = pageRect(page)
        if (start == end) { stopMotion(); moveTo(to); return }
        goal = to
        run {
            animate(0f, 1f, animationSpec = tween(millis, easing = EaseOutCubic)) { t, _ ->
                mode = ZoomMode.CUSTOM
                customZoom = from.zoom + (to.zoom - from.zoom) * t
                rawX = 0f; rawY = 0f
                val now = pageRect(page)
                rawX = now.left - (start.left + (end.left - start.left) * t)
                rawY = now.top - (start.top + (end.top - start.top) * t)
                requestedPage = to.page
            }
            moveTo(to); goal = null
        }
    }

    /** The user took over: leave the document where it is now. */
    fun stopMotion() {
        if (goal == null) return
        goal = null
        animator?.invoke {}
    }

    fun fit(mode: ZoomMode) {
        val page = currentPage
        keeping(width / 2, height / 2, width / 2, height / 2) { this.mode = mode }
        if (mode == ZoomMode.FIT_PAGE) goTo(page)
    }

    /** The page at a point of the viewport. */
    fun pageAt(x: Float, y: Float): Int? = visiblePages.firstOrNull { pageRect(it).contains(Offset(x, y)) }

    /** Runs [change] and scrolls so that what was at [x], [y] is then at [newX], [newY]. */
    private fun keeping(x: Float, y: Float, newX: Float, newY: Float, change: () -> Unit) {
        val page = pageNear(y)
        val before = pageRect(page)
        val fx = (x - before.left) / before.width
        val fy = (y - before.top) / before.height
        change()
        val after = pageRect(page)
        val dx = after.left + fx * after.width - newX
        val dy = after.top + fy * after.height - newY
        rawX = (scrollX + dx).coerceIn(0f, contentWidth - width)
        rawY = (scrollY + dy).coerceIn(0f, contentHeight - height)
    }

    companion object {
        const val MIN_ZOOM = 0.1f
        const val MAX_ZOOM = 5f
        val STEPS = listOf(0.1f, 0.25f, 0.33f, 0.5f, 0.67f, 0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f, 5f)
    }
}
