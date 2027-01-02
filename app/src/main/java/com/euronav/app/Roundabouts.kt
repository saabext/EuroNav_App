package com.euronav.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Ennél hosszabb körbejárású körforgalom nincs a térképen. */
private const val RING_LENGTH = 620.0

/** 4π·terület / kerület²: a körforgalmaké 0,958 feletti, a háztömbök körüli utcáké 0,95 alatti. */
private const val RING_ROUNDNESS = 0.955

/** A legbelső és a legkülső sáv ennyivel térhet el a megtalált körtől. */
private const val RING_TUBE = 5.0

/** A körtől ilyen messze nézzük, merre tart egy ág. */
private const val ARM_DISTANCE = 40.0
private const val ARM_LENGTH = 160.0

/** Ekkora szögön belül egy ág sávjairól van szó. */
private const val SAME_ARM = 20.0

/** Az ág elágazhat vagy kanyarodhat: ennyire térhet el tőle az útvonal iránya. */
private const val ARM_MATCH = 45.0

private fun norm(degrees: Double): Double = ((degrees + 180) % 360 + 360) % 360 - 180

/** @param arms a kijáratok iránya a középpontból, fokban */
internal class Ring(
    val x: Double,
    val z: Double,
    val radius: Double,
    private val innerRadius: Double,
    /** +1: az óramutató járása szerint haladnak benne (bal oldali közlekedés), -1: azzal szemben. */
    private val direction: Int,
) {
    val lanes = HashSet<Int>()
    var arms: List<Double> = emptyList()

    fun distance(px: Double, pz: Double) = hypot(px - x, pz - z)
    fun bearing(px: Double, pz: Double) = Math.toDegrees(atan2(pz - z, px - x))
    fun holds(distance: Double) = distance in innerRadius - RING_TUBE..radius + RING_TUBE
    fun isOutside(distance: Double) = distance > radius + RING_TUBE

    /** Az [incoming] irányból érkezve hányadik kijárat vezet az [outgoing] irányba; 0, ha egyik sem. */
    fun exitNumber(incoming: Double, outgoing: Double): Int {
        fun turn(arm: Double): Double {
            val turn = ((arm - incoming) * direction % 360 + 360) % 360
            // Ugyanazon az ágon csak a teljes kör megtétele után lehet kihajtani.
            return if (turn < 12) turn + 360 else turn
        }
        val taken = arms.minByOrNull { abs(norm(it - outgoing)) } ?: return 0
        if (abs(norm(taken - outgoing)) > ARM_MATCH) return 0
        return arms.count { turn(it) <= turn(taken) }
    }
}

/**
 * A több útelemből összerakott körforgalmak felismerése az úthálózat alakjából. Ezek a térképfájlban
 * különálló elágazásoknak látszanak, ezért „Tarts jobbra” lenne belőlük.
 */
internal class RingFinder(private val graph: RoadGraph) {
    private val known = HashMap<Int, Ring?>()

    /** A körforgalom, amelynek a [vertex] a körpályáján van. */
    fun at(vertex: Int): Ring? {
        if (vertex !in known) {
            val loop = loopFrom(vertex)
            val ring = loop?.let { measure(it) }
            known[vertex] = ring
            if (ring != null) for (e in loop) known[graph.start(e)] = ring
        }
        return known[vertex]
    }

    /** A legrövidebb út a csúcsból önmagába. */
    private fun loopFrom(vertex: Int): List<Int>? {
        val reached = hashMapOf(vertex to 0.0)
        val previous = HashMap<Int, Int>()
        val done = HashSet<Int>()
        val queue = MinQueue(64)
        queue.add(0f, vertex)
        var best = RING_LENGTH
        var last = -1
        while (!queue.isEmpty) {
            val v = queue.poll()
            if (!done.add(v)) continue
            val before = reached.getValue(v)
            if (before >= best) break
            graph.forEachRoad(v) { e ->
                val w = graph.end(e)
                val length = before + graph.length(e)
                if (length < best) {
                    if (w == vertex) {
                        best = length
                        last = e
                    } else if (length < (reached[w] ?: Double.MAX_VALUE) && graph.distance(v, vertex) < RING_LENGTH / PI) {
                        reached[w] = length
                        previous[w] = e
                        queue.add(length.toFloat(), w)
                    }
                }
            }
        }
        if (last < 0) return null
        val loop = arrayListOf(last)
        while (graph.start(loop.last()) != vertex) loop.add(previous.getValue(graph.start(loop.last())))
        return loop.reversed()
    }

    private fun measure(loop: List<Int>): Ring? {
        val xs = ArrayList<Double>()
        val zs = ArrayList<Double>()
        for (e in loop) for (i in 0 until graph.pointCount(e) - 1) {
            xs.add(graph.px(e, i).toDouble())
            zs.add(graph.pz(e, i).toDouble())
        }
        var area = 0.0
        var sumX = 0.0
        var sumZ = 0.0
        var length = 0.0
        for (i in xs.indices) {
            val n = (i + 1) % xs.size
            val ax = xs[i] - xs[0]
            val az = zs[i] - zs[0]
            val bx = xs[n] - xs[0]
            val bz = zs[n] - zs[0]
            val cross = ax * bz - bx * az
            area += cross / 2
            sumX += (ax + bx) * cross / 6
            sumZ += (az + bz) * cross / 6
            length += hypot(bx - ax, bz - az)
        }
        if (length == 0.0 || 4 * PI * abs(area) / (length * length) < RING_ROUNDNESS) return null
        val x = xs[0] + sumX / area
        val z = zs[0] + sumZ / area
        val radii = xs.indices.map { hypot(xs[it] - x, zs[it] - z) }
        val ring = Ring(x, z, radii.max(), radii.min(), if (area > 0) 1 else -1)
        loop.mapTo(ring.lanes) { graph.start(it) }
        ring.arms = arms(ring)
        return ring.takeIf { it.arms.isNotEmpty() }
    }

    /** Végigjárja a körpálya sávjait, és megkeresi a belőlük kivezető ágakat. */
    private fun arms(ring: Ring): List<Double> {
        val exits = HashSet<Int>()
        val waiting = ArrayList(ring.lanes)
        while (waiting.isNotEmpty()) {
            graph.forEachRoad(waiting.removeAt(waiting.lastIndex)) { e ->
                val distances = (0 until graph.pointCount(e)).map { ring.distance(e, it) }
                if (distances.all { ring.holds(it) }) {
                    if (ring.lanes.add(graph.end(e))) waiting.add(graph.end(e))
                } else if (distances.any { ring.isOutside(it) }) {
                    exits.add(e)
                }
            }
        }
        val bearings = exits.mapNotNull { armBearing(ring, it) }.sorted()
        if (bearings.isEmpty()) return emptyList()
        val groups = arrayListOf(arrayListOf(bearings[0]))
        for (b in bearings.drop(1)) {
            if (b - groups.last().last() < SAME_ARM) groups.last().add(b) else groups.add(arrayListOf(b))
        }
        if (groups.size > 1 && groups[0][0] + 360 - groups.last().last() < SAME_ARM) {
            groups[0].addAll(0, groups.removeAt(groups.lastIndex).map { it - 360 })
        }
        return groups.map { it[it.size / 2] }
    }

    private fun Ring.distance(e: Int, i: Int) = distance(graph.px(e, i).toDouble(), graph.pz(e, i).toDouble())

    /** Merre visz a kivezető él; null, ha lezárt ág. */
    private fun armBearing(ring: Ring, exit: Int): Double? {
        val waiting = arrayListOf(exit to 0.0)
        val seen = HashSet<Int>()
        while (waiting.isNotEmpty()) {
            val (e, before) = waiting.removeAt(waiting.lastIndex)
            if (before > ARM_LENGTH || !seen.add(e)) continue
            val last = graph.pointCount(e) - 1
            for (i in 0..last) {
                if (ring.distance(e, i) > ring.radius + ARM_DISTANCE) {
                    return ring.bearing(graph.px(e, i).toDouble(), graph.pz(e, i).toDouble())
                }
            }
            if (ring.distance(e, last) < ring.radius) continue
            val length = before + graph.length(e)
            graph.forEachRoad(graph.end(e)) { waiting.add(it to length) }
        }
        return null
    }

    /**
     * A körforgalmak egy útvonalon: melyik útszakaszokat váltja ki az utasítás.
     * @param startsAt hányadik pontnál kezdődik az egyes élek szakasza
     */
    fun along(path: List<Int>, startsAt: IntArray, route: Route): List<Pair<IntRange, Maneuver>> {
        val result = ArrayList<Pair<IntRange, Maneuver>>()
        var i = 0
        while (i < path.size) {
            val ring = near(path[i])
            val first = if (ring == null) -1 else (i until minOf(path.size, i + 4)).firstOrNull { graph.start(path[it]) in ring.lanes } ?: -1
            if (ring == null || first < 0) {
                i++
                continue
            }
            var last = first
            while (last + 1 < path.size && graph.start(path[last + 1]) in ring.lanes) last++
            pass(ring, startsAt[first], startsAt[last], route)?.let { result.add(first..last to it) }
            i = last + 1
        }
        return result
    }

    /** A külső sávból közvetlenül kihajtva az útvonal nem éri el a teljes kört, csak elhalad mellette. */
    private fun near(e: Int): Ring? {
        if (graph.isSpecial(e)) return null
        at(graph.start(e))?.let { return it }
        var found: Ring? = null
        graph.forEachRoad(graph.start(e)) { if (found == null) found = at(graph.end(it)) }
        return found
    }

    private fun pass(ring: Ring, first: Int, last: Int, route: Route): Maneuver? {
        fun distance(i: Int) = ring.distance(route.x(i).toDouble(), route.z(i).toDouble())
        fun bearing(i: Int) = ring.bearing(route.x(i).toDouble(), route.z(i).toDouble())
        var enter = first
        while (enter > 0 && !ring.isOutside(distance(enter - 1))) enter--
        var from = enter
        while (from > 0 && distance(from) <= ring.radius + ARM_DISTANCE) from--
        var to = last
        while (to < route.size - 1 && distance(to) <= ring.radius + ARM_DISTANCE) to++
        // Az úti cél magában a körforgalomban, vagy közvetlenül mellette van.
        if (!ring.isOutside(distance(to))) return null
        // Egyetlen ággal csak forduló.
        if (ring.arms.size == 1 && abs(norm(bearing(to) - bearing(from))) < SAME_ARM) return null
        val number = ring.exitNumber(bearing(from), bearing(to))
        if (number == 0) return null
        val at = route.along[enter]
        val angle = norm(bearing(to) - bearing(from) - 180).toInt()
        return Maneuver(Action.ROUNDABOUT, at, at, number, angle)
    }
}
