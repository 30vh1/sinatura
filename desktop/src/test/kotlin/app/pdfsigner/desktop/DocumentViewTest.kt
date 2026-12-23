package app.pdfsigner.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.unit.Density
import app.pdfsigner.BoxPlacement
import app.pdfsigner.core.PageGeometry
import app.pdfsigner.core.PdfRect
import app.pdfsigner.core.PdfSigner
import app.pdfsigner.core.SignatureFonts
import app.pdfsigner.core.SignatureRequest
import app.pdfsigner.core.TestPki
import app.pdfsigner.platform.Strings
import app.pdfsigner.ui.DesktopTheme
import app.pdfsigner.ui.DocumentArea
import app.pdfsigner.ui.dragCorner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.rendering.PDFRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale

class DocumentViewTest {
    @get:Rule val folder = TemporaryFolder()

    private val a4 = PageSize(595f, 842f)
    private fun view(vararg pages: PageSize) = DocumentView(pages.toList()).apply { resize(1000f, 700f, 1f) }

    @Test fun `starts with the whole first page`() {
        val v = view(a4, a4, a4)
        val r = v.pageRect(0)
        assertTrue("$r", r.top >= 0 && r.bottom <= 700 && r.left >= 0 && r.right <= 1000)
        assertEquals(0, v.currentPage)
    }

    @Test fun `reaches every page, even short last ones`() {
        val v = view(a4, a4, PageSize(595f, 100f), PageSize(595f, 100f))
        for (page in 0..3) { v.goTo(page); assertEquals(page, v.currentPage); assertTrue(page in v.visiblePages) }
        v.scrollBy(0f, -100_000f)
        assertEquals(0, v.currentPage)
        v.goTo(9); v.goTo(-1)
        assertEquals(0, v.currentPage)
    }

    @Test fun `zooming keeps the point under the pointer`() {
        val v = view(a4, a4, a4)
        v.fit(ZoomMode.FIT_WIDTH); v.scrollBy(0f, 900f)
        val page = v.visiblePages.first { 300f in v.pageRect(it).top..v.pageRect(it).bottom }
        fun point() = v.pageRect(page).let { Offset((400f - it.left) / it.width, (300f - it.top) / it.height) }
        val before = point()
        v.zoomTo(v.zoom * 1.7f, 400f, 300f)
        assertEquals(before.x, point().x, 0.002f); assertEquals(before.y, point().y, 0.002f)
        repeat(30) { v.zoomIn() }; assertEquals(DocumentView.MAX_ZOOM, v.zoom, 0f)
        repeat(30) { v.zoomOut() }; assertEquals(DocumentView.MIN_ZOOM, v.zoom, 0f)
    }

    @Test fun `pinching zooms at the pointer`() {
        val v = view(a4, a4, a4)
        v.fit(ZoomMode.FIT_WIDTH); v.scrollBy(0f, 400f)
        v.pointer = Offset(300f, 200f)
        fun point() = v.pageRect(0).let { Offset((300f - it.left) / it.width, (200f - it.top) / it.height) }
        val before = point(); val zoom = v.zoom
        repeat(10) { v.pinch(0.05f) }
        assertTrue(v.zoom > zoom * 1.6f)
        assertEquals(before.x, point().x, 0.002f); assertEquals(before.y, point().y, 0.002f)
        repeat(100) { v.pinch(-0.2f) }; assertEquals(DocumentView.MIN_ZOOM, v.zoom, 0f)
    }

    @Test fun `reveals a signature only when it is out of view`() {
        val v = view(a4, a4, a4)
        val area = Rect(0.6f, 0.85f, 0.95f, 0.92f)
        val before = v.scrollY
        v.reveal(0, area); assertEquals(before, v.scrollY, 0f)
        for (mode in listOf(ZoomMode.FIT_PAGE, ZoomMode.FIT_WIDTH)) {
            v.fit(mode); v.goTo(0); v.reveal(2, area)
            val y = v.pageRect(2).let { it.top + area.center.y * it.height }
            assertTrue("$mode $y", y in 0f..700f)
        }
    }

    @Test fun `finds signatures on turned pages`() {
        for (turn in listOf(0, 90, 180, 270)) with(SignatureBoxes) {
            val page = PageGeometry(10f, 20f, 600f, 800f, turn)
            val r = page.toDisplay(page.toPdfRect(0.1f, 0.2f, 0.3f, 0.05f))
            assertEquals(0.1f, r.left, 1e-4f); assertEquals(0.2f, r.top, 1e-4f); assertEquals(0.3f, r.width, 1e-4f); assertEquals(0.05f, r.height, 1e-4f)
        }
    }

    @Test fun `new signatures avoid the ones already there`() {
        val taken = mutableListOf<Rect>()
        repeat(12) {
            val p = BoxPlacement.default(0.707f)
            SignatureBoxes.avoid(p, taken)
            val r = Rect(Offset(p.left, p.top), Size(p.width, p.height))
            assertTrue("$it $r", taken.none(r::overlaps) && r.left >= 0 && r.top >= 0 && r.right <= 1 && r.bottom <= 1)
            taken += r
        }
        val p = BoxPlacement.default(0.707f); val top = p.top
        SignatureBoxes.avoid(p, listOf(Rect(0f, 0f, 1f, 1f))); assertEquals("No room: stays", top, p.top, 0f)
    }

    @Test fun `initials skip small words`() {
        for ((name, initials) in mapOf("María de los Ángeles Castro" to "MÁ", "UXÍA FERNÁNDEZ - 12345678Z" to "UF", "Ana" to "A", "" to "")) assertEquals(initials, app.pdfsigner.ui.initials(name))
    }

    @Test fun `the tick and the outline can be left out of the signed PDF`() {
        val blank = java.io.ByteArrayOutputStream().also { out -> PDDocument().use { it.addPage(PDPage(PDRectangle.A4)); it.save(out) } }.toByteArray()
        fun font(name: String) = { DocumentViewTest::class.java.getResourceAsStream("/fonts/Inter-$name.ttf")!! }
        val signer = PdfSigner(SignatureFonts(font("Regular"), font("SemiBold")))
        val id = TestPki().signer()
        // Colours at the middle of the badge's left half and on the box's left edge.
        fun colours(badge: Boolean, outline: Int?): Pair<Int, Int> {
            val pdf = signer.sign(blank, SignatureRequest(0, PdfRect(100f, 100f, 200f, 60f), accentColor = 0xFF0000, showBadge = badge, outlineColor = outline), id)
            val image = Loader.loadPDF(pdf).use { PDFRenderer(it).renderImage(0, 4f) }
            fun at(x: Float, y: Float) = image.getRGB((x * 4).toInt(), ((PDRectangle.A4.height - y) * 4).toInt()) and 0xFFFFFF
            return at(100 + 9.6f + 3f, 130f) to at(100.5f, 130f)
        }
        val (badge, edge) = colours(true, 0x0000FF)
        assertEquals(0xFF0000, badge); assertTrue(edge.toString(16), edge != 0xFFFFFF)
        assertEquals(0xFFFFFF to 0xFFFFFF, colours(false, null).let { it.first to it.second })
    }

    @Test fun `resizing the window keeps the page`() {
        val v = view(a4, a4, a4)
        v.goTo(1)
        v.resize(600f, 500f, 1f)
        assertEquals(1, v.currentPage)
        assertTrue(v.pageRect(1).top >= -1 && v.pageRect(1).bottom <= 501)
    }

    @Test fun `corners resize against the opposite corner`() {
        for (left in listOf(true, false)) for (top in listOf(true, false)) for (d in listOf(-2f, -0.05f, 0.05f, 2f)) {
            val p = BoxPlacement(0.4f, 0.4f, 0.3f, 0.1f)
            p.dragCorner(left, top, d, d)
            if (left) assertEquals(0.7f, p.left + p.width, 1e-4f) else assertEquals(0.4f, p.left, 0f)
            if (top) assertEquals(0.5f, p.top + p.height, 1e-4f) else assertEquals(0.4f, p.top, 0f)
            assertTrue(p.left >= 0 && p.top >= 0 && p.left + p.width <= 1.0001f && p.top + p.height <= 1.0001f && p.width >= 0.119f && p.height >= 0.029f)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun `places, drags and zooms with the mouse`() = runBlocking {
        Strings.use(Locale.US)
        val file = folder.root.resolve("mouse.pdf")
        PDDocument().use { doc -> doc.addPage(PDPage(PDRectangle.A4)); doc.addPage(PDPage(PDRectangle.A5)); doc.save(file) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val app = AppController(scope, { emptyList() }, { emptyList() })
        app.open(file)
        while (app.view == null || app.state.busy) delay(10)
        val view = app.view!!
        val scene = ImageComposeScene(900, 700, Density(1f), coroutineContext) {
            DesktopTheme(false) { DocumentArea(app.state, view, app, Modifier.fillMaxSize()) }
        }
        var time = 0L
        suspend fun settle(frames: Int = 5) = repeat(frames) { time += 16; scene.render(time * 1_000_000); delay(5) }
        suspend fun mouse(type: PointerEventType, at: Offset, down: Boolean = false, scroll: Offset = Offset.Zero, ctrl: Boolean = false) {
            time += 16
            scene.sendPointerEvent(type, at, scroll, time, buttons = PointerButtons(isPrimaryPressed = down), keyboardModifiers = PointerKeyboardModifiers(isCtrlPressed = ctrl))
            settle(if (type == PointerEventType.Scroll) 14 else 5)
        }
        suspend fun drag(from: Offset, by: Offset) {
            mouse(PointerEventType.Move, from); mouse(PointerEventType.Press, from, true)
            for (i in 1..10) mouse(PointerEventType.Move, from + by * (i / 10f), true)
            mouse(PointerEventType.Release, from + by)
        }
        try {
            settle()
            fun stampCentre() = view.pageRect(app.stampPage).let { r -> app.state.placement!!.let { Offset(r.left + (it.left + it.width / 2) * r.width, r.top + (it.top + it.height / 2) * r.height) } }

            val target = view.pageRect(0).let { Offset(it.left + it.width * 0.4f, it.top + it.height * 0.3f) }
            suspend fun click(at: Offset) { mouse(PointerEventType.Move, at); mouse(PointerEventType.Press, at, true); mouse(PointerEventType.Release, at) }
            val untouched = stampCentre()
            click(target); assertEquals("A click on the page doesn't move it", untouched, stampCentre()); assertTrue(!app.stampSelected)
            click(untouched); assertEquals("Nor does one on the signature", untouched, stampCentre()); assertTrue(app.stampSelected)
            click(target); assertTrue(!app.stampSelected)
            drag(stampCentre(), target - stampCentre())
            assertEquals(target.x, stampCentre().x, 1f); assertEquals(target.y, stampCentre().y, 1f)

            drag(stampCentre(), Offset(60f, 90f))
            assertEquals(target.x + 60, stampCentre().x, 1f); assertEquals(target.y + 90, stampCentre().y, 1f)

            // A quick flick: a few large steps, with nothing redrawn in between.
            val from = stampCentre()
            time += 16; scene.sendPointerEvent(PointerEventType.Press, from, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true))
            for (by in listOf(Offset(-10f, 30f), Offset(-90f, 200f), Offset(-60f, 120f))) {
                time += 4; scene.sendPointerEvent(PointerEventType.Move, from + by, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true))
            }
            time += 4; scene.sendPointerEvent(PointerEventType.Release, from + Offset(-60f, 120f), timeMillis = time)
            settle()
            assertEquals(from.x - 60, stampCentre().x, 1f); assertEquals(from.y + 120, stampCentre().y, 1f)

            val p = app.state.placement!!
            val x = p.left; val y = p.top
            assertTrue(app.nudgeStamp(1f, 0f) && app.nudgeStamp(0f, -10f))
            assertEquals(x + 1 / PDRectangle.A4.width, p.left, 1e-5f); assertEquals(y - 10 / PDRectangle.A4.height, p.top, 1e-5f)
            app.stampSelected = false; assertTrue("Arrows scroll when it isn't selected", !app.nudgeStamp(1f, 0f))
            val width = p.width; val left = p.left
            val corner = view.pageRect(0).let { Offset(it.left + (p.left + p.width) * it.width, it.top + (p.top + p.height) * it.height) }
            drag(corner, Offset(50f, 20f))
            assertTrue("${p.width} > $width", p.width > width + 0.05f); assertEquals(left, p.left, 0f)

            val zoom = view.zoom
            mouse(PointerEventType.Scroll, Offset(450f, 350f), scroll = Offset(0f, -3f), ctrl = true)
            assertTrue(view.zoom > zoom * 1.3f)
            drag(stampCentre(), Offset(-40f, 0f))
            assertTrue("Still drags after zooming", p.left < left)

            // On to the second, smaller page: the stamp keeps its size in points.
            val points = p.width * PDRectangle.A4.width
            view.fit(ZoomMode.FIT_PAGE)
            mouse(PointerEventType.Scroll, Offset(450f, 350f), scroll = Offset(0f, 300f))
            assertEquals(1, view.currentPage)
            assertEquals("Scrolling doesn't move the stamp", 0, app.stampPage)
            app.placeStamp(1); settle()
            assertEquals(1, app.stampPage)
            assertEquals(points, app.state.placement!!.width * PDRectangle.A5.width, 1f)

            // Dragged past the top edge, the document scrolls and the stamp ends up on the first page.
            val grab = stampCentre()
            mouse(PointerEventType.Move, grab); mouse(PointerEventType.Press, grab, true)
            mouse(PointerEventType.Move, Offset(grab.x, 200f), true); mouse(PointerEventType.Move, Offset(grab.x, 4f), true)
            for (i in 1..200) { if (app.stampPage == 0) break; settle(); delay(10) }
            assertEquals(0, app.stampPage)
            mouse(PointerEventType.Release, Offset(grab.x, 4f))
            val stopped = view.scrollY
            settle(20); assertEquals("Scrolling ends with the drag", stopped, view.scrollY, 0f)
            assertEquals(points, app.state.placement!!.width * PDRectangle.A4.width, 1f)

            // Near the middle of the page it lines up exactly.
            view.fit(ZoomMode.FIT_PAGE); view.goTo(0); settle()
            val middle = view.pageRect(0).center
            drag(stampCentre(), middle + Offset(3f, -3f) - stampCentre())
            assertEquals(0.5f, app.state.placement!!.let { it.left + it.width / 2 }, 1e-4f); assertEquals(0.5f, app.state.placement!!.let { it.top + it.height / 2 }, 1e-4f)

            // Jumps glide, and another jump on the way counts from where the first one ends.
            view.smoothly { view.goTo(1) }
            settle(3); assertTrue("Not there yet", view.pageRect(1).top > 100)
            view.zoomIn(); view.zoomIn()
            val expected = DocumentView(view.pages).apply { resize(900f, 700f, 1f); goTo(1); zoomIn(); zoomIn() }
            settle(20)
            assertEquals(expected.zoom, view.zoom, 1e-4f); assertEquals(expected.pageRect(1).top, view.pageRect(1).top, 1f)
        } finally { scene.close(); scope.cancel() }
    }
}
