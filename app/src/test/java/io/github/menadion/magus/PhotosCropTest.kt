package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotosCropTest {
    @Test fun defaultCenterSquareOnPortraitLandscapeAndSquare() {
        assertEquals(Photos.CropRect(0, 300, 600), Photos.cropRect(600, 1200))
        assertEquals(Photos.CropRect(300, 0, 600), Photos.cropRect(1200, 600))
        assertEquals(Photos.CropRect(0, 0, 800), Photos.cropRect(800, 800))
    }

    @Test fun portraitPanToTopAndBottomAndClampsOvershoot() {
        assertEquals(Photos.CropRect(0, 0, 600), Photos.cropRect(600, 1200, zoom = 1f, u = 0f, v = 0.5f))
        assertEquals(Photos.CropRect(0, 0, 600), Photos.cropRect(600, 1200, zoom = 1f, u = 3f, v = 5f))
        assertEquals(Photos.CropRect(0, 600, 600), Photos.cropRect(600, 1200, zoom = 1f, u = 0f, v = -0.5f))
    }

    @Test fun landscapePanToLeftAndRightAndClampsOvershoot() {
        assertEquals(Photos.CropRect(0, 0, 600), Photos.cropRect(1200, 600, zoom = 1f, u = 0.5f, v = 0f))
        assertEquals(Photos.CropRect(600, 0, 600), Photos.cropRect(1200, 600, zoom = 1f, u = -0.5f, v = 0f))
        assertEquals(Photos.CropRect(600, 0, 600), Photos.cropRect(1200, 600, zoom = 1f, u = -4f, v = -2f))
    }

    @Test fun squareIsLockedAt1xAndReachesCornersAt2x() {
        assertEquals(Photos.CropRect(0, 0, 800), Photos.cropRect(800, 800, zoom = 1f, u = 2f, v = 2f))
        assertEquals(Photos.CropRect(0, 0, 400), Photos.cropRect(800, 800, zoom = 2f, u = 1f, v = 1f))
        assertEquals(Photos.CropRect(400, 400, 400), Photos.cropRect(800, 800, zoom = 2f, u = -1f, v = -1f))
    }

    @Test fun zoomingInKeepsPannedCenter() {
        val wide = Photos.cropRect(600, 1200, zoom = 1f, u = 0f, v = 0.25f)
        val zoomed = Photos.cropRect(600, 1200, zoom = 2f, u = 0f, v = 0.25f)
        assertEquals(wide.left + wide.side / 2, zoomed.left + zoomed.side / 2)
        assertEquals(wide.top + wide.side / 2, zoomed.top + zoomed.side / 2)
        assertEquals(300, zoomed.side)
    }

    @Test fun clampsOutOfRangeZoomAndTinyImages() {
        assertEquals(Photos.MIN_ZOOM, Photos.clampCrop(600, 1200, 0.2f, 0f, 0f).zoom)
        assertEquals(Photos.MAX_ZOOM, Photos.clampCrop(600, 1200, 20f, 0f, 0f).zoom)
        assertEquals(Photos.CropRect(0, 0, 1), Photos.cropRect(1, 1, zoom = 4f, u = 2f, v = -2f))
    }
}
