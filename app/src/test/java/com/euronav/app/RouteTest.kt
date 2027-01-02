package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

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
            listOf(4, vertices.size, edges.size, 0).forEach { writeInt(it) }
            vertices.forEach { (x, z) -> writeInt(x * 10); writeInt(z * 10) }
            vertices.forEach { writeByte(1) }
            edges.forEach { (a, b, cost, ferry) ->
                writeInt(a)
                writeInt(b)
                writeFloat(cost.toFloat())
                writeByte(ferry)
                writeShort(0)
            }
            // Egy elágazás a (500,0) pontban: a jobb sáv tovább, a bal sáv zsákutca.
            writeInt(1)
            writeByte(2)
            writeByte(1)
            writeInt(-1); writeShort(0)
            writeInt(1); writeShort(1)
            writeByte(Action.KEEP_RIGHT.ordinal); writeByte(0); writeShort(12); writeFloat(20f)
            writeByte(1); writeInt(2)
            writeInt(1)
            writeUTF("tree_et")
            writeInt(9000); writeInt(100)
            writeByte(1); writeInt(2)
            writeInt(1)
            writeByte(4)
            writeInt(5000); writeInt(200)
            writeByte(1); writeInt(1)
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

    @Test
    fun guidanceGivesDistanceAndLane() {
        val route = graph().route(100.0, 0.0, east, 1000.0, 1000.0)!!
        val turn = route.maneuvers.first()
        assertEquals(Action.KEEP_RIGHT, turn.action)
        assertEquals(420.0, turn.at, 0.1)
        assertEquals(listOf(false, true), turn.lanes.map { it.good })

        val along = route.progress(0, 300.0, 1.0, east).along
        val guidance = guidance(route.maneuvers, along)!!
        assertEquals(220.0, guidance.distance, 0.1)
        assertEquals(turn, guidance.laneChoice)
        assertEquals(Action.ARRIVE, guidance(route.maneuvers, 500.0)!!.next.action)
    }

    @Test
    fun straightJunctionDoesNotHideNextTurn() {
        val lanes = listOf(Lane(listOf(Action.STRAIGHT), true), Lane(listOf(Action.EXIT_RIGHT), false))
        val list = listOf(Maneuver(Action.STRAIGHT, 300.0, lanes = lanes), Maneuver(Action.LEFT, 900.0))
        val result = guidance(list, 100.0)!!
        assertEquals(Action.LEFT, result.next.action)
        assertEquals(800.0, result.distance, 0.1)
        assertEquals(200.0, result.laneDistance, 0.1)
    }

    @Test
    fun distancesAreReadable() {
        assertEquals("Most", formatDistance(9.0))
        assertEquals("350 m", formatDistance(348.0))
        assertEquals("1,2 km", formatDistance(1240.0))
    }

    @Test
    fun crossingIsReportedOnlyAheadAndOnTheRoad() {
        val g = graph()
        val route = g.route(100.0, 0.0, east, 1000.0, 0.0)!!
        val crossing = SignKind.LEVEL_CROSSING
        fun signs(x: Double, z: Double) = RoadSigns(listOf(RoadSign(SignKind.LEVEL_CROSSING, x, z)))
        // Az útvonalon 700 méterre van az átjáró: 100 méter megtétele után szól először.
        assertEquals(null, route.nextSign(signs(800.0, 5.0), crossing, 0, 0.0))
        assertEquals(500.0, route.nextSign(signs(800.0, 5.0), crossing, 0, 200.0)!!, 0.1)
        assertEquals(null, route.nextSign(signs(800.0, 5.0), crossing, 1, 720.0))
        assertEquals(null, route.nextSign(signs(800.0, 60.0), crossing, 0, 200.0))
        // Útvonal nélkül, a hálózaton előre nézve ugyanez.
        assertEquals(500.0, g.nextSign(signs(800.0, 5.0), crossing, 300.0, 2.0, east)!!, 0.1)
        assertEquals(null, g.nextSign(signs(200.0, 5.0), crossing, 300.0, 2.0, east))
        assertEquals(null, g.nextSign(signs(800.0, 5.0), crossing, 300.0, 2.0, -east))
    }

    @Test
    fun restStopIsPutIntoRoute() {
        val g = graph()
        val direct = g.route(100.0, 0.0, east, 1000.0, 1000.0)!!
        val ahead = g.stopAhead(direct, 0.0, emptySet(), false)!!
        assertEquals(400.0, ahead.at, 0.1)
        assertEquals(0.0, ahead.detour, 0.1)
        assertEquals(null, g.stopAhead(direct, 0.0, setOf(ahead.stop), true))
        // Túl közel van, vagy már elhagytuk.
        assertEquals(null, g.stopAhead(direct, 300.0, emptySet(), true))

        val via = g.routeVia(100.0, 0.0, east, ahead.stop, 1000.0, 1000.0, null)!!
        assertEquals(400.0, via.stopAt, 0.1)
        assertEquals(direct.along.last(), via.along.last(), 0.1)
        assertEquals(listOf(Action.REST_AREA, Action.KEEP_RIGHT, Action.ARRIVE), via.maneuvers.map { it.action })
        assertEquals(via.size - 1, via.ferry.size)
        assertEquals(via.vertices.size, via.vertexPoints.size)
        via.vertices.indices.drop(1).forEach { assertTrue(via.vertexPoints[it] >= via.vertexPoints[it - 1]) }
    }

    @Test
    fun cameraAppliesOnlyToItsDirection() {
        val g = graph()
        val route = g.route(100.0, 0.0, east, 1000.0, 0.0)!!
        fun camera(heading: Double?) = RoadSigns(listOf(RoadSign(SignKind.SPEED_CAMERA, 500.0, 8.0, heading)))
        val kind = SignKind.SPEED_CAMERA
        assertEquals(400.0, route.nextSign(camera(east), kind, 0, 0.0)!!, 0.1)
        assertEquals(400.0, route.nextSign(camera(null), kind, 0, 0.0)!!, 0.1)
        assertEquals(null, route.nextSign(camera(-east), kind, 0, 0.0))
        assertEquals(400.0, g.nextSign(camera(east), kind, 100.0, 0.0, east)!!, 0.1)
        assertEquals(null, g.nextSign(camera(-east), kind, 100.0, 0.0, east))
        assertEquals(null, route.nextSign(camera(east), SignKind.LEVEL_CROSSING, 0, 0.0))
    }

    @Test
    fun followingCameraCountsAsAnother() {
        assertEquals(true, isAnotherSign(null, 600.0))
        assertEquals(true, isAnotherSign(8.0, 350.0))
        assertEquals(false, isAnotherSign(350.0, 340.0))
        assertEquals(false, isAnotherSign(340.0, 345.0))
        assertEquals(false, isAnotherSign(8.0, null))
    }

    @Test
    fun routesToAnyPointBesideTheRoad() {
        val g = graph()
        val goal = g.goalAt(800.0, 12.0)!!
        val route = g.route(100.0, 0.0, east, goal)!!
        assertEquals(700.0, route.along.last(), 0.5)
        assertEquals(800f, route.x(route.size - 1), 0.1f)
        assertEquals(Action.ARRIVE, route.maneuvers.last().action)
        assertEquals(12.0, hypot(goal.x - 800.0, goal.z), 0.1)
        // Ugyanazon az úton, előttünk: nem kell a végéig menni.
        assertEquals(200.0, g.route(600.0, 0.0, east, goal)!!.along.last(), 0.5)
        // Mögöttünk van, és nem lehet megfordulni.
        assertEquals(null, g.route(900.0, 0.0, east, goal))
        assertEquals(null, g.goalAt(50_000.0, 50_000.0))
    }

    /**
     * Külön útelemekből álló körforgalom az origó körül, 30 m sugárral, négy ággal (kelet, észak, nyugat, dél),
     * az óramutató járásával ellentétes forgalommal. A [closed] ágak kijárata zsákutca.
     */
    private fun roundabout(closed: Set<Int> = emptySet(), square: Boolean = false): RoadGraph {
        val count = 16
        fun at(radius: Double, angle: Double) = radius * cos(angle) to -radius * sin(angle)
        val vertices = (0 until count).map {
            val angle = 2 * PI * it / count
            val corner = if (square) 1 / maxOf(abs(cos(angle)), abs(sin(angle))) else 1.0
            at(30.0 * corner, angle)
        }.toMutableList()
        val edges = (0 until count).map { it to (it + 1) % count }.toMutableList()
        for (arm in 0 until 4) {
            val angle = PI / 2 * arm
            val (dx, dz) = at(1.0, angle)
            // Az érkező oldal menetirány szerint a következő, a távozó az előző negyed felé esik.
            val side = 7.0
            fun lane(radius: Double, sign: Int) = dx * radius + dz * side * sign to dz * radius - dx * side * sign
            vertices.add(lane(200.0, 1))
            edges.add(vertices.lastIndex to 4 * arm + 1)
            vertices.add(lane(if (arm in closed) 45.0 else 200.0, -1))
            edges.add((4 * arm + count - 1) % count to vertices.lastIndex)
        }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeBytes("ENRG")
            listOf(4, vertices.size, edges.size, 0).forEach { writeInt(it) }
            vertices.forEach { (x, z) -> writeInt((x * 10).toInt()); writeInt((z * 10).toInt()) }
            vertices.forEach { writeByte(1) }
            edges.forEach { (a, b) ->
                writeInt(a)
                writeInt(b)
                writeFloat(hypot(vertices[a].first - vertices[b].first, vertices[a].second - vertices[b].second).toFloat())
                writeByte(0)
                writeShort(0)
            }
            repeat(3) { writeInt(0) }
        }
        return RoadGraph.read(ByteArrayInputStream(bytes.toByteArray()))
    }

    /** Délről érkezünk, észak felé. */
    private fun RoadGraph.fromSouth(x: Double, z: Double): Maneuver = route(7.0, 180.0, 0.0, goalAt(x, z)!!)!!.maneuvers.first()

    @Test
    fun roundaboutOfSeveralPiecesIsRecognized() {
        val g = roundabout()
        val exits = listOf(g.fromSouth(150.0, 7.0), g.fromSouth(7.0, -150.0), g.fromSouth(-150.0, -7.0), g.fromSouth(-7.0, 150.0))
        assertEquals(List(4) { Action.ROUNDABOUT }, exits.map { it.action })
        assertEquals(listOf(1, 2, 3, 4), exits.map { it.exitNumber })
        assertEquals(90.0, exits[0].angle.toDouble(), 15.0)
        assertEquals(0.0, exits[1].angle.toDouble(), 15.0)
        assertEquals(-90.0, exits[2].angle.toDouble(), 15.0)
        assertEquals(150.0, exits[0].at, 15.0)
    }

    @Test
    fun closedExitIsNotCounted() {
        assertEquals(1, roundabout(closed = setOf(0)).fromSouth(7.0, -150.0).exitNumber)
    }

    @Test
    fun streetsAroundSquareBlockAreNotRoundabout() {
        assertEquals(Action.ARRIVE, roundabout(square = true).fromSouth(150.0, 7.0).action)
    }

    @Test
    fun cameraIsSeenFromTheFarLane() {
        val route = graph().route(100.0, 0.0, east, 1000.0, 0.0)!!
        fun camera(z: Double, heading: Double?) = RoadSigns(listOf(RoadSign(SignKind.SPEED_CAMERA, 500.0, z, heading)))
        val kind = SignKind.SPEED_CAMERA
        assertEquals(400.0, route.nextSign(camera(17.0, east), kind, 0, 0.0)!!, 0.1)
        assertEquals(null, route.nextSign(camera(20.0, east), kind, 0, 0.0))
        assertEquals(null, route.nextSign(camera(17.0, null), kind, 0, 0.0))
        assertTrue(RoadSign(kind, 0.0, 0.0, -east).facesAway(east))
        assertFalse(RoadSign(kind, 0.0, 0.0, east).facesAway(east))
        assertFalse(RoadSign(kind, 0.0, 0.0, null).facesAway(east))
    }
}
