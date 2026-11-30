package app.pdfsigner

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

/**
 * Shows one page with the signature box on top. Drag the box to move it, drag the round handle
 * to resize it, or tap anywhere on the page to move the box there.
 */
@Composable
fun PlacementView(
    page: Bitmap?,
    pageAspect: Float, // displayed width / height
    placement: BoxPlacement,
    showBox: Boolean = true,
    accent: Color = Color(0xFF2F5BEA),
    modifier: Modifier = Modifier,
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
                .pointerInput(Unit) { detectTapGestures { placement.centerAt(it.x / wPx, it.y / hPx) } },
        ) {
            page?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        }

        if (!showBox) return@BoxWithConstraints
        val boxW = with(density) { (placement.width * wPx).toDp() }
        val boxH = with(density) { (placement.height * hPx).toDp() }
        Box(
            Modifier
                .offset { IntOffset((placement.left * wPx).roundToInt(), (placement.top * hPx).roundToInt()) }
                .size(boxW, boxH)
                .border(1.5.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                .pointerInput(Unit) {
                    detectDragGestures { change, drag -> change.consume(); placement.moveBy(drag.x / wPx, drag.y / hPx) }
                },
        ) {
            stamp(Modifier.fillMaxSize())
        }

        val handle = 26.dp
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
                .shadow(3.dp, CircleShape)
                .background(Color.White, CircleShape)
                .border(2.5.dp, accent, CircleShape)
                .pointerInput(Unit) {
                    detectDragGestures { change, drag -> change.consume(); placement.resizeBy(drag.x / wPx, drag.y / hPx, minW, minH) }
                },
        )
    }
}
