package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelAdvisorTest {
    private fun tank(percent: Int, lamp: Boolean = false) =
        Telemetry(fuelLiters = percent * 10.0, fuelCapacity = 1000.0, fuelWarning = lamp)

    @Test
    fun warnsOnceThenOnceMoreWhenCritical() {
        val advisor = FuelAdvisor()
        assertFalse(advisor.needsStation(Telemetry()))
        assertFalse(advisor.needsStation(tank(40)))
        assertTrue(advisor.needsStation(tank(14)))
        assertTrue(advisor.needsStation(tank(14))) // amíg nincs elintézve, kell
        advisor.done(tank(14))
        assertFalse(advisor.needsStation(tank(12)))
        assertTrue(advisor.needsStation(tank(4)))
        advisor.done(tank(4))
        assertFalse(advisor.needsStation(tank(3)))
        advisor.passed()
        assertTrue(advisor.needsStation(tank(3)))
        assertFalse(advisor.needsStation(tank(20))) // kevesebbet tankoltunk, de elég
    }

    @Test
    fun startsOverAfterRefueling() {
        val advisor = FuelAdvisor()
        advisor.done(tank(14))
        assertFalse(advisor.refueled(Telemetry()))
        assertFalse(advisor.refueled(tank(18)))
        assertFalse(advisor.refueled(tank(30, lamp = true)))
        assertTrue(advisor.refueled(tank(90)))
        assertTrue(advisor.needsStation(tank(14)))
    }

    @Test
    fun texts() {
        assertEquals(
            "Fogytán az üzemanyag, 14 százalék van a tankban. A legközelebbi kúthoz vezetlek.",
            FuelNotice(1, 14, true).text,
        )
        val target = JobTarget(false, "", "", "", Destination("Tankolás · Erfurt", 0.0, 0.0, fuel = true))
        assertEquals("Tankolás · Erfurt", target.label)
        assertEquals("a kúthoz", target.spoken)
    }
}
