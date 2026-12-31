package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedZoomTest {
    @Test
    fun followsSpeed() {
        assertEquals(CLOSEST_ZOOM, zoomForSpeed(0.0), 1e-9)
        assertEquals(CLOSEST_ZOOM, zoomForSpeed(40.0), 1e-9)
        assertEquals(CLOSEST_ZOOM, zoomForSpeed(-10.0), 1e-9)
        assertEquals(FAST_ZOOM, zoomForSpeed(70.0), 1e-9)
        assertEquals(FAST_ZOOM, zoomForSpeed(120.0), 1e-9)
        assertEquals(kotlin.math.sqrt(CLOSEST_ZOOM * FAST_ZOOM), zoomForSpeed(55.0), 1e-9)
        assertTrue(zoomForSpeed(50.0) < zoomForSpeed(60.0))
    }

    @Test
    fun changesSmoothlyAndArrives() {
        var zoom = 0.25
        val first = approachZoom(zoom, 4.0, 0.05)
        assertTrue(first > zoom && first < 0.3)
        repeat(20 * 12) { zoom = approachZoom(zoom, 4.0, 0.05) }
        assertEquals(4.0, zoom, 1e-9)
    }
}
