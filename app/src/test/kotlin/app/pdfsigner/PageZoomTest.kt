package app.pdfsigner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageZoomTest {
    private val w = 1000f
    private val h = 1400f

    @Test fun pinchKeepsPointUnderFingers() {
        val z = PageZoom()
        z.transform(cx = 600f, cy = 700f, factor = 2f, panX = 0f, panY = 0f, w = w, h = h)
        assertEquals(2f, z.scale, 1e-4f)
        // Page point (600, 700) is still drawn at (600, 700).
        assertEquals(600f, 600f * z.scale + z.offsetX, 1e-3f)
        assertEquals(700f, 700f * z.scale + z.offsetY, 1e-3f)
    }

    @Test fun zoomIsClampedAndPageAlwaysCoversView() {
        val z = PageZoom()
        z.transform(0f, 0f, 20f, 0f, 0f, w, h)
        assertEquals(PageZoom.MAX, z.scale, 1e-4f)
        z.transform(0f, 0f, 1f, 50_000f, 50_000f, w, h) // pan far right/down
        assertEquals(0f, z.offsetX, 1e-4f); assertEquals(0f, z.offsetY, 1e-4f)
        z.transform(0f, 0f, 1f, -50_000f, -50_000f, w, h) // pan far left/up
        assertEquals(w * (1 - z.scale), z.offsetX, 1e-3f); assertEquals(h * (1 - z.scale), z.offsetY, 1e-3f)
        z.transform(500f, 500f, 0.01f, 0f, 0f, w, h)
        assertEquals(1f, z.scale, 1e-4f); assertFalse(z.isZoomed)
        assertEquals(0f, z.offsetX, 1e-4f); assertEquals(0f, z.offsetY, 1e-4f)
    }

    @Test fun resetReturnsToWholePage() {
        val z = PageZoom()
        z.transform(300f, 300f, 3f, 0f, 0f, w, h)
        assertTrue(z.isZoomed)
        z.reset()
        assertEquals(1f, z.scale); assertEquals(0f, z.offsetX); assertEquals(0f, z.offsetY)
    }
}
