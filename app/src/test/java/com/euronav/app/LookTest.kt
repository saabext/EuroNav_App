package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class LookTest {
    private val view = Perspective(1000f, 2000f)

    @Test
    fun cargo() {
        assertEquals("🪵", cargoSymbol("Erdészeti faanyag"))
        assertEquals("🍎", cargoSymbol("Őszibarack"))
        assertEquals("🐟", cargoSymbol("Friss hal"))
        assertEquals("📦", cargoSymbol("Halogén izzók"))
        assertEquals("📦", cargoSymbol(""))
    }

    @Test
    fun heightRaisesOnScreen() {
        assertEquals(view.screenY(100f), view.screenY(100f, 0f), 0.01f)
        assertTrue(view.screenY(100f, 30f) < view.screenY(100f))
        // Elölről nézve két fal látszhat legfeljebb, a tető a falak fölött van.
        val house = HouseBlock(floatArrayOf(100f, 100f, 200f, 100f, 200f, 200f, 100f, 200f), 150f, 30f)
        for (turned in listOf(house, HouseBlock(floatArrayOf(100f, 200f, 200f, 200f, 200f, 100f, 100f, 100f), 150f, 30f))) {
            assertTrue(turned.roof(view)[1] < view.screenY(turned.corners[1]))
        }
    }

    @Test
    fun onlyFrontWallsAreVisible() {
        // A fájlbeli körüljárás (x jobbra, z lefelé) a nézetben: bal fent, jobb fent, jobb lent, bal lent.
        val house = HouseBlock(floatArrayOf(-50f, 200f, 50f, 200f, 50f, 100f, -50f, 100f), 150f, 30f)
        val walls = house.walls(view)
        assertEquals(1, walls.size)
        assertEquals(view.screenY(100f), walls[0][1], 0.01f)
    }

    @Test
    fun marksStayOnTheRoad() {
        val route = Route(floatArrayOf(0f, 0f, 0f, -5000f), booleanArrayOf(false), 5000.0)
        fun marks(z: Double) = routeMarks(route, 0, Pose(0.0, z), 0.0, z, 0.0, 1.0, view, 60.0)
        val first = marks(-100.0)
        val later = marks(-110.0)
        assertEquals(64f, first[1].forward - first[0].forward, 0.1f)
        assertEquals(1f, first[0].dirForward, 1e-4f)
        // Tíz méterrel előrébb ugyanazok a jelek tízzel közelebb vannak.
        assertTrue(later.any { l -> first.any { kotlin.math.abs(it.forward - l.forward - 10f) < 0.1f } })
    }

    @Test
    fun tailFollowsTheTravelledRoad() {
        val route = Route(floatArrayOf(0f, 0f, 100f, 0f, 100f, -500f), booleanArrayOf(false, false), 600.0)
        val tail = routeTail(route, 1, Pose(100.0, -30.0), 100.0, -30.0, 0.0, 1.0, 50.0)!!
        assertEquals(listOf(0f, 0f, 0f, -30f, -20f, -30f), tail.points.map { Math.round(it).toFloat() })
        assertNull(routeTail(route, 0, Pose(0.0, 0.0, PI / 2), 0.0, 0.0, 0.0, 1.0, 50.0))
    }
}
