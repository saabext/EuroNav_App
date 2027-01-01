package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class FriendInfoTest {
    private val me = Telemetry(x = 1000.0, z = 1000.0)

    @Test
    fun direction() {
        val here = Pose(0.0, 0.0)
        assertEquals(0.0, directionTo(here, Pose(0.0, -50.0)), 1e-9) // észak
        assertEquals(PI / 2, directionTo(here, Pose(50.0, 0.0)), 1e-9) // kelet
        assertEquals(-PI / 2, directionTo(here, Pose(-50.0, 0.0)), 1e-9) // nyugat
    }

    @Test
    fun texts() {
        assertEquals("melletted", friendDistance(me, Telemetry(x = 1010.0, z = 1000.0)))
        assertEquals("350 m", friendDistance(me, Telemetry(x = 1350.0, z = 1000.0)))
        assertEquals("190 km", friendDistance(me, Telemetry(x = 11000.0, z = 1000.0)))
        assertEquals("szünetel", friendSpeed(Telemetry(speedKmh = 50.0, paused = true)))
        assertEquals("áll", friendSpeed(Telemetry(speedKmh = 0.4)))
        assertEquals("82 km/h", friendSpeed(Telemetry(speedKmh = 81.6)))
        assertEquals("Nincs fuvarja", friendJob(Telemetry()))
        assertEquals("Sajt · célja Berlin", friendJob(Telemetry(cargo = "Sajt", destinationCity = "Berlin")))
        assertFalse(hasPlace(Telemetry()))
    }

    @Test
    fun followsMoreCloselyWhenNear() {
        val goal = Destination("Anna", 1500.0, 1000.0, friend = true)
        assertFalse(friendMoved(goal, Telemetry(x = 1700.0, z = 1000.0), me))
        assertTrue(friendMoved(goal, Telemetry(x = 1850.0, z = 1000.0), me))
        val far = goal.copy(x = 21000.0)
        assertFalse(friendMoved(far, Telemetry(x = 22000.0, z = 1000.0), me))
        assertTrue(friendMoved(far, Telemetry(x = 24000.0, z = 1000.0), me))
    }
}
