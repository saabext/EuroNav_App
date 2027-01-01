package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class MotionTest {
    /** 90 km/h egyenletesen, egyenetlen küldéssel és akadozó hálózattal: a kép mégis egyenletesen halad. */
    @Test
    fun steadyDespiteJitter() {
        val random = Random(3)
        val motion = Motion()
        val arrivals = ArrayList<Pair<Double, Double>>() // beérkezés, küldés
        var sent = 1_000_000.0
        var last = 0.0
        repeat(300) {
            sent += 50 + random.nextDouble() * 16
            last = maxOf(last, sent - 999_000 + 5 + random.nextDouble() * 30)
            arrivals.add(last to sent)
        }
        var i = 0
        var now = 2000.0
        var before: Pose? = null
        val steps = ArrayList<Double>()
        while (i < arrivals.size - 5) {
            while (arrivals[i].first <= now) {
                motion.add(arrivals[i].second, arrivals[i].first, arrivals[i].second * 0.025, 0.0, 0.0)
                i++
            }
            val pose = motion.at(now)
            if (pose != null && before != null && now > 4000) steps.add(pose.x - before.x)
            before = pose
            now += 1000.0 / 120
        }
        val ideal = 0.025 * 1000 / 120
        assertTrue(steps.size > 1000)
        assertTrue("legnagyobb eltérés ${steps.maxOf { abs(it - ideal) }}", steps.all { abs(it - ideal) < ideal * 0.12 })
    }

    @Test
    fun turnsTheShortWay() {
        val motion = Motion()
        motion.add(0.0, 0.0, 0.0, 0.0, PI - 0.1)
        motion.add(100.0, 100.0, 0.0, 0.0, -PI + 0.1)
        assertEquals(PI, motion.at(50.0 + 110)!!.heading, 1e-6)
    }

    @Test
    fun coastsThenStops() {
        val motion = Motion()
        assertEquals(null, motion.at(0.0))
        motion.add(0.0, 0.0, 0.0, 0.0, 0.0)
        motion.add(100.0, 100.0, 2.0, 0.0, 0.0)
        assertEquals(2.0, motion.at(210.0)!!.x, 1e-9)
        assertEquals(4.0, motion.at(310.0)!!.x, 1e-9)
        assertEquals(8.0, motion.at(5000.0)!!.x, 1e-9)
        // Áthelyezésnél nem csúszik át a fél térképen.
        motion.add(200.0, 200.0, 5000.0, 0.0, 0.0)
        assertEquals(5000.0, motion.at(260.0)!!.x, 1e-9)
    }

    @Test
    fun ribbonFollowsTheRoad() {
        val view = Perspective(1200f, 2670f)
        val points = FloatArray(2 * 60) { if (it % 2 == 0) (it / 2) * 0f else -(it / 2) * 50f }
        val route = Route(points, BooleanArray(59), 2950.0)
        val pieces = visibleRoute(route, 0, Pose(0.0, -10.0, 0.0), 0.0, -10.0, 0.0, 0.3, view, 6f)
        assertEquals(1, pieces.size)
        val ribbon = pieces[0].ribbon(15f, view)
        val n = pieces[0].size
        // A kamionnál 30 képpont széles, előre keskenyedik, és a nézet végéig tart.
        assertEquals(30f, abs(ribbon[0] - ribbon[4 * n - 2]), 0.1f)
        assertEquals(view.truckY, ribbon[1], 0.1f)
        assertTrue(abs(ribbon[2 * n - 2] - ribbon[2 * n]) < 30f)
        assertTrue(hypot(ribbon[0] - view.truckX, 0f) < 15.1f)
        // Mögöttünk lévő útvonal nem rajzolódik ki a kamera mögé.
        val behind = visibleRoute(route, 0, Pose(0.0, -10.0, 0.0), 0.0, -2900.0, 0.0, 0.3, view, 6f)
        assertTrue(behind.all { p -> (0 until p.size).all { p.points[2 * it + 1] >= -view.behind * 1.31f } })
    }
}
