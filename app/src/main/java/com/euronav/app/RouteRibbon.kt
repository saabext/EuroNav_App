package com.euronav.app

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin

/** Az útvonal egy látható, folyamatos darabja a talajon: (jobbra, előre) párok képpontban a nézet közepétől. */
class RoutePiece(val points: FloatArray, val ferry: Boolean) {
    val size: Int get() = points.size / 2
}

/** Ennél közelebbi, már a kamion mögé került pontot kihagyunk az elejéről (méter). */
private const val BEHIND_TRUCK = 15.0

/** Az útvonal hátralévő részének látható darabjai a kamiontól. */
fun visibleRoute(
    route: Route,
    segment: Int,
    truck: Pose,
    centerX: Double,
    centerZ: Double,
    bearing: Double,
    unitsPerPx: Double,
    view: Perspective,
    minStep: Float,
): List<RoutePiece> {
    val c = cos(bearing)
    val s = sin(bearing)
    val nearest = -view.behind * 1.3f
    val farthest = view.ahead
    val side = view.halfWidth(view.ahead) * 1.2f
    val result = ArrayList<RoutePiece>()
    val run = FloatList()
    var runFerry = false

    fun finish() {
        if (run.size >= 4) result.add(RoutePiece(run.toArray(), runFerry))
        run.clear()
    }

    fun right(x: Double, z: Double) = (((x - centerX) * c + (z - centerZ) * s) / unitsPerPx).toFloat()
    fun forward(x: Double, z: Double) = (((x - centerX) * s - (z - centerZ) * c) / unitsPerPx).toFloat()

    var first = segment + 1
    val headX = sin(truck.heading)
    val headZ = -cos(truck.heading)
    while (first < route.size - 1) {
        val dx = route.x(first) - truck.x
        val dz = route.z(first) - truck.z
        if (dx * headX + dz * headZ > 0 || hypot(dx, dz) > BEHIND_TRUCK) break
        first++
    }
    var ar = right(truck.x, truck.z)
    var af = forward(truck.x, truck.z)
    for (i in first until route.size) {
        val x = route.x(i).toDouble()
        val z = route.z(i).toDouble()
        val br = right(x, z)
        val bf = forward(x, z)
        val ferry = route.ferry[i - 1]
        val outside = (af < nearest && bf < nearest) || (af > farthest && bf > farthest) ||
            (ar < -side && br < -side) || (ar > side && br > side)
        if (outside) {
            finish()
        } else {
            val sameRun = run.size > 0 && ferry == runFerry
            // Az egymásra torlódó pontokat kihagyjuk, de az irányt tartó utolsót nem.
            if (sameRun && i < route.size - 1 && hypot(br - ar, bf - af) < minStep) continue
            // A mélységben kilógó szakaszt elvágjuk: a kamera mögött nem vetíthető.
            var from = 0f
            var to = 1f
            val df = bf - af
            if (df != 0f) {
                val t0 = (nearest - af) / df
                val t1 = (farthest - af) / df
                from = maxOf(0f, minOf(t0, t1))
                to = minOf(1f, maxOf(t0, t1))
            }
            if (!sameRun || from > 0f) {
                finish()
                runFerry = ferry
                run.add(ar + (br - ar) * from, af + df * from)
            }
            run.add(ar + (br - ar) * to, af + df * to)
            if (to < 1f) finish()
        }
        ar = br
        af = bf
    }
    finish()
    return result
}

/**
 * A vonal két széle a képernyőn, körbejárva. A szélesség a talajon értendő, ezért a távolban
 * magától elkeskenyedik.
 */
fun RoutePiece.ribbon(halfWidth: Float, view: Perspective): FloatArray {
    val n = size
    val out = FloatArray(4 * n)
    for (i in 0 until n) {
        val before = if (i == 0) 0 else i - 1
        val after = if (i == n - 1) n - 1 else i + 1
        var inR = points[2 * i] - points[2 * before]
        var inF = points[2 * i + 1] - points[2 * before + 1]
        var outR = points[2 * after] - points[2 * i]
        var outF = points[2 * after + 1] - points[2 * i + 1]
        val inL = hypot(inR, inF)
        val outL = hypot(outR, outF)
        if (inL > 0f) { inR /= inL; inF /= inL }
        if (outL > 0f) { outR /= outL; outF /= outL }
        if (inL == 0f) { inR = outR; inF = outF }
        if (outL == 0f) { outR = inR; outF = inF }
        var nr = -(inF + outF)
        var nf = inR + outR
        val length = hypot(nr, nf)
        if (length < 0.01f) { nr = -inF; nf = inR } else { nr /= length; nf /= length }
        // A törésben a külső él kijjebb kerül, de hegyes kanyarban se nyúljon el.
        val stretch = halfWidth / (nr * -inF + nf * inR).coerceIn(0.6f, 1f)
        val r = points[2 * i]
        val f = points[2 * i + 1]
        out[2 * i] = view.screenX(r + nr * stretch, f + nf * stretch)
        out[2 * i + 1] = view.screenY(f + nf * stretch)
        val j = 2 * n - 1 - i
        out[2 * j] = view.screenX(r - nr * stretch, f - nf * stretch)
        out[2 * j + 1] = view.screenY(f - nf * stretch)
    }
    return out
}

/** Egy irányjelző nyíl helye az útvonalon és az út iránya ott (egységvektor), a talajon. */
class RouteMark(val right: Float, val forward: Float, val dirRight: Float, val dirForward: Float)

/**
 * Az útvonalra rajzolt irányjelzők a kamion előtt. Az úthoz rögzítettek: a kamion halad el mellettük.
 * @param spacing nagyjából ekkora közökkel (méter); kettes léptékre kerekítve, hogy nagyításkor se csússzanak
 */
fun routeMarks(
    route: Route,
    segment: Int,
    truck: Pose,
    centerX: Double,
    centerZ: Double,
    bearing: Double,
    unitsPerPx: Double,
    view: Perspective,
    spacing: Double,
): List<RouteMark> {
    if (segment >= route.size - 1) return emptyList()
    val c = cos(bearing)
    val s = sin(bearing)
    val step = 2.0.pow(round(ln(spacing) / ln(2.0)))
    val from = route.along[segment] + hypot(truck.x - route.x(segment), truck.z - route.z(segment))
    val result = ArrayList<RouteMark>()
    var i = segment
    var at = ceil((from + spacing * 0.9) / step) * step
    val until = from + view.height * 1.6 * unitsPerPx
    while (at < until && at < route.along.last()) {
        while (i < route.size - 2 && route.along[i + 1] < at) i++
        val length = route.along[i + 1] - route.along[i]
        if (length > 0 && !route.ferry[i]) {
            val t = (at - route.along[i]) / length
            val dx = (route.x(i + 1) - route.x(i)) / length
            val dz = (route.z(i + 1) - route.z(i)) / length
            val x = (route.x(i) + dx * t * length - centerX) / unitsPerPx
            val z = (route.z(i) + dz * t * length - centerZ) / unitsPerPx
            val right = (x * c + z * s).toFloat()
            val forward = (x * s - z * c).toFloat()
            if (view.isVisible(right, forward, 0f, view.height)) {
                result.add(RouteMark(right, forward, (dx * c + dz * s).toFloat(), (dx * s - dz * c).toFloat()))
            }
        }
        at += step
    }
    return result
}

/** A már megtett út vége a kamion mögött, [length] méter hosszan; null, ha nem az útvonalon állunk. */
fun routeTail(
    route: Route,
    segment: Int,
    truck: Pose,
    centerX: Double,
    centerZ: Double,
    bearing: Double,
    unitsPerPx: Double,
    length: Double,
): RoutePiece? {
    if (segment >= route.size || route.ferry.getOrElse(segment) { false }) return null
    val points = FloatList()
    fun add(x: Double, z: Double) {
        val dx = (x - centerX) / unitsPerPx
        val dz = (z - centerZ) / unitsPerPx
        points.add((dx * cos(bearing) + dz * sin(bearing)).toFloat(), (dx * sin(bearing) - dz * cos(bearing)).toFloat())
    }
    add(truck.x, truck.z)
    var x = truck.x
    var z = truck.z
    var left = length
    var i = segment
    val headX = sin(truck.heading)
    val headZ = -cos(truck.heading)
    while (i >= 0 && left > 0) {
        val dx = route.x(i) - x
        val dz = route.z(i) - z
        val step = hypot(dx, dz)
        // Az útvonal eleje előtt, vagy a kamion elé csúszott pontnál nincs mit húzni.
        if (i == segment && step > 0.5 && dx * headX + dz * headZ > 0) {
            i--
            continue
        }
        if (step > 0.5) {
            val share = minOf(1.0, left / step)
            x += dx * share
            z += dz * share
            add(x, z)
            left -= step
        }
        i--
    }
    return if (points.size >= 4) RoutePiece(points.toArray(), false) else null
}
