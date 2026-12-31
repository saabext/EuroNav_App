package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerspectiveTest {
    private val view = Perspective(1080f, 2400f)

    @Test
    fun truckStaysInPlaceAndDistanceShrinks() {
        assertEquals(540f, view.screenX(0f, 0f), 0.01f)
        assertEquals(view.truckY, view.screenY(0f), 0.01f)
        assertTrue(view.screenY(1000f) < view.screenY(500f))
        assertTrue(view.scale(2000f) < view.scale(500f))
        // Ami a kamion mögött van, közelebb van a kamerához.
        assertTrue(view.scale(-300f) > 1f)
    }

    @Test
    fun drawnAreaCoversScreenBelowHaze() {
        // A kirajzolt terület távoli széle a teljesen fedő pára mögé esik, a közeli a képernyő alja alá.
        assertTrue(view.screenY(view.ahead) < 2400 * Perspective.HAZE_FULL)
        assertTrue(view.screenY(-view.behind) > 2400f)
        assertEquals(1080f, view.screenX(view.halfWidth(view.ahead), view.ahead), 0.1f)
        assertTrue(view.isVisible(0f, 1000f, 0f))
        assertFalse(view.isVisible(5000f, 0f, 10f))
    }
}
