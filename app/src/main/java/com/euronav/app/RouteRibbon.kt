package com.euronav.app

import kotlin.math.cos
import kotlin.math.hypot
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
