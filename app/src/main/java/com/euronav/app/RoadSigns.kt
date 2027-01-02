package com.euronav.app

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A sorrend a `signs3.bin` fajtáinak számozása (1-től). A pihenőhelyen tankolni is lehet. */
enum class SignKind { TRAFFIC_LIGHT, LEVEL_CROSSING, PARKING, REST_AREA, SPEED_CAMERA }

/** @param heading a jelzett menetirány radiánban, északtól az óramutató járása szerint; null: mindkét irány */
class RoadSign(val kind: SignKind, val x: Double, val z: Double, val heading: Double? = null) {
    /** Erre a menetirányra vonatkozik-e. */
    fun applies(dx: Double, dz: Double): Boolean {
        val towards = heading ?: return true
        return dx * sin(towards) - dz * cos(towards) > 0.5 * hypot(dx, dz)
    }

    /** A szemből jövőkre vonatkozik, ha [truckHeading] irányba haladunk. */
    fun facesAway(truckHeading: Double): Boolean = heading != null && cos(heading - truckHeading) < -0.5
}

/** Ennyivel az átjáró, illetve a kamera előtt jön a figyelmeztetés. */
const val SIGN_WARNING_DISTANCE = 600.0

/** Az átjáró közepe ennél közelebb van a saját sávunkhoz, ha tényleg áthaladunk rajta. */
private const val ON_ROAD = 14.0

/** A kamera az út szélén áll: többsávos úton a belső sávból ennyire is lehet. */
private const val CAMERA_ON_ROAD = 18.0

private const val SIGN_CELL = 1000.0

/** Jelzőlámpák, vasúti átjárók, parkolók és pihenőhelyek a `signs3.bin` fájlból. */
class RoadSigns(val all: List<RoadSign>) {
    private val cells = all.groupBy { key(it.x, it.z) }

    private fun key(x: Double, z: Double) = (x / SIGN_CELL).toInt() to (z / SIGN_CELL).toInt()

    fun near(x: Double, z: Double, radius: Double): List<RoadSign> {
        val result = ArrayList<RoadSign>()
        for (cx in ((x - radius) / SIGN_CELL).toInt()..((x + radius) / SIGN_CELL).toInt()) {
            for (cz in ((z - radius) / SIGN_CELL).toInt()..((z + radius) / SIGN_CELL).toInt()) {
                cells[cx to cz]?.filterTo(result) { abs(it.x - x) <= radius && abs(it.z - z) <= radius }
            }
        }
        return result
    }

    companion object {
        fun read(stream: InputStream): RoadSigns {
            val input = DataInputStream(stream)
            val magic = ByteArray(4).also { input.readFully(it) }
            require(String(magic) == "ENRS" && input.readInt() == 2) { "Nem jelzésfájl" }
            return RoadSigns(
                List(input.readInt()) {
                    val kind = SignKind.entries[input.readUnsignedByte() - 1]
                    val x = input.readInt() / 10.0
                    val z = input.readInt() / 10.0
                    val degrees = input.readShort().toInt()
                    RoadSign(kind, x, z, if (degrees < 0) null else Math.toRadians(degrees.toDouble()))
                },
            )
        }
    }
}

/**
 * A következő [kind] fajtájú jelzés (átjáró, kamera) távolsága az útvonalon, ha [limit]-en belül van.
 * @param from az a szakasz, ahol a kamion jár
 * @param along az útvonal elejétől megtett távolság
 */
fun Route.nextSign(
    signs: RoadSigns,
    kind: SignKind,
    from: Int,
    along: Double,
    limit: Double = SIGN_WARNING_DISTANCE,
): Double? {
    if (from >= size - 1) return null
    val wanted = signs.near(x(from).toDouble(), z(from).toDouble(), limit + 300)
        .filter { it.kind == kind }
    if (wanted.isEmpty()) return null
    for (i in from until size - 1) {
        if (this.along[i] - along > limit) return null
        if (ferry[i]) return null
        val distance = wanted.mapNotNull {
            positionOnSegment(x(i), z(i), x(i + 1), z(i + 1), it)
        }.map { this.along[i] + it - along }.filter { it in 0.0..limit }.minOrNull()
        if (distance != null) return distance
    }
    return null
}

/** A jelzés vetülete a szakasz elejétől mérve, ha a szakasz ott halad el, a jelzett irányban. */
fun positionOnSegment(ax: Float, az: Float, bx: Float, bz: Float, sign: RoadSign): Double? {
    val dx = (bx - ax).toDouble()
    val dz = (bz - az).toDouble()
    val length = hypot(dx, dz)
    if (length == 0.0 || !sign.applies(dx, dz)) return null
    val x = sign.x
    val z = sign.z
    val t = (((x - ax) * dx + (z - az) * dz) / (length * length)).coerceIn(0.0, 1.0)
    val reach = if (sign.kind == SignKind.SPEED_CAMERA && sign.heading != null) CAMERA_ON_ROAD else ON_ROAD
    return if (hypot(x - ax - t * dx, z - az - t * dz) <= reach) t * length else null
}

/** Új jelzés került-e elénk: most bukkant fel, vagy az előzőt elhagyva a távolság visszaugrott. */
fun isAnotherSign(before: Double?, now: Double?): Boolean = now != null && (before == null || now > before + 60)
