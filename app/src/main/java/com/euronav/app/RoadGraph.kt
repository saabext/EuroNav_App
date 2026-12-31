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
class Route(
    val points: FloatArray,
    val ferry: BooleanArray,
    val length: Double,
    val maneuvers: List<Maneuver> = emptyList(),
) {
    /** Az egyes pontok távolsága az útvonal elejétől. */
    val along = DoubleArray(points.size / 2).also {
        for (i in 1 until it.size) {
            it[i] = it[i - 1] + hypot(points[2 * i] - points[2 * i - 2], points[2 * i + 1] - points[2 * i - 1])
        }
    }

    val size: Int get() = points.size / 2
    fun x(i: Int) = points[2 * i]
    fun z(i: Int) = points[2 * i + 1]
    val usesFerry: Boolean get() = ferry.any { it }
}

private const val CELL = 100.0
private const val SNAP_NEAR = 12.0
private const val SNAP_FAR = 120.0
private const val SNAP_YARD = 350.0
private val GOAL_RADII = doubleArrayOf(300.0, 800.0, 2000.0)

/** Egy kereszteződés bejárata: mely sávjaiból mely kijáratok érhetők el. */
private class Approach(val laneVertices: IntArray, val laneExits: IntArray, val exits: List<Exit>)

private class Exit(val action: Action, val number: Int, val angle: Int, val offset: Float, val vertices: IntArray)

private const val FLAG_FERRY: Byte = 1
private const val FLAG_U_TURN: Byte = 2
private const val EXIT_SEARCH = 40

/** A `route3.bin` sávszintű, irányított úthálózat és az útvonalkeresés rajta (A*). */
class RoadGraph private constructor(
    private val vertexX: FloatArray,
    private val vertexZ: FloatArray,
    /** 1, ha a csúcs a fő (körbejárható) hálózat része; csak ilyen lehet cél. */
    private val main: ByteArray,
    private val from: IntArray,
    private val to: IntArray,
    private val cost: FloatArray,
    private val flags: ByteArray,
    /** Az e. él belső pontjai az `inner` tömbben: first[e] until first[e + 1]. */
    private val first: IntArray,
    private val inner: FloatArray,
    approachList: List<Approach>,
    val companies: List<Company>,
) {
    val vertexCount: Int get() = vertexX.size
    val edgeCount: Int get() = from.size

    private fun isFerry(e: Int) = flags[e] == FLAG_FERRY

    private val approaches = HashMap<Int, Approach>().also { map ->
        for (approach in approachList) for (v in approach.laneVertices) if (v >= 0) map[v] = approach
    }

    private val outStart = IntArray(vertexCount + 1)
    private val outEdges = IntArray(edgeCount)
    private val cells = HashMap<Long, IntList>()

    private val roadCells = HashMap<Long, IntList>()

    init {
        for (a in from) outStart[a + 1]++
        for (i in 1..vertexCount) outStart[i] += outStart[i - 1]
        val next = outStart.copyOf()
        for (e in 0 until edgeCount) outEdges[next[from[e]]++] = e
        for (e in 0 until edgeCount) {
            if (isFerry(e)) continue
            if (flags[e] != FLAG_U_TURN) {
                val cell = detailKey(detailCell(vertexX[from[e]].toDouble()), detailCell(vertexZ[from[e]].toDouble()))
                roadCells.getOrPut(cell) { IntList() }.addUnlessLast(e)
            }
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

    /** A négyzetben kezdődő sávok vonala (x0,z0,x1,z1,…) a térkép kirajzolásához. */
    fun forEachRoadIn(cx: Int, cz: Int, block: (FloatArray) -> Unit) {
        val list = roadCells[detailKey(cx, cz)] ?: return
        for (n in 0 until list.size) {
            val e = list[n]
            block(FloatArray(2 * pointCount(e)) { if (it % 2 == 0) px(e, it / 2) else pz(e, it / 2) })
        }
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
     * A menetirány szerint előttünk lévő legközelebbi átjáró távolsága bármelyik ágon, ha nincs útvonal.
     */
    fun nextCrossing(signs: RoadSigns, x: Double, z: Double, heading: Double, limit: Double = CROSSING_WARNING_DISTANCE): Double? {
        val crossings = signs.near(x, z, limit + 50).filter { it.kind == SignKind.LEVEL_CROSSING }
        if (crossings.isEmpty()) return null
        val start = starts(x, z, heading, SNAP_NEAR, false).minByOrNull { hypot(it.x - x, it.z - z) } ?: return null
        var best = Double.MAX_VALUE
        fun scan(e: Int, firstSegment: Int, startX: Float, startZ: Float, before: Double): Double {
            var travelled = before
            var ax = startX
            var az = startZ
            for (i in firstSegment until pointCount(e) - 1) {
                val bx = px(e, i + 1)
                val bz = pz(e, i + 1)
                for (c in crossings) {
                    positionOnSegment(ax, az, bx, bz, c.x, c.z)?.let { best = min(best, travelled + it) }
                }
                travelled += hypot(bx - ax, bz - az)
                ax = bx
                az = bz
            }
            return travelled
        }

        val reached = HashMap<Int, Double>()
        val queue = MinQueue()
        fun reach(v: Int, distance: Double) {
            if (distance <= limit && distance < (reached[v] ?: Double.MAX_VALUE)) {
                reached[v] = distance
                queue.add(distance.toFloat(), v)
            }
        }
        reach(to[start.edge], scan(start.edge, start.segment, start.x, start.z, 0.0))
        val done = HashSet<Int>()
        while (!queue.isEmpty) {
            val v = queue.poll()
            if (!done.add(v)) continue
            val distance = reached.getValue(v)
            if (distance >= best) break
            for (n in outStart[v] until outStart[v + 1]) {
                val e = outEdges[n]
                if (flags[e] == 0.toByte()) reach(to[e], scan(e, 0, px(e, 0), pz(e, 0), distance))
            }
        }
        return best.takeIf { it <= limit }
    }

    /** Útvonal a cég kapujáig. */
    fun route(x: Double, z: Double, heading: Double, company: Company): Route? =
        if (company.gates.isEmpty()) null else route(x, z, heading, company.x, company.z, company.gates)

    /** Mennyire vagyunk a cég telephelyétől. */
    fun distanceTo(company: Company, x: Double, z: Double): Double = min(
        hypot(company.x - x, company.z - z),
        company.gates.minOfOrNull { hypot(vertexX[it] - x, vertexZ[it] - z) } ?: Double.MAX_VALUE,
    )

    /**
     * Útvonal a kamiontól a cél (város) környékéig, vagy ha meg vannak adva, a `gates` csúcsok egyikéig.
     * @param heading radiánban, északtól az óramutató járása szerint
     */
    fun route(
        x: Double,
        z: Double,
        heading: Double,
        goalX: Double,
        goalZ: Double,
        gates: IntArray? = null,
    ): Route? {
        // Előbb a saját sávunkból; telephelyről vagy zsákutcából tágabb körben, végül bármely irányban.
        val attempts = listOf(SNAP_NEAR to false, SNAP_FAR to false, SNAP_FAR to true, SNAP_YARD to true)
        for ((radius, anyDirection) in attempts) {
            val sources = starts(x, z, heading, radius, anyDirection)
            if (sources.isNotEmpty()) search(sources, goalX, goalZ, gates)?.let { return it }
        }
        return null
    }

    private fun search(sources: List<Start>, goalX: Double, goalZ: Double, gates: IntArray?): Route? {
        // A becslés alsó korlát marad, ha a sugár lefedi az összes célcsúcsot.
        val radius = gates?.maxOf { hypot(vertexX[it] - goalX, vertexZ[it] - goalZ) }
            ?: goalRadius(goalX, goalZ) ?: return null
        fun isGoal(v: Int) = if (gates != null) v in gates else {
            main[v] == 1.toByte() && hypot(vertexX[v] - goalX, vertexZ[v] - goalZ) <= radius
        }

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
            if (isGoal(v)) {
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
                ferry.add(isFerry(e))
            }
        }
        append(start.edge, start.segment + 1)
        // Hányadik pontnál kezdődik az egyes élek szakasza; az utolsó elem az útvonal vége.
        val startsAt = IntArray(path.size + 1)
        path.forEachIndexed { i, e ->
            startsAt[i] = ferry.size
            append(e, 1)
        }
        startsAt[path.size] = ferry.size
        val plain = Route(points.toArray(), ferry.toBooleanArray(), distance[goal].toDouble())
        return Route(plain.points, plain.ferry, plain.length, maneuvers(path, startsAt, plain.along))
    }

    private fun maneuvers(path: List<Int>, startsAt: IntArray, along: DoubleArray): List<Maneuver> {
        val result = ArrayList<Maneuver>()
        var i = 0
        while (i < path.size) {
            val e = path[i]
            val here = along[startsAt[i]]
            if (isFerry(e)) result.add(Maneuver(Action.FERRY, here))
            if (flags[e] == FLAG_U_TURN) result.add(Maneuver(Action.U_TURN, here, angle = 180))
            val approach = approaches[from[e]]
            var passed = 1
            if (approach != null) {
                search@ for (j in i until min(path.size, i + EXIT_SEARCH)) {
                    val index = approach.exits.indexOfFirst { to[path[j]] in it.vertices }
                    if (index < 0) continue
                    val exit = approach.exits[index]
                    val lanes = approach.laneExits.map { mask ->
                        val reachable = approach.exits.filterIndexed { n, _ -> mask shr n and 1 == 1 }
                        Lane(reachable.map { laneArrow(it) }.distinct().sortedBy { arrowAngle(it) }, mask shr index and 1 == 1)
                    }
                    result.add(Maneuver(exit.action, here + exit.offset, here, exit.number, exit.angle, lanes))
                    passed = j - i + 1
                    break@search
                }
            }
            i += passed
        }
        result.add(Maneuver(Action.ARRIVE, along.last()))
        return result
    }

    private fun laneArrow(exit: Exit): Action = if (exit.action != Action.ROUNDABOUT) exit.action else when {
        exit.angle < -135 -> Action.U_TURN
        exit.angle < -45 -> Action.LEFT
        exit.angle <= 45 -> Action.STRAIGHT
        exit.angle <= 135 -> Action.RIGHT
        else -> Action.U_TURN
    }

    companion object {
        /** A már kitömörített `route3.bin` beolvasása. */
        fun read(stream: InputStream): RoadGraph {
            val input = DataInputStream(stream)
            val magic = ByteArray(4).also { input.readFully(it) }
            require(String(magic) == "ENRG") { "Nem útvonalfájl" }
            require(input.readInt() == 3) { "Ismeretlen útvonalfájl-verzió" }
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
            val flags = ByteArray(edges)
            val first = IntArray(edges + 1)
            val edgeData = block(edges * 15)
            for (e in 0 until edges) {
                from[e] = edgeData.int
                to[e] = edgeData.int
                cost[e] = edgeData.float
                flags[e] = edgeData.get()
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
            val actions = Action.entries
            val approaches = List(input.readInt()) {
                val laneCount = input.readUnsignedByte()
                val exitCount = input.readUnsignedByte()
                val vertexIds = IntArray(laneCount)
                val masks = IntArray(laneCount)
                for (n in 0 until laneCount) {
                    vertexIds[n] = input.readInt()
                    masks[n] = input.readUnsignedShort()
                }
                val exits = List(exitCount) {
                    val action = actions[input.readUnsignedByte()]
                    val number = input.readUnsignedByte()
                    val angle = input.readShort().toInt()
                    val offset = input.readFloat()
                    Exit(action, number, angle, offset, IntArray(input.readUnsignedByte()) { input.readInt() })
                }
                Approach(vertexIds, masks, exits)
            }
            val companies = List(input.readInt()) {
                val id = input.readUTF()
                val x = input.readInt() / 10.0
                val z = input.readInt() / 10.0
                Company(id, x, z, IntArray(input.readUnsignedByte()) { input.readInt() })
            }
            return RoadGraph(vx, vz, main, from, to, cost, flags, first, inner, approaches, companies)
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
