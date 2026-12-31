package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.PI

class RouteTest {
    /**
     * Kelet felé egyirányú út: (0,0) → (500,0) → (1000,0), a végéről visszafelé nem lehet menni.
     * A (0,0)-ból egy kerülőút és egy rövidebb komp is visz az (1000,1000) pontba.
     */
    private fun graph(withAccessRoad: Boolean = false): RoadGraph {
        val vertices = listOf(0 to 0, 500 to 0, 1000 to 0, 1000 to 1000) +
            if (withAccessRoad) listOf(-200 to 0) else emptyList()
        // honnan, hova, költség, komp
        val edges = listOf(
            listOf(0, 1, 500, 0),
            listOf(1, 2, 500, 0),
            listOf(2, 3, 2000, 0),
            listOf(0, 3, 1600, 1),
        ) + if (withAccessRoad) listOf(listOf(4, 0, 200, 0)) else emptyList()
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeBytes("ENRG")
            listOf(1, vertices.size, edges.size, 0).forEach { writeInt(it) }
            vertices.forEach { (x, z) -> writeInt(x * 10); writeInt(z * 10) }
            vertices.forEach { writeByte(1) }
            edges.forEach { (a, b, cost, ferry) ->
                writeInt(a)
                writeInt(b)
                writeFloat(cost.toFloat())
                writeByte(ferry)
                writeShort(0)
            }
        }
        return RoadGraph.read(ByteArrayInputStream(bytes.toByteArray()))
    }

    private val east = PI / 2

    @Test
    fun routeStartsAtTruckAndFollowsDirection() {
        val route = graph().route(100.0, 3.0, east, 1000.0, 0.0)!!
        assertEquals(100f, route.x(0), 0.1f)
        assertEquals(0f, route.z(0), 0.1f)
        assertEquals(500f, route.x(1), 0.1f)
        assertFalse(route.usesFerry)
    }

    @Test
    fun ferryIsUsedWhenShorter() {
        // A kamion a kikötőbe vezető rövid bekötőúton áll: a komp (1600) rövidebb, mint a kerülő (3000).
        val route = graph(withAccessRoad = true).route(-100.0, 0.0, east, 1000.0, 1000.0)!!
        assertTrue(route.usesFerry)
        assertEquals(1000f, route.z(route.size - 1), 0.1f)
    }

    @Test
    fun progressDetectsLeavingAndWrongWay() {
        val route = graph().route(100.0, 0.0, east, 1000.0, 0.0)!!
        val on = route.progress(0, 600.0, 2.0, east)
        assertEquals(1, on.segment)
        assertFalse(on.wrongWay)
        assertTrue(route.progress(0, 600.0, 2.0, -east).wrongWay)
        assertTrue(route.progress(0, 600.0, 200.0, east).distance > OFF_ROUTE_DISTANCE)
    }
}
