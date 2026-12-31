package com.euronav.app

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A kész útvonal: x0,z0,x1,z1,… játékbeli koordináták.
 * `ferry[i]` igaz, ha az i. és i+1. pont közötti szakasz komp.
 */
class Route(val points: FloatArray, val ferry: BooleanArray, val length: Double) {
    val size: Int get() = points.size / 2
    fun x(i: Int) = points[2 * i]
    fun z(i: Int) = points[2 * i + 1]
    val usesFerry: Boolean get() = ferry.any { it }
}

private const val CELL = 100.0
private const val SNAP_NEAR = 12.0
private const val SNAP_FAR = 120.0
private val GOAL_RADII = doubleArrayOf(300.0, 800.0, 2000.0)

/** A `route.bin` sávszintű, irányított úthálózat és az útvonalkeresés rajta (A*). */
class RoadGraph private constructor(
    private val vertexX: FloatArray,
    private val vertexZ: FloatArray,
    /** 1, ha a csúcs a fő (körbejárható) hálózat része; csak ilyen lehet cél. */
    private val main: ByteArray,
    private val from: IntArray,
    private val to: IntArray,
    private val cost: FloatArray,
    private val isFerry: BooleanArray,
    /** Az e. él belső pontjai az `inner` tömbben: first[e] until first[e + 1]. */
    private val first: IntArray,
    private val inner: FloatArray,
) {
    val vertexCount: Int get() = vertexX.size
    val edgeCount: Int get() = from.size

    private val outStart = IntArray(vertexCount + 1)
    private val outEdges = IntArray(edgeCount)
    private val cells = HashMap<Long, IntList>()

    init {
        for (a in from) outStart[a + 1]++
        for (i in 1..vertexCount) outStart[i] += outStart[i - 1]
        val next = outStart.copyOf()
        for (e in 0 until edgeCount) outEdges[next[from[e]]++] = e
        for (e in 0 until edgeCount) {
            if (isFerry[e]) continue
            forEachSegment(e) { ax, az, bx, bz ->
                for (cx in cell(min(ax, bx))..cell(max(ax, bx))) {
                    for (cz in cell(min(az, bz))..cell(max(az, bz))) {
                        cells.getOrPut(key(cx, cz)) { IntList() }.addUnlessLast(e)
                    }
                }
            }
        }
    }

    private fun cell(v: Float) = floor(v / CELL).toInt()
    private fun key(cx: Int, cz: Int) = (cx.toLong() shl 32) or (cz.toLong() and 0xffffffffL)

    private fun pointCount(e: Int) = first[e + 1] - first[e] + 2

    private fun px(e: Int, i: Int): Float = when (i) {
        0 -> vertexX[from[e]]
        pointCount(e) - 1 -> vertexX[to[e]]
        else -> inner[2 * (first[e] + i - 1)]
    }

    private fun pz(e: Int, i: Int): Float = when (i) {
        0 -> vertexZ[from[e]]
        pointCount(e) - 1 -> vertexZ[to[e]]
        else -> inner[2 * (first[e] + i - 1) + 1]
    }

    private inline fun forEachSegment(e: Int, block: (Float, Float, Float, Float) -> Unit) {
        for (i in 0 until pointCount(e) - 1) block(px(e, i), pz(e, i), px(e, i + 1), pz(e, i + 1))
    }

    /** Induló él: a kamion a `segment`. szakaszán, a (x, z) vetületi pontban áll. */
    private class Start(val edge: Int, val segment: Int, val x: Float, val z: Float, val cost: Double)

    private fun starts(x: Double, z: Double, heading: Double, radius: Double, anyDirection: Boolean): List<Start> {
        val dirX = sin(heading)
        val dirZ = -cos(heading)
        val best = HashMap<Int, Start>()
        for (cx in floor((x - radius) / CELL).toInt()..floor((x + radius) / CELL).toInt()) {
            for (cz in floor((z - radius) / CELL).toInt()..floor((z + radius) / CELL).toInt()) {
                val list = cells[key(cx, cz)] ?: continue
                for (n in 0 until list.size) {
                    val e = list[n]
                    var remaining = 0.0
                    // Hátulról előre haladunk, így a hátralévő hossz menet közben gyűlik.
                    for (i in pointCount(e) - 2 downTo 0) {
                        val ax = px(e, i).toDouble()
                        val az = pz(e, i).toDouble()
                        val dx = px(e, i + 1) - ax
                        val dz = pz(e, i + 1) - az
                        val len = hypot(dx, dz)
                        val after = remaining
                        remaining += len
                        if (len == 0.0) continue
                        val t = (((x - ax) * dx + (z - az) * dz) / (len * len)).coerceIn(0.0, 1.0)
                        val sx = ax + t * dx
                        val sz = az + t * dz
                        val off = hypot(x - sx, z - sz)
                        val along = (dx * dirX + dz * dirZ) / len
                        if (off > radius || (!anyDirection && along < 0.5)) continue
                        val total = after + (1 - t) * len + off * 4 + (1 - along) * 20
                        val old = best[e]
                        if (old == null || total < old.cost) best[e] = Start(e, i, sx.toFloat(), sz.toFloat(), total)
                    }
                }
            }
        }
        return best.values.toList()
    }

    private fun goalRadius(x: Double, z: Double): Double? = GOAL_RADII.firstOrNull { radius ->
        (0 until vertexCount).any { main[it] == 1.toByte() && hypot(vertexX[it] - x, vertexZ[it] - z) <= radius }
    }

    /**
     * Útvonal a kamiontól a cél (város) környékéig.
     * @param heading radiánban, északtól az óramutató járása szerint
     */
    fun route(x: Double, z: Double, heading: Double, goalX: Double, goalZ: Double): Route? {
        val sources = starts(x, z, heading, SNAP_NEAR, false)
            .ifEmpty { starts(x, z, heading, SNAP_FAR, false) }
            .ifEmpty { starts(x, z, heading, SNAP_FAR, true) }
        if (sources.isEmpty()) return null
        val radius = goalRadius(goalX, goalZ) ?: return null

        fun heuristic(v: Int): Float {
            val dx = vertexX[v] - goalX
            val dz = vertexZ[v] - goalZ
            return max(0.0, sqrt(dx * dx + dz * dz) - radius).toFloat()
        }

        val distance = FloatArray(vertexCount) { Float.MAX_VALUE }
        // >= 0: megelőző él; <= -2: a sources[-2 - érték] indulásból érkeztünk.
        val previous = IntArray(vertexCount) { -1 }
        val done = BooleanArray(vertexCount)
        val queue = MinQueue()
        sources.forEachIndexed { i, s ->
            val v = to[s.edge]
            if (s.cost < distance[v]) {
                distance[v] = s.cost.toFloat()
                previous[v] = -2 - i
                queue.add(distance[v] + heuristic(v), v)
            }
        }
        var goal = -1
        while (!queue.isEmpty) {
            val v = queue.poll()
            if (done[v]) continue
            done[v] = true
            if (main[v] == 1.toByte() && hypot(vertexX[v] - goalX, vertexZ[v] - goalZ) <= radius) {
                goal = v
                break
            }
            for (n in outStart[v] until outStart[v + 1]) {
                val e = outEdges[n]
                val w = to[e]
                val candidate = distance[v] + cost[e]
                if (candidate < distance[w]) {
                    distance[w] = candidate
                    previous[w] = e
                    queue.add(candidate + heuristic(w), w)
                }
            }
        }
        if (goal < 0) return null

        val path = ArrayList<Int>()
        var v = goal
        while (previous[v] >= 0) {
            path.add(previous[v])
            v = from[previous[v]]
        }
        path.reverse()
        val start = sources[-2 - previous[v]]

        val points = FloatList()
        val ferry = ArrayList<Boolean>()
        points.add(start.x, start.z)
        fun append(e: Int, firstIndex: Int) {
            for (i in firstIndex until pointCount(e)) {
                points.add(px(e, i), pz(e, i))
                ferry.add(isFerry[e])
            }
        }
        append(start.edge, start.segment + 1)
        for (e in path) append(e, 1)
        return Route(points.toArray(), ferry.toBooleanArray(), distance[goal].toDouble())
    }

    companion object {
        /** A már kitömörített `route.bin` beolvasása. */
        fun read(stream: InputStream): RoadGraph {
            val input = DataInputStream(stream)
            val magic = ByteArray(4).also { input.readFully(it) }
            require(String(magic) == "ENRG") { "Nem útvonalfájl" }
            require(input.readInt() == 1) { "Ismeretlen útvonalfájl-verzió" }
            val vertices = input.readInt()
            val edges = input.readInt()
            val innerCount = input.readInt()

            fun block(bytes: Int): ByteBuffer = ByteBuffer.wrap(ByteArray(bytes).also { input.readFully(it) })

            val vx = FloatArray(vertices)
            val vz = FloatArray(vertices)
            val vertexData = block(vertices * 8)
            for (i in 0 until vertices) {
                vx[i] = vertexData.int / 10f
                vz[i] = vertexData.int / 10f
            }
            val main = ByteArray(vertices).also { input.readFully(it) }

            val from = IntArray(edges)
            val to = IntArray(edges)
            val cost = FloatArray(edges)
            val ferry = BooleanArray(edges)
            val first = IntArray(edges + 1)
            val edgeData = block(edges * 15)
            for (e in 0 until edges) {
                from[e] = edgeData.int
                to[e] = edgeData.int
                cost[e] = edgeData.float
                ferry[e] = edgeData.get().toInt() != 0
                first[e + 1] = first[e] + (edgeData.short.toInt() and 0xffff)
            }
            require(first[edges] == innerCount) { "Sérült útvonalfájl" }

            val inner = FloatArray(innerCount * 2)
            val chunk = ByteArray(64 * 1024)
            var filled = 0
            while (filled < inner.size) {
                val count = min(chunk.size / 4, inner.size - filled)
                input.readFully(chunk, 0, count * 4)
                val buffer = ByteBuffer.wrap(chunk, 0, count * 4)
                repeat(count) { inner[filled++] = buffer.int / 10f }
            }
            return RoadGraph(vx, vz, main, from, to, cost, ferry, first, inner)
        }
    }
}

private class IntList {
    private var data = IntArray(4)
    var size = 0
        private set

    operator fun get(i: Int) = data[i]

    fun addUnlessLast(value: Int) {
        if (size > 0 && data[size - 1] == value) return
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }
}

private class FloatList {
    private var data = FloatArray(1024)
    private var size = 0

    fun add(a: Float, b: Float) {
        if (size + 2 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = a
        data[size++] = b
    }

    fun toArray() = data.copyOf(size)
}

/** Egyszerű bináris kupac (prioritás, csúcs) párokkal, dobozolás nélkül. */
private class MinQueue {
    private var keys = FloatArray(1024)
    private var values = IntArray(1024)
    private var size = 0
    val isEmpty: Boolean get() = size == 0

    fun add(key: Float, value: Int) {
        if (size == keys.size) {
            keys = keys.copyOf(size * 2)
            values = values.copyOf(size * 2)
        }
        var i = size++
        while (i > 0) {
            val parent = (i - 1) / 2
            if (keys[parent] <= key) break
            keys[i] = keys[parent]
            values[i] = values[parent]
            i = parent
        }
        keys[i] = key
        values[i] = value
    }

    fun poll(): Int {
        val result = values[0]
        val key = keys[--size]
        val value = values[size]
        var i = 0
        while (true) {
            var child = 2 * i + 1
            if (child >= size) break
            if (child + 1 < size && keys[child + 1] < keys[child]) child++
            if (keys[child] >= key) break
            keys[i] = keys[child]
            values[i] = values[child]
            i = child
        }
        keys[i] = key
        values[i] = value
        return result
    }
}
