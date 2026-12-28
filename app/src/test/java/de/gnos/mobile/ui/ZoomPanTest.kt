package de.gnos.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomPanTest {

    private val eps = 0.001f

    @Test
    fun zoomAtCenterKeepsPanAndDoublesZoom() {
        val r = applyZoomPan(1f, 0f, 0f, 500f, 500f, 0f, 0f, 2f, 1000f, 1000f)
        assertEquals(2f, r.zoom, eps)
        assertEquals(0f, r.panX, eps)
        assertEquals(0f, r.panY, eps)
    }

    @Test
    fun zoomAroundOffCenterKeepsPointUnderCentroid() {
        // Content point under centroid (750, 500) at zoom 1, pan 0:
        // p - center = (250, 0). After zoom 2, pan must be -250 to keep it fixed.
        val r = applyZoomPan(1f, 0f, 0f, 750f, 500f, 0f, 0f, 2f, 1000f, 1000f)
        assertEquals(2f, r.zoom, eps)
        assertEquals(-250f, r.panX, eps)
        assertEquals(0f, r.panY, eps)
    }

    @Test
    fun existingPanIsScaledWhenZooming() {
        // zoom 2, panX -200, centroid center: new zoom 3 -> panX -300
        val r = applyZoomPan(2f, -200f, 60f, 500f, 500f, 0f, 0f, 1.5f, 1000f, 1000f)
        assertEquals(3f, r.zoom, eps)
        assertEquals(-300f, r.panX, eps)
        assertEquals(90f, r.panY, eps)
    }

    @Test
    fun panDeltaMovesContent() {
        val r = applyZoomPan(2f, 0f, 0f, 500f, 500f, 40f, -30f, 1f, 1000f, 1000f)
        assertEquals(2f, r.zoom, eps)
        assertEquals(40f, r.panX, eps)
        assertEquals(-30f, r.panY, eps)
    }

    @Test
    fun zoomIsClampedBetweenOneAndSix() {
        val out = applyZoomPan(5f, 0f, 0f, 500f, 500f, 0f, 0f, 3f, 1000f, 1000f)
        assertEquals(6f, out.zoom, eps)
        val back = applyZoomPan(2f, 0f, 0f, 500f, 500f, 0f, 0f, 0.1f, 1000f, 1000f)
        assertEquals(1f, back.zoom, eps)
        assertEquals(0f, back.panX, eps)
        assertEquals(0f, back.panY, eps)
    }

    @Test
    fun panIsClampedToZoomedContent() {
        val r = applyZoomPan(2f, 0f, 0f, 500f, 500f, 5000f, -5000f, 1f, 1000f, 1000f)
        assertEquals(2f, r.zoom, eps)
        // maxX/maxY = (zoom - 1) * width/2 = 500
        assertEquals(500f, r.panX, eps)
        assertEquals(-500f, r.panY, eps)
    }

    @Test
    fun panIsClampedOnAllFourEdgesForRectangularCanvas() {
        val right = applyZoomPan(2f, 0f, 0f, 400f, 600f, 9999f, 0f, 1f, 800f, 1200f)
        assertEquals(400f, right.panX, eps)
        assertEquals(0f, right.panY, eps)
        val left = applyZoomPan(2f, 0f, 0f, 400f, 600f, -9999f, 0f, 1f, 800f, 1200f)
        assertEquals(-400f, left.panX, eps)
        val bottom = applyZoomPan(2f, 0f, 0f, 400f, 600f, 0f, 9999f, 1f, 800f, 1200f)
        assertEquals(600f, bottom.panY, eps)
        val top = applyZoomPan(2f, 0f, 0f, 400f, 600f, 0f, -9999f, 1f, 800f, 1200f)
        assertEquals(-600f, top.panY, eps)
    }

    @Test
    fun zoomOutShrinksExistingPanAndClamps() {
        val mid = applyZoomPan(3f, 400f, 600f, 400f, 600f, 0f, 0f, 0.5f, 800f, 1200f)
        assertEquals(1.5f, mid.zoom, eps)
        assertEquals(200f, mid.panX, eps)
        assertEquals(300f, mid.panY, eps)
        val full = applyZoomPan(1.5f, 200f, 300f, 400f, 600f, 0f, 0f, 2f / 3f, 800f, 1200f)
        assertEquals(1f, full.zoom, eps)
        assertEquals(0f, full.panX, eps)
        assertEquals(0f, full.panY, eps)
    }

    @Test
    fun degenerateInputsDoNotCrash() {
        val zero = applyZoomPan(2f, 100f, 50f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        assertEquals(1f, zero.zoom, eps)
        assertEquals(0f, zero.panX, eps)
        assertEquals(0f, zero.panY, eps)
        val belowOne = applyZoomPan(0.5f, 0f, 0f, 500f, 500f, 0f, 0f, 1f, 1000f, 1000f)
        assertEquals(1f, belowOne.zoom, eps)
    }
}
