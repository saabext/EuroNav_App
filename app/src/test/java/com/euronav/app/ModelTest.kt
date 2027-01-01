package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {
    @Test
    fun nightFollowsGameTime() {
        assertFalse(isNight(ThemeMode.AUTO, "19:59"))
        assertTrue(isNight(ThemeMode.AUTO, "20:00"))
        assertTrue(isNight(ThemeMode.AUTO, "05:59"))
        assertFalse(isNight(ThemeMode.AUTO, "06:00"))
    }

    @Test
    fun arrivalWrapsAtMidnight() {
        assertEquals("00:26", arrivalTime("22:08", 138 * 60.0))
    }

    @Test
    fun hostIsCleaned() {
        assertEquals("192.168.1.20", cleanHost(" ws://192.168.1.20:25555/telemetry "))
    }

    @Test
    fun zoomStaysInRange() {
        val info = MapInfo(0.0, 65536.0, 0.0, 65536.0, 256, 0, 8)
        assertEquals(8, info.zoomFor(0.1))
        assertEquals(4, info.zoomFor(16.0))
    }

    @Test
    fun draggingRightMovesViewWest() {
        val view = FreeView(0.0, 0.0, 0.0).moved(10.0, 0.0, 0.0, 2.0)
        assertEquals(-20.0, view.x, 1e-9)
        assertEquals(0.0, view.z, 1e-9)
    }

    @Test
    fun farViewUsesCoarserTiles() {
        val info = MapInfo(0.0, 65536.0, 0.0, 65536.0, 256, 0, 8)
        assertEquals(8, info.zoomForView(1.0, 1000.0, 100))
        assertEquals(6, info.zoomForView(1.0, 4000.0, 100))
    }

    @Test
    fun placeUsesNearestCity() {
        val cities = listOf(City("A", 0.0, 0.0), City("B", 10000.0, 0.0))
        assertEquals("A", placeName(cities, 100.0, 0.0))
        assertEquals("B közelében", placeName(cities, 8000.0, 0.0))
        assertEquals(null, placeName(cities, 5000.0, 9000.0))
    }

    @Test
    fun fuelLevel() {
        assertEquals(58, fuelPercent(Telemetry(fuelLiters = 599.07, fuelCapacity = 1041.0)))
        assertEquals(null, fuelPercent(Telemetry()))
        assertEquals(false, isFuelLow(Telemetry()))
        assertEquals(true, isFuelLow(Telemetry(fuelLiters = 100.0, fuelCapacity = 1041.0)))
        assertEquals(true, isFuelLow(Telemetry(fuelLiters = 300.0, fuelCapacity = 1041.0, fuelWarning = true)))
        assertEquals("7:12", shortDuration(432))
        assertEquals("0:05", shortDuration(5))
    }
}
