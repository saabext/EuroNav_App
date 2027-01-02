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
    /** Az érintett csúcsok és hogy hányadik pontnál vannak. */
    val vertices: IntArray = IntArray(0),
    val vertexPoints: IntArray = IntArray(0),
    /** A betervezett pihenő és a távolsága az útvonal elejétől. */
    val stop: RestStop? = null,
    val stopAt: Double = 0.0,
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

/** Parkoló vagy pihenőhely; a `gates` a hozzá legközelebbi csúcsok az úthálózatban. */
class RestStop(val kind: SignKind, val x: Double, val z: Double, val gates: IntArray)

/** Pihenő az útvonal mentén, a saját oldalunkon. */
class StopAhead(val stop: RestStop, val at: Double, val detour: Double)

private const val CELL = 100.0
private const val STOP_CELL = 1000.0

/** Ennél közelebbi pihenőre már nem lehet nyugodtan lehajtani. */
private const val STOP_MIN_AHEAD = 150.0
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

/** Ennyivel messzebbi sáv is ugyanahhoz az úthoz tartozik. */
private const val GOAL_LANES = 8.0

/** Egy él közbenső pontja, ahol az útvonal véget ér; [before]: odáig az él hossza. */
internal class GoalEnd(val edge: Int, val segment: Int, val x: Float, val z: Float, val before: Double)

/** Tetszőleges pont: a hozzá legközelebbi sávok bármelyikén célba lehet érni. */
class Goal internal constructor(val x: Double, val z: Double, internal val ends: List<GoalEnd>) {
    /** Légvonalban mennyire vagyunk az útvonal lehetséges végpontjaitól. */
    fun distance(x: Double, z: Double): Double = ends.minOf { hypot(it.x - x, it.z - z) }
}

/** A `route4.bin` sávszintű, irányított úthálózat és az útvonalkeresés rajta (A*). */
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
    val stops: List<RestStop>,
) {
    val vertexCount: Int get() = vertexX.size
    val edgeCount: Int get() = from.size

    private val stopCells = stops.groupBy { detailKey(stopCell(it.x), stopCell(it.z)) }

    private fun stopCell(v: Double) = floor(v / STOP_CELL).toInt()

    private fun isFerry(e: Int) = flags[e] == FLAG_FERRY

    private val approaches = HashMap<Int, Approach>().also { map ->
        for (approach in approachList) for (v in approach.laneVertices) if (v >= 0) map[v] = approach
    }

    private val outStart = IntArray(vertexCount + 1)
    private val outEdges = IntArray(edgeCount)
    private val cells = HashMap<Long, IntList>()

    init {
        for (a in from) outStart[a + 1]++
        for (i in 1..vertexCount) outStart[i] += outStart[i - 1]
        val next = outStart.copyOf()
        for (e in 0 until edgeCount) outEdges[next[from[e]]++] = e
        for (e in 0 until edgeCount) {
            if (isFerry(e)) continue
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

    internal fun pointCount(e: Int) = first[e + 1] - first[e] + 2

    internal fun px(e: Int, i: Int): Float = when (i) {
        0 -> vertexX[from[e]]
        pointCount(e) - 1 -> vertexX[to[e]]
        else -> inner[2 * (first[e] + i - 1)]
    }

    internal fun pz(e: Int, i: Int): Float = when (i) {
        0 -> vertexZ[from[e]]
        pointCount(e) - 1 -> vertexZ[to[e]]
        else -> inner[2 * (first[e] + i - 1) + 1]
    }

    internal fun start(e: Int) = from[e]
    internal fun end(e: Int) = to[e]

    /** Komp vagy megfordulás. */
    internal fun isSpecial(e: Int) = flags[e] != 0.toByte()

    internal fun distance(v: Int, w: Int) = hypot(vertexX[v] - vertexX[w], vertexZ[v] - vertexZ[w])

    internal fun length(e: Int): Double {
        var sum = 0.0
        forEachSegment(e) { ax, az, bx, bz -> sum += hypot(bx - ax, bz - az) }
        return sum
    }

    internal inline fun forEachRoad(v: Int, block: (Int) -> Unit) {
        for (n in outStart[v] until outStart[v + 1]) if (!isSpecial(outEdges[n])) block(outEdges[n])
    }

    private inline fun forEachSegment(e: Int, block: (Float, Float, Float, Float) -> Unit) {
        for (i in 0 until pointCount(e) - 1) block(px(e, i), pz(e, i), px(e, i + 1), pz(e, i + 1))
    }

    /** Induló él: a kamion a `segment`. szakaszán, a (x, z) vetületi pontban áll. */
    private class Start(val edge: Int, val segment: Int, val x: Float, val z: Float, val cost: Double, val vertex: Int)

    private fun startAt(v: Int) = Start(-1, 0, vertexX[v], vertexZ[v], 0.0, v)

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
                        if (old == null || total < old.cost) best[e] = Start(e, i, sx.toFloat(), sz.toFloat(), total, to[e])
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
     * A menetirány szerint előttünk lévő legközelebbi [kind] jelzés távolsága bármelyik ágon, ha nincs útvonal.
     */
    fun nextSign(
        signs: RoadSigns,
        kind: SignKind,
        x: Double,
        z: Double,
        heading: Double,
        limit: Double = SIGN_WARNING_DISTANCE,
    ): Double? {
        val crossings = signs.near(x, z, limit + 50).filter { it.kind == kind }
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
                    positionOnSegment(ax, az, bx, bz, c)?.let { best = min(best, travelled + it) }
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

    /** A ponthoz legközelebbi, a fő hálózatban lévő sávok; null, ha másfél kilométeren belül nincs út. */
    fun goalAt(x: Double, z: Double): Goal? {
        for (radius in listOf(50.0, 200.0, 600.0, 1500.0)) {
            val best = HashMap<Int, Pair<Double, GoalEnd>>()
            for (cx in floor((x - radius) / CELL).toInt()..floor((x + radius) / CELL).toInt()) {
                for (cz in floor((z - radius) / CELL).toInt()..floor((z + radius) / CELL).toInt()) {
                    val list = cells[key(cx, cz)] ?: continue
                    for (n in 0 until list.size) {
                        val e = list[n]
                        if (e in best || flags[e] != 0.toByte()) continue
                        if (main[from[e]] != 1.toByte() || main[to[e]] != 1.toByte()) continue
                        var before = 0.0
                        var nearest = radius
                        for (i in 0 until pointCount(e) - 1) {
                            val ax = px(e, i).toDouble()
                            val az = pz(e, i).toDouble()
                            val dx = px(e, i + 1) - ax
                            val dz = pz(e, i + 1) - az
                            val len = hypot(dx, dz)
                            if (len == 0.0) continue
                            val t = (((x - ax) * dx + (z - az) * dz) / (len * len)).coerceIn(0.0, 1.0)
                            val sx = ax + t * dx
                            val sz = az + t * dz
                            val off = hypot(x - sx, z - sz)
                            if (off <= nearest) {
                                nearest = off
                                best[e] = off to GoalEnd(e, i, sx.toFloat(), sz.toFloat(), before + t * len)
                            }
                            before += len
                        }
                    }
                }
            }
            val closest = best.values.minOfOrNull { it.first } ?: continue
            // A szomszédos és a szembejövő sáv is jó; az osztott pálya túloldala már nem.
            return Goal(x, z, best.values.filter { it.first <= closest + GOAL_LANES }.map { it.second })
        }
        return null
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
        goal: Goal? = null,
    ): Route? {
        // Előbb a saját sávunkból; telephelyről vagy zsákutcából tágabb körben, végül bármely irányban.
        val attempts = listOf(SNAP_NEAR to false, SNAP_FAR to false, SNAP_FAR to true, SNAP_YARD to true)
        for ((radius, anyDirection) in attempts) {
            val sources = starts(x, z, heading, radius, anyDirection)
            if (sources.isNotEmpty()) search(sources, goalX, goalZ, gates, goal)?.let { return it }
        }
        return null
    }

    /** Útvonal egy tetszőleges pontig. */
    fun route(x: Double, z: Double, heading: Double, goal: Goal): Route? = route(x, z, heading, goal.x, goal.z, null, goal)

    /** Ha a cél ugyanazon az élen van előttünk, nem kell keresni. */
    private fun direct(sources: List<Start>, goal: Goal): Route? {
        var best: Route? = null
        for (s in sources) for (g in goal.ends) {
            if (s.edge != g.edge || g.segment < s.segment) continue
            if (g.segment == s.segment) {
                val ax = px(s.edge, s.segment)
                val az = pz(s.edge, s.segment)
                if (hypot(g.x - ax, g.z - az) <= hypot(s.x - ax, s.z - az)) continue
            }
            val points = FloatList()
            points.add(s.x, s.z)
            for (i in s.segment + 1..g.segment) points.add(px(s.edge, i), pz(s.edge, i))
            points.add(g.x, g.z)
            val array = points.toArray()
            val plain = Route(array, BooleanArray(array.size / 2 - 1), 0.0)
            val length = plain.along.last()
            if (length < (best?.length ?: Double.MAX_VALUE)) {
                best = Route(
                    array, plain.ferry, length, listOf(Maneuver(Action.ARRIVE, length)),
                    intArrayOf(s.vertex), intArrayOf(array.size / 2 - 1),
                )
            }
        }
        return best
    }

    private fun search(
        sources: List<Start>,
        goalX: Double,
        goalZ: Double,
        gateList: IntArray?,
        goal: Goal? = null,
    ): Route? {
        if (goal != null) direct(sources, goal)?.let { return it }
        // Tetszőleges pontnál a célhoz vezető élek kezdetéig keresünk, majd hozzávesszük az él elejét.
        val endAt = goal?.ends?.groupBy { from[it.edge] }?.mapValues { (_, ends) -> ends.minBy { it.before } }
        val gates = endAt?.keys?.toIntArray() ?: gateList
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
            val v = s.vertex
            if (s.cost < distance[v]) {
                distance[v] = s.cost.toFloat()
                previous[v] = -2 - i
                queue.add(distance[v] + heuristic(v), v)
            }
        }
        var reached = -1
        while (!queue.isEmpty) {
            val v = queue.poll()
            if (done[v]) continue
            done[v] = true
            if (isGoal(v)) {
                reached = v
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
        if (reached < 0) return null

        val path = ArrayList<Int>()
        var v = reached
        while (previous[v] >= 0) {
            path.add(previous[v])
            v = from[previous[v]]
        }
        path.reverse()
        val start = sources[-2 - previous[v]]
        val end = endAt?.get(reached)

        val points = FloatList()
        val ferry = ArrayList<Boolean>()
        points.add(start.x, start.z)
        fun append(e: Int, firstIndex: Int) {
            for (i in firstIndex until pointCount(e)) {
                points.add(px(e, i), pz(e, i))
                ferry.add(isFerry(e))
            }
        }
        if (start.edge >= 0) append(start.edge, start.segment + 1)
        // Hányadik pontnál kezdődik az egyes élek szakasza; az utolsó elem az útvonal vége.
        val startsAt = IntArray(path.size + 1)
        path.forEachIndexed { i, e ->
            startsAt[i] = ferry.size
            append(e, 1)
        }
        startsAt[path.size] = ferry.size
        // A cél élének csak az eleje kell; a kanyar, amellyel ráfordulunk, így is bekerül az utasítások közé.
        val whole = if (end == null) path else path + end.edge
        if (end != null) {
            for (i in 1..end.segment) {
                points.add(px(end.edge, i), pz(end.edge, i))
                ferry.add(false)
            }
            points.add(end.x, end.z)
            ferry.add(false)
        }
        val plain = Route(points.toArray(), ferry.toBooleanArray(), distance[reached] + (end?.before ?: 0.0))
        val vertices = IntArray(path.size + 1) { if (it == 0) start.vertex else to[path[it - 1]] }
        return Route(
            plain.points, plain.ferry, plain.length, maneuvers(whole, startsAt, plain), vertices, startsAt,
        )
    }

    /** Út hossza a cégtől a célig; null, ha nem ismert a cég kapuja vagy nincs út. */
    fun distanceFrom(company: Company, goalX: Double, goalZ: Double, gates: IntArray?): Double? {
        if (company.gates.isEmpty()) return null
        return search(company.gates.map { startAt(it) }, goalX, goalZ, gates)?.along?.last()
    }

    /** Útvonal a pihenő érintésével. */
    fun routeVia(
        x: Double,
        z: Double,
        heading: Double,
        stop: RestStop,
        goalX: Double,
        goalZ: Double,
        gates: IntArray?,
        goal: Goal? = null,
    ): Route? {
        val first = route(x, z, heading, stop.x, stop.z, stop.gates) ?: return null
        val second = search(listOf(startAt(first.vertices.last())), goalX, goalZ, gates, goal) ?: return null
        val offset = first.along.last()
        val points = first.size - 1
        return Route(
            points = first.points + second.points.copyOfRange(2, second.points.size),
            ferry = first.ferry + second.ferry,
            length = first.length + second.length,
            maneuvers = first.maneuvers.dropLast(1) +
                Maneuver(if (stop.kind == SignKind.REST_AREA) Action.REST_AREA else Action.PARKING, offset) +
                second.maneuvers.map { it.copy(at = it.at + offset, junctionAt = it.junctionAt + offset) },
            vertices = first.vertices + second.vertices.copyOfRange(1, second.vertices.size),
            vertexPoints = first.vertexPoints +
                IntArray(second.vertexPoints.size - 1) { second.vertexPoints[it + 1] + points },
            stop = stop,
            stopAt = offset,
        )
    }

    /**
     * Az első pihenő az útvonal hátralévő részén, amelyhez csak kis kitérő kell. A túloldali pihenők
     * azért esnek ki, mert azokhoz meg kellene fordulni.
     * @param wide ha közvetlenül az út mentén nincs, keressen távolabb is
     */
    fun stopAhead(route: Route, from: Double, skipped: Set<RestStop>, wide: Boolean): StopAhead? {
        firstStop(route, from, skipped, near = 250.0, maxDetour = 1200.0, limit = 1800.0)?.let { return it }
        return if (wide) firstStop(route, from, skipped, near = 1500.0, maxDetour = 6000.0, limit = 5000.0) else null
    }

    private fun firstStop(
        route: Route,
        from: Double,
        skipped: Set<RestStop>,
        near: Double,
        maxDetour: Double,
        limit: Double,
    ): StopAhead? {
        // Pihenő -> az útvonal hozzá legközelebbi pontjának távolsága az elejétől.
        val closest = LinkedHashMap<RestStop, DoubleArray>()
        for (i in 0 until route.size - 1) {
            if (route.along[i + 1] < from || route.ferry[i]) continue
            val ax = route.x(i).toDouble()
            val az = route.z(i).toDouble()
            val dx = route.x(i + 1) - ax
            val dz = route.z(i + 1) - az
            val len = hypot(dx, dz)
            if (len == 0.0) continue
            for (cx in stopCell(min(ax, ax + dx) - near)..stopCell(max(ax, ax + dx) + near)) {
                for (cz in stopCell(min(az, az + dz) - near)..stopCell(max(az, az + dz) + near)) {
                    for (stop in stopCells[detailKey(cx, cz)] ?: continue) {
                        if (stop in skipped) continue
                        val t = (((stop.x - ax) * dx + (stop.z - az) * dz) / (len * len)).coerceIn(0.0, 1.0)
                        val distance = hypot(stop.x - ax - t * dx, stop.z - az - t * dz)
                        if (distance > near) continue
                        val best = closest.getOrPut(stop) { doubleArrayOf(Double.MAX_VALUE, 0.0) }
                        if (distance < best[0]) {
                            best[0] = distance
                            best[1] = route.along[i] + t * len
                        }
                    }
                }
            }
        }
        val alongOf = HashMap<Int, Double>()
        for (i in route.vertices.indices) {
            val along = route.along[route.vertexPoints[i]]
            if (along >= from + STOP_MIN_AHEAD) alongOf.putIfAbsent(route.vertices[i], along)
        }
        for ((stop, place) in closest.entries.sortedBy { it.value[1] }) {
            detourTo(stop, place[1], alongOf, limit)?.let { if (it.detour <= maxDetour) return it }
        }
        return null
    }

    /** Lehajtás az útvonalról a pihenőhöz, majd vissza rá: mennyivel hosszabb így az út? */
    private fun detourTo(stop: RestStop, closest: Double, alongOf: Map<Int, Double>, limit: Double): StopAhead? {
        var at = -1.0
        var gate = -1
        spread(alongOf.filterValues { it > closest - limit && it < closest + limit }, closest + limit) { v, distance ->
            if (v in stop.gates) {
                at = distance
                gate = v
            }
            gate < 0
        }
        if (gate < 0) return null
        var detour = Double.MAX_VALUE
        spread(mapOf(gate to 0.0), limit) { v, distance ->
            alongOf[v]?.let { detour = min(detour, at + distance - it) }
            true
        }
        return if (detour == Double.MAX_VALUE) null else StopAhead(stop, at, max(0.0, detour))
    }

    /** Bejárás a kiinduló csúcsokból, növekvő távolság szerint, amíg a [visit] igazat ad. */
    private inline fun spread(sources: Map<Int, Double>, limit: Double, visit: (Int, Double) -> Boolean) {
        val reached = HashMap(sources)
        val done = HashSet<Int>()
        val queue = MinQueue()
        for ((v, distance) in sources) queue.add(distance.toFloat(), v)
        while (!queue.isEmpty) {
            val v = queue.poll()
            if (!done.add(v)) continue
            val distance = reached.getValue(v)
            if (distance > limit || !visit(v, distance)) break
            for (n in outStart[v] until outStart[v + 1]) {
                val e = outEdges[n]
                if (flags[e] != 0.toByte()) continue
                val next = distance + cost[e]
                if (next < (reached[to[e]] ?: Double.MAX_VALUE)) {
                    reached[to[e]] = next
                    queue.add(next.toFloat(), to[e])
                }
            }
        }
    }

    private fun maneuvers(path: List<Int>, startsAt: IntArray, route: Route): List<Maneuver> {
        val along = route.along
        // Utasítás és az útvonal hozzá tartozó élei.
        val found = ArrayList<Pair<IntRange, Maneuver>>()
        var i = 0
        while (i < path.size) {
            val e = path[i]
            val here = along[startsAt[i]]
            if (isFerry(e)) found.add(i..i to Maneuver(Action.FERRY, here))
            if (flags[e] == FLAG_U_TURN) found.add(i..i to Maneuver(Action.U_TURN, here, angle = 180))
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
                    found.add(i..j to Maneuver(exit.action, here + exit.offset, here, exit.number, exit.angle, lanes))
                    passed = j - i + 1
                    break@search
                }
            }
            i += passed
        }
        for (ring in RingFinder(this).along(path, startsAt, route)) {
            val parts = found.filter { it.first.first <= ring.first.last && it.first.last >= ring.first.first }
            // Az egyetlen elemből álló körforgalmat a térképfájl is ismeri.
            if (parts.any { it.second.action == Action.ROUNDABOUT }) continue
            found.removeAll(parts)
            found.add(ring)
        }
        val arrival = along.last()
        val result = found.map { it.second }.sortedBy { it.at }.toMutableList()
        result.removeAll { it.at > arrival }
        result.add(Maneuver(Action.ARRIVE, arrival))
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
        /** A már kitömörített `route4.bin` beolvasása. */
        fun read(stream: InputStream): RoadGraph {
            val input = DataInputStream(stream)
            val magic = ByteArray(4).also { input.readFully(it) }
            require(String(magic) == "ENRG") { "Nem útvonalfájl" }
            require(input.readInt() == 4) { "Ismeretlen útvonalfájl-verzió" }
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
            val stops = List(input.readInt()) {
                val kind = SignKind.entries[input.readUnsignedByte() - 1]
                val x = input.readInt() / 10.0
                val z = input.readInt() / 10.0
                RestStop(kind, x, z, IntArray(input.readUnsignedByte()) { input.readInt() })
            }
            return RoadGraph(vx, vz, main, from, to, cost, flags, first, inner, approaches, companies, stops)
        }
    }
}

internal class IntList {
    private var data = IntArray(4)
    var size = 0
        private set

    operator fun get(i: Int) = data[i]

    fun addUnlessLast(value: Int) {
        if (size == 0 || data[size - 1] != value) add(value)
    }

    fun toArray(): IntArray = data.copyOf(size)

    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }
}

internal class FloatList {
    private var data = FloatArray(1024)
    var size = 0
        private set

    fun clear() {
        size = 0
    }

    fun add(a: Float, b: Float) {
        if (size + 2 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = a
        data[size++] = b
    }

    fun toArray() = data.copyOf(size)
}

/** Egyszerű bináris kupac (prioritás, csúcs) párokkal, dobozolás nélkül. */
internal class MinQueue(capacity: Int = 1024) {
    private var keys = FloatArray(capacity)
    private var values = IntArray(capacity)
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
