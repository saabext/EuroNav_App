package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Test

class RestAdvisorTest {
    @Test
    fun plansOnlyWhenJobTakesLonger() {
        val advisor = RestAdvisor()
        assertEquals(RestNeed.NONE, advisor.need(121.0, 500.0))
        assertEquals(RestNeed.PLAN, advisor.need(120.0, 500.0))
        assertEquals(RestNeed.PLAN, advisor.need(0.0, 380.0))
        assertEquals(RestNeed.NONE, advisor.need(660.0, 380.0))
        assertEquals(RestNeed.WARN, advisor.need(100.0, 60.0))
        assertEquals(RestNeed.PLAN, advisor.need(100.0, null))
    }

    @Test
    fun doesNotFlipBackAndForth() {
        val advisor = RestAdvisor()
        assertEquals(RestNeed.WARN, advisor.need(100.0, 99.0))
        assertEquals(RestNeed.PLAN, advisor.need(100.0, 101.0))
        assertEquals(RestNeed.PLAN, advisor.need(100.0, 95.0))
        assertEquals(RestNeed.WARN, advisor.need(100.0, 85.0))
    }

    @Test
    fun ignoresDisabledFatigue() {
        val advisor = RestAdvisor()
        assertEquals(RestNeed.NONE, advisor.need(0.0, 500.0))
    }

    @Test
    fun estimatesTimeFromGameAverage() {
        // 1000 valós méter = 19 térképkilométer; 57 km/h-val 20 perc.
        val t = Telemetry(routeMeters = 57_000.0, routeSeconds = 3600.0)
        assertEquals(20.0, driveMinutes(1000.0, t), 0.01)
    }
}
