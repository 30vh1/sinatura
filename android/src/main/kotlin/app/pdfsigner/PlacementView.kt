package app.pdfsigner

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.pdfsigner.ui.AppIcons
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Signature box position as fractions of the displayed page (origin top-left). */
@Stable
class BoxPlacement(left: Float, top: Float, width: Float, height: Float) {
    var left by mutableFloatStateOf(left)
    var top by mutableFloatStateOf(top)
    var width by mutableFloatStateOf(width)
    var height by mutableFloatStateOf(height)

    fun moveBy(dx: Float, dy: Float) {
        left = (left + dx).coerceIn(0f, 1f - width)
        top = (top + dy).coerceIn(0f, 1f - height)
    }

    fun resizeBy(dw: Float, dh: Float, minW: Float, minH: Float) {
        width = (width + dw).coerceIn(minW, 1f - left)
        height = (height + dh).coerceIn(minH, 1f - top)
    }

    fun centerAt(x: Float, y: Float) {
        left = (x - width / 2).coerceIn(0f, 1f - width)
        top = (y - height / 2).coerceIn(0f, 1f - height)
    }

    companion object {
        /** Default: bottom-right, about 38% of the page width with a 3.2:1 shape. */
        fun default(pageAspect: Float): BoxPlacement {
            val w = 0.38f
            val h = (w * pageAspect / 3.2f).coerceAtMost(0.3f)
            return BoxPlacement(1f - w - 0.06f, 1f - h - 0.05f, w, h)
        }
    }
}

/** Zoom and pan of the page view. Offsets are in view pixels; scale 1 shows the whole page. */
@Stable
class PageZoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var offsetX by mutableFloatStateOf(0f)
        private set
    var offsetY by mutableFloatStateOf(0f)
        private set

    val isZoomed: Boolean get() = scale > 1.01f

    /** Zooms by [factor] around [cx],[cy] (view pixels), then pans by [panX],[panY]. */
    fun transform(cx: Float, cy: Float, factor: Float, panX: Float, panY: Float, w: Float, h: Float) {
        val newScale = (scale * factor).coerceIn(MIN, MAX)
        // Keep the page point under the fingers in place.
        val px = (cx - offsetX) / scale
        val py = (cy - offsetY) / scale
        scale = newScale
        offsetX = cx - px * newScale + panX
        offsetY = cy - py * newScale + panY
        clamp(w, h)
    }

    fun reset() { scale = 1f; offsetX = 0f; offsetY = 0f }

    private fun clamp(w: Float, h: Float) {
        offsetX = offsetX.coerceIn(w * (1 - scale), 0f)
        offsetY = offsetY.coerceIn(h * (1 - scale), 0f)
    }

    companion object {
        const val MIN = 1f
        const val MAX = 5f
        const val DOUBLE_TAP = 2.5f
    }
}

/**
 * Two-finger pinch zooms and pans; one finger pans only while zoomed (so the screen still scrolls
 * at 1x). Pinches are taken in the initial pass so the stamp under a finger doesn't move with them.
 */
private fun Modifier.pinchZoom(zoom: PageZoom, size: () -> Pair<Float, Float>): Modifier = pointerInput(zoom) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var pinching = false
        while (true) {
            val initial = awaitPointerEvent(PointerEventPass.Initial)
            if (initial.changes.count { it.pressed } >= 2) {
                pinching = true
                val (w, h) = size()
                val c = initial.calculateCentroid(useCurrent = false)
                val pan = initial.calculatePan()
                if (c != Offset.Unspecified) zoom.transform(c.x, c.y, initial.calculateZoom(), pan.x, pan.y, w, h)
                initial.changes.forEach { it.consume() }
                continue
            }
            // One finger: let the stamp, handle and tap detectors go first.
            val main = awaitPointerEvent(PointerEventPass.Main)
            if (!pinching && zoom.isZoomed) {
                val change = main.changes.firstOrNull { it.pressed && !it.isConsumed }
                val d = change?.positionChange() ?: Offset.Zero
                if (change != null && d != Offset.Zero) {
                    val (w, h) = size()
                    zoom.transform(0f, 0f, 1f, d.x, d.y, w, h)
                    change.consume()
                }
            }
            if (main.changes.none { it.pressed }) break
        }
    }
}

/**
 * Shows one page with the signature box on top. Drag the box to move it, drag the round handle
 * to resize it, or tap anywhere on the page to move the box there. Pinch to zoom; double-tap
 * zooms in or back out. The box is laid out in unzoomed page fractions and the zoom is only a
 * graphics transform, so its PDF coordinates don't depend on the zoom.
 */
@Composable
fun PlacementView(
    page: Bitmap?,
    pageAspect: Float, // displayed width / height
    placement: BoxPlacement,
    showBox: Boolean = true,
    accent: Color = Color(0xFF2F5BEA),
    modifier: Modifier = Modifier,
    zoom: PageZoom = remember { PageZoom() },
    resetZoomLabel: String? = null,
    stamp: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(pageAspect)) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val minW = 0.12f
        val minH = 0.03f

        Box(
            Modifier.fillMaxSize()
                .shadow(10.dp, RoundedCornerShape(6.dp), ambientColor = Color(0x332F5BEA), spotColor = Color(0x332F5BEA))
                .background(Color.White)
                .clip(RoundedCornerShape(6.dp))
                .pinchZoom(zoom) { wPx to hPx },
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = zoom.scale; scaleY = zoom.scale
                    translationX = zoom.offsetX; translationY = zoom.offsetY
                },
            ) {
                Box(
                    Modifier.fillMaxSize().pointerInput(showBox) {
                        detectTapGestures(
                            onTap = { if (showBox) placement.centerAt(it.x / wPx, it.y / hPx) },
                            onDoubleTap = {
                                // `it` is in page coordinates; zoom around where it shows on screen.
                                if (zoom.isZoomed) zoom.reset() else {
                                    val f = PageZoom.DOUBLE_TAP / zoom.scale
                                    zoom.transform(it.x * zoom.scale + zoom.offsetX, it.y * zoom.scale + zoom.offsetY, f, 0f, 0f, wPx, hPx)
                                }
                            },
                        )
                    },
                ) {
                    page?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                }

                if (showBox) {
                    val boxW = with(density) { (placement.width * wPx).toDp() }
                    val boxH = with(density) { (placement.height * hPx).toDp() }
                    Box(
                        Modifier
                            .offset { IntOffset((placement.left * wPx).roundToInt(), (placement.top * hPx).roundToInt()) }
                            .size(boxW, boxH)
                            .border(1.5.dp / zoom.scale, accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp / zoom.scale))
                            .pointerInput(Unit) {
                                detectDragGestures { change, drag -> change.consume(); placement.moveBy(drag.x / wPx, drag.y / hPx) }
                            },
                    ) {
                        stamp(Modifier.fillMaxSize())
                    }

                    // The handle keeps its on-screen size at any zoom so it stays easy to grab.
                    val handle = 26.dp / zoom.scale
                    val handlePx = with(density) { handle.toPx() }
                    Box(
                        Modifier
                            .offset {
                                IntOffset(
                                    ((placement.left + placement.width) * wPx - handlePx / 2).roundToInt(),
                                    ((placement.top + placement.height) * hPx - handlePx / 2).roundToInt(),
                                )
                            }
                            .size(handle)
                            .shadow(3.dp / zoom.scale, CircleShape)
                            .background(Color.White, CircleShape)
                            .border(2.5.dp / zoom.scale, accent, CircleShape)
                            .pointerInput(Unit) {
                                detectDragGestures { change, drag -> change.consume(); placement.resizeBy(drag.x / wPx, drag.y / hPx, minW, minH) }
                            },
                    )
                }
            }
        }

        if (zoom.isZoomed && resetZoomLabel != null) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(8.dp).size(36.dp)
                    .shadow(3.dp, CircleShape).background(Color.White, CircleShape)
                    .clip(CircleShape).clickable(onClickLabel = resetZoomLabel) { zoom.reset() }
                    .semantics { contentDescription = resetZoomLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.ZoomOut, null, Modifier.size(20.dp), tint = accent)
            }
        }
    }
}
