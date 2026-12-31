package com.euronav.app

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Hol tart a kamion az útvonalon: a `segment`. szakaszon, `distance` távolságra tőle. */
data class Progress(
    val segment: Int,
    val distance: Double,
    val wrongWay: Boolean,
    /** Megtett út az útvonal elejétől. */
    val along: Double = 0.0,
)

private const val LOOK_BACK = 5
private const val LOOK_AHEAD = 60
const val OFF_ROUTE_DISTANCE = 30.0

/** A legközelebbi szakasz az előző helyzet környékén; ha onnan messze van, az egész útvonalon. */
fun Route.progress(previousSegment: Int, x: Double, z: Double, heading: Double): Progress {
    fun search(range: IntRange): Progress {
        var best = Progress(previousSegment, Double.MAX_VALUE, false)
        for (i in range) {
            val ax = this.x(i).toDouble()
            val az = this.z(i).toDouble()
            val dx = this.x(i + 1) - ax
            val dz = this.z(i + 1) - az
            val len = hypot(dx, dz)
            if (len == 0.0) continue
            val t = (((x - ax) * dx + (z - az) * dz) / (len * len)).coerceIn(0.0, 1.0)
            val distance = hypot(x - ax - t * dx, z - az - t * dz)
            if (distance < best.distance) {
                val along = (dx * sin(heading) - dz * cos(heading)) / len
                best = Progress(i, distance, along < -0.3, this.along[i] + t * len)
            }
        }
        return best
    }
    val last = size - 2
    val near = search((previousSegment - LOOK_BACK).coerceAtLeast(0)..(previousSegment + LOOK_AHEAD).coerceAtMost(last))
    return if (near.distance <= OFF_ROUTE_DISTANCE) near else search(0..last)
}
