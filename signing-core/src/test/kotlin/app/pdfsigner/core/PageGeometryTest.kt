package app.pdfsigner.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PageGeometryTest {
    // A4 portrait crop box with a non-zero origin, to catch origin mistakes.
    private fun page(rotation: Int) = PageGeometry(10f, 20f, 600f, 800f, rotation)

    private fun assertRect(expected: PdfRect, actual: PdfRect) {
        assertEquals(expected.x, actual.x, 0.01f); assertEquals(expected.y, actual.y, 0.01f)
        assertEquals(expected.width, actual.width, 0.01f); assertEquals(expected.height, actual.height, 0.01f)
    }

    @Test fun unrotated() {
        // Top-left quarter-width box, 10% tall, at the very top of the page.
        assertRect(PdfRect(10f, 20f + 800f - 80f, 150f, 80f), page(0).toPdfRect(0f, 0f, 0.25f, 0.1f))
    }

    @Test fun rotated90() {
        val g = page(90)
        assertEquals(800f, g.displayWidth); assertEquals(600f, g.displayHeight)
        // Displayed top-left corner of a page rotated 90° clockwise is unrotated bottom-left.
        assertRect(PdfRect(10f, 20f, 60f, 200f), g.toPdfRect(0f, 0f, 0.25f, 0.1f))
    }

    @Test fun rotated180() {
        // Displayed top-left is unrotated top-right... flipped: bottom-right corner in user space.
        assertRect(PdfRect(10f + 600f - 150f, 20f, 150f, 80f), page(180).toPdfRect(0f, 0f, 0.25f, 0.1f))
    }

    @Test fun rotated270() {
        // Displayed top-left of a page rotated 270° clockwise is unrotated top-right.
        assertRect(PdfRect(10f + 600f - 60f, 20f + 800f - 200f, 60f, 200f), page(270).toPdfRect(0f, 0f, 0.25f, 0.1f))
    }

    @Test fun fullPageMapsToCropBoxForEveryRotation() {
        for (r in listOf(0, 90, 180, 270)) assertRect(PdfRect(10f, 20f, 600f, 800f), page(r).toPdfRect(0f, 0f, 1f, 1f))
    }
}
