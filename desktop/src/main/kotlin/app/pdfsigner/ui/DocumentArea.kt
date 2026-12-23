package app.pdfsigner.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.pdfsigner.AccentColors
import app.pdfsigner.BoxPlacement
import app.pdfsigner.R
import app.pdfsigner.StampPreview
import app.pdfsigner.desktop.AppController
import app.pdfsigner.desktop.DocumentView
import app.pdfsigner.desktop.PageImages
import app.pdfsigner.desktop.SignatureBox
import app.pdfsigner.platform.Os
import app.pdfsigner.platform.stringResource
import java.awt.Cursor
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** All pages in one scrolling column. Ctrl/⌘ + wheel zooms at the pointer. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DocumentArea(state: SignerUiState, view: DocumentView, app: AppController, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    DisposableEffect(view) {
        var running: Job? = null
        view.animator = { block -> running?.cancel(); running = scope.launch { block() } }
        onDispose { view.animator = null }
    }
    val placing = !state.signed && !state.showVerification
    val canPlace by rememberUpdatedState(placing && !state.busy)
    val drag = remember(view) { StampDrag() }
    val mac = Os.current == Os.MAC
    // How far one step of the wheel goes. Trackpads on macOS send many small steps, already smooth.
    val step = with(density) { (if (mac) 10.dp else 72.dp).toPx() }
    Box(
        modifier.background(c.surfaceDim).clipToBounds()
            .onSizeChanged { view.resize(it.width.toFloat(), it.height.toFloat(), density.density) }
            .onPointerEvent(PointerEventType.Scroll, PointerEventPass.Initial) { event ->
                val change = event.changes.first()
                val delta = change.scrollDelta
                val zooming = event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed
                val move = {
                    if (zooming) view.zoomTo(view.zoom * 1.12f.pow(-delta.y), change.position.x, change.position.y)
                    else view.scrollBy(delta.x * step, delta.y * step)
                }
                if (!zooming) app.stampSelected = false
                if (mac) { view.stopMotion(); move() } else view.smoothly(140, move)
                change.consume()
            }
            .onPointerEvent(PointerEventType.Move, PointerEventPass.Initial) { view.pointer = it.changes.first().position }
            .onPointerEvent(PointerEventType.Exit, PointerEventPass.Initial) { view.pointer = null }
            .pointerInput(view) { dragStamp(view, app, drag) { canPlace } },
    ) {
        val pages = view.visiblePages
        // Drawing at twice the size on ordinary screens keeps small text and thin lines readable.
        val sharpness = if (density.density < 1.5f) 2f else 1f
        val width = (view.pageRect(pages.first).width * sharpness).roundToInt().coerceAtMost(PageImages.MAX_WIDTH)
        LaunchedEffect(view, pages, width) { app.images.show(pages, width) }
        for (index in pages) key(index) { Page(index, view, app) }

        if (state.showVerification) app.signatureBoxes.forEachIndexed { i, box -> if (box != null && box.page in pages) SignatureOutline(box, view.pageRect(box.page), i, app) }
        val placement = state.placement
        if (placing && placement != null && app.stampPage in pages) {
            Guides(view.pageRect(app.stampPage), drag)
            StampBox(state, placement, view.pageRect(app.stampPage), view.pages[app.stampPage].width, drag, selected = app.stampSelected || app.showPlaceHint, app)
        }
        AnimatedVisibility(placing && app.showPlaceHint && !state.busy, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut() + slideOutVertically { -it / 2 }) {
            Text(
                stringResource(R.string.place_here_hint), style = MaterialTheme.typography.bodyMedium, color = c.inverseOnSurface,
                modifier = Modifier.padding(top = 14.dp).background(c.inverseSurface.copy(alpha = 0.92f), CircleShape).padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }

        val bar = LocalScrollbarStyle.current.copy(
            thickness = 7.dp, shape = CircleShape, unhoverColor = c.onSurface.copy(alpha = 0.16f), hoverColor = c.onSurface.copy(alpha = 0.38f),
        )
        VerticalScrollbar(remember(view) { ViewScroll(view, vertical = true) }, Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(3.dp), style = bar)
        if (view.contentWidth > view.viewportWidth + 1) {
            HorizontalScrollbar(remember(view) { ViewScroll(view, vertical = false) }, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(3.dp).padding(end = 10.dp), style = bar)
        }
    }
}

private class ViewScroll(private val view: DocumentView, private val vertical: Boolean) : ScrollbarAdapter {
    override val scrollOffset get() = (if (vertical) view.scrollY else view.scrollX).toDouble()
    override val contentSize get() = (if (vertical) view.contentHeight else view.contentWidth).toDouble()
    override val viewportSize get() = (if (vertical) view.viewportHeight else view.viewportWidth).toDouble()
    override suspend fun scrollTo(scrollOffset: Double) =
        if (vertical) view.scrollTo(view.scrollX, scrollOffset.toFloat()) else view.scrollTo(scrollOffset.toFloat(), view.scrollY)
}

@Composable
private fun Page(index: Int, view: DocumentView, app: AppController) {
    val rect = view.pageRect(index)
    val (w, h) = with(LocalDensity.current) { rect.width.toDp() to rect.height.toDp() }
    val image = app.images.page(index)
    val shown by animateFloatAsState(if (image != null) 1f else 0f, tween(180))
    Box(
        Modifier.offset { view.pageRect(index).let { IntOffset(it.left.roundToInt(), it.top.roundToInt()) } }
            .wrapContentSize(Alignment.TopStart, unbounded = true).size(w, h)
            .shadow(6.dp, RoundedCornerShape(3.dp), ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f)).background(Color.White),
    ) { image?.let { Image(it, null, Modifier.fillMaxSize(), alpha = shown, contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium) } }
}

// ---------------------------------------------------------------- Placing the signature

private const val MIN_WIDTH = 0.12f
private const val MIN_HEIGHT = 0.03f
/** How far from a corner, in dp, the pointer can be to grab it. */
private const val GRIP = 9
/** How close, in dp, the signature has to be to a guide to stick to it. */
private const val SNAP = 5
/** Distance from the top or bottom, in dp, where dragging scrolls the document. */
private const val EDGE = 40

/** What is being dragged, and the guides it is lined up with (fractions of the page). */
@Stable
internal class StampDrag {
    var active by mutableStateOf(false)
    var guideX by mutableStateOf<Float?>(null)
    var guideY by mutableStateOf<Float?>(null)
}

/**
 * Dragging the signature moves it, also to other pages; dragging a corner resizes it. A click only
 * selects it, or deselects it when made elsewhere: it never moves by accident. This listens on the whole document rather than on the box, which moves meanwhile.
 */
private suspend fun PointerInputScope.dragStamp(view: DocumentView, app: AppController, drag: StampDrag, enabled: () -> Boolean) = awaitEachGesture {
    val down = awaitFirstDown()
    if (!enabled()) return@awaitEachGesture
    val start = down.position
    val box = app.state.placement
    val page = view.pageRect(app.stampPage)
    val rect = box?.let { Rect(Offset(page.left + it.left * page.width, page.top + it.top * page.height), Size(it.width * page.width, it.height * page.height)) }
    if (box == null || rect == null || !rect.inflate(GRIP * density).contains(start)) {
        app.stampSelected = false
        return@awaitEachGesture
    }
    down.consume()
    app.stampSelected = true
    view.stopMotion()
    val nearLeft = abs(start.x - rect.left) <= GRIP * density; val nearRight = abs(start.x - rect.right) <= GRIP * density
    val nearTop = abs(start.y - rect.top) <= GRIP * density; val nearBottom = abs(start.y - rect.bottom) <= GRIP * density
    val corner = (nearLeft || nearRight) && (nearTop || nearBottom)
    // Which point of the box is held, as fractions of the box.
    val held = Offset((start.x - rect.left) / rect.width, (start.y - rect.top) / rect.height)
    val original = BoxPlacement(box.left, box.top, box.width, box.height)
    val startOnPage = Offset((start.x - page.left) / page.width, (start.y - page.top) / page.height)

    fun move(to: Offset, free: Boolean) {
        if (corner) {
            // Always from where the drag began, so the corner stays under the pointer.
            val r = view.pageRect(app.stampPage)
            box.left = original.left; box.top = original.top; box.width = original.width; box.height = original.height
            box.dragCorner(nearLeft, nearTop, (to.x - r.left) / r.width - startOnPage.x, (to.y - r.top) / r.height - startOnPage.y)
            return
        }
        view.pageAt(to.x, to.y)?.let { app.placeStamp(it) }
        val p = app.state.placement ?: return
        val r = view.pageRect(app.stampPage)
        val x = snap((to.x - r.left) / r.width - held.x * p.width, p.width, 36f / view.pages[app.stampPage].width, if (free) 0f else SNAP * density / r.width)
        val y = snap((to.y - r.top) / r.height - held.y * p.height, p.height, 36f / view.pages[app.stampPage].height, if (free) 0f else SNAP * density / r.height)
        p.left = x.first.coerceIn(0f, 1f - p.width); p.top = y.first.coerceIn(0f, 1f - p.height)
        drag.guideX = x.second; drag.guideY = y.second
    }

    var last = start
    var moved = false
    var free = false
    try {
        while (true) {
            val overEdge = when {
                !moved || corner -> 0f
                last.y < EDGE * density -> last.y - EDGE * density
                last.y > size.height - EDGE * density -> last.y - (size.height - EDGE * density)
                else -> 0f
            }
            // At the top or bottom edge the document scrolls for as long as the pointer stays there.
            val event = if (overEdge == 0f) awaitPointerEvent() else withTimeoutOrNull(16) { awaitPointerEvent() }
            if (event == null) { view.scrollBy(0f, overEdge.coerceIn(-EDGE * density, EDGE * density) * 0.35f); move(last, free); continue }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!enabled()) break
            free = event.keyboardModifiers.isAltPressed
            if (change.position != last || moved) {
                if (!moved && (change.position - start).getDistance() < 2 * density) { if (!change.pressed) break; continue }
                moved = true; drag.active = true; app.stampPlaced()
                last = change.position
                move(last, free)
            }
            change.consume()
            if (!change.pressed) break
        }
    } finally { drag.active = false; drag.guideX = null; drag.guideY = null }
}

/** Lines a box up with the page's margins or middle if it is within [reach]. Returns its start, and the guide it sticks to. */
internal fun snap(start: Float, length: Float, margin: Float, reach: Float): Pair<Float, Float?> {
    val options = listOf(margin to margin, 0.5f - length / 2 to 0.5f, 1f - margin - length to 1f - margin)
    val best = options.minBy { abs(it.first - start) }
    return if (reach > 0f && abs(best.first - start) <= reach) best else start to null
}

@Composable
private fun Guides(page: Rect, drag: StampDrag) {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
    Canvas(Modifier.fillMaxSize()) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        drag.guideX?.let { val x = page.left + it * page.width; drawLine(color, Offset(x, page.top), Offset(x, page.bottom), 1.dp.toPx(), pathEffect = dash) }
        drag.guideY?.let { val y = page.top + it * page.height; drawLine(color, Offset(page.left, y), Offset(page.right, y), 1.dp.toPx(), pathEffect = dash) }
    }
}

/** Outlines a signature on the page while the pointer is over it or its entry in the list. */
@Composable
private fun SignatureOutline(box: SignatureBox, page: Rect, index: Int, app: AppController) {
    val color = MaterialTheme.colorScheme.primary
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered) app.pointedSignature = index else if (app.pointedSignature == index) app.pointedSignature = null }
    val shown by animateFloatAsState(if (app.pointedSignature == index) 1f else 0f, tween(140))
    val margin = 4.dp
    val (w, h) = with(LocalDensity.current) { (box.area.width * page.width).toDp() to (box.area.height * page.height).toDp() }
    Box(
        Modifier.offset { IntOffset((page.left + box.area.left * page.width - margin.toPx()).roundToInt(), (page.top + box.area.top * page.height - margin.toPx()).roundToInt()) }
            .wrapContentSize(Alignment.TopStart, unbounded = true).size(w + margin * 2, h + margin * 2).hoverable(source)
            .graphicsLayer { alpha = shown; scaleX = 1.03f - 0.03f * shown; scaleY = scaleX }
            .background(color.copy(alpha = 0.07f), RoundedCornerShape(8.dp)).border(1.5.dp, color.copy(alpha = 0.8f), RoundedCornerShape(8.dp)),
    )
}

/** The signature with its corners. It lifts off the page while it is dragged. */
@Composable
private fun StampBox(state: SignerUiState, placement: BoxPlacement, page: Rect, pagePoints: Float, drag: StampDrag, selected: Boolean, app: AppController) {
    val density = LocalDensity.current
    val accent = AccentColors.toColor(state.accent)
    val lift by animateFloatAsState(if (drag.active) 1f else 0f, spring(stiffness = Spring.StiffnessMediumLow))
    fun x() = page.left + placement.left * page.width
    fun y() = page.top + placement.top * page.height
    val (w, h) = with(density) { (placement.width * page.width).toDp() to (placement.height * page.height).toDp() }
    val shape = RoundedCornerShape(minOf(w, h) * 0.14f)
    // Its corners show while it is selected or under the pointer; otherwise it looks as it will in the PDF.
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val corners by animateFloatAsState(if ((selected || hovered) && !drag.active) 1f else 0f, tween(140))
    Box(
        Modifier.offset { IntOffset(x().roundToInt(), y().roundToInt()) }.wrapContentSize(Alignment.TopStart, unbounded = true).size(w, h)
            .shadow((14 * lift).dp, shape, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.5f))
            .hoverable(source).pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR))),
    ) {
        StampPreview(
            state.stampLabel, state.cert?.name ?: stringResource(R.string.your_name), state.stampDate,
            accent, MaterialTheme.typography.bodyMedium.fontFamily ?: FontFamily.Default, Modifier.fillMaxSize(),
            pointSize = with(density) { (page.width / pagePoints).toDp() },
            badgeShown = app.stampTick, outline = app.outlineColor?.let(AccentColors::toColor) ?: Color.Transparent,
        )
    }
    val grip = (GRIP * 2).dp // easier to hit than the dot that shows
    val half = with(density) { grip.toPx() / 2 }
    for (top in listOf(true, false)) for (left in listOf(true, false)) key(top, left) {
        val cursor = if (top == left) Cursor.NW_RESIZE_CURSOR else Cursor.NE_RESIZE_CURSOR
        Box(
            Modifier.offset {
                IntOffset(
                    (x() - half + if (left) 0f else placement.width * page.width).roundToInt(),
                    (y() - half + if (top) 0f else placement.height * page.height).roundToInt(),
                )
            }.size(grip).hoverable(source).pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(cursor))),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(9.dp).alpha(corners).shadow(1.5.dp, CircleShape).background(Color.White, CircleShape).border(1.5.dp, accent.copy(alpha = 0.75f), CircleShape)) }
    }
}

/** Moves one corner; the opposite one stays where it is. */
internal fun BoxPlacement.dragCorner(left: Boolean, top: Boolean, dx: Float, dy: Float) {
    if (left) {
        val right = this.left + width
        this.left = (this.left + dx).coerceIn(0f, maxOf(0f, right - MIN_WIDTH))
        width = right - this.left
    } else width = (width + dx).coerceIn(minOf(MIN_WIDTH, 1f - this.left), 1f - this.left)
    if (top) {
        val bottom = this.top + height
        this.top = (this.top + dy).coerceIn(0f, maxOf(0f, bottom - MIN_HEIGHT))
        height = bottom - this.top
    } else height = (height + dy).coerceIn(minOf(MIN_HEIGHT, 1f - this.top), 1f - this.top)
}

// ---------------------------------------------------------------- Thumbnails

@Composable
internal fun ThumbnailList(view: DocumentView, app: AppController) {
    val c = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val current = view.currentPage
    val placement = app.state.placement
    val showStamp = !app.state.signed
    LaunchedEffect(view, current) {
        val info = list.layoutInfo
        val whole = info.visibleItemsInfo.filter { it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset }
        if (whole.isNotEmpty() && whole.none { it.index == current }) list.animateScrollToItem(current)
    }
    LazyColumn(Modifier.width(124.dp).fillMaxHeight().padding(end = 8.dp), list, PaddingValues(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(view.pages.size) { index ->
            val page = view.pages[index]
            val image = app.images.thumbnail(index)
            LaunchedEffect(view, image == null) { app.images.loadThumbnail(index) }
            val label = stringResource(R.string.page_fmt, index + 1, view.pages.size)
            val selected = index == current
            Column(
                Modifier.fillMaxWidth().quietClickable(RoundedCornerShape(10.dp), press = false, rest = if (selected) c.surfaceContainerHighest else Color.Transparent) { view.smoothly(260) { view.goTo(index) } }
                    .padding(top = 9.dp, bottom = 5.dp).semantics { contentDescription = label },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val accent = AccentColors.toColor(app.state.accent)
                Box(
                    Modifier.width(84.dp).aspectRatio(page.width / page.height)
                        .shadow(2.dp, RoundedCornerShape(3.dp), ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f)).background(Color.White)
                        .drawWithContent {
                            drawContent()
                            if (showStamp && placement != null && index == app.stampPage) drawRoundRect(
                                accent, Offset(placement.left * size.width, placement.top * size.height),
                                Size(placement.width * size.width, placement.height * size.height), CornerRadius(1.5.dp.toPx()), alpha = 0.55f,
                            )
                        },
                ) { image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium) } }
                Text("${index + 1}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = if (selected) c.onSurface else c.onSurfaceVariant)
            }
        }
    }
}
