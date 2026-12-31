package com.euronav.app

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.hypot

/** A sorrend a `signs2.bin` fajtáinak számozása (1-től). A pihenőhelyen tankolni is lehet. */
enum class SignKind { TRAFFIC_LIGHT, LEVEL_CROSSING, PARKING, REST_AREA }

class RoadSign(val kind: SignKind, val x: Double, val z: Double)

/** Ennyivel az átjáró előtt jön a figyelmeztetés. */
const val CROSSING_WARNING_DISTANCE = 600.0

/** Az átjáró közepe ennél közelebb van a saját sávunkhoz, ha tényleg áthaladunk rajta. */
private const val ON_ROAD = 14.0

private const val SIGN_CELL = 1000.0

/** Jelzőlámpák, vasúti átjárók, parkolók és pihenőhelyek a `signs2.bin` fájlból. */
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
            require(String(magic) == "ENRS" && input.readInt() == 1) { "Nem jelzésfájl" }
            return RoadSigns(
                List(input.readInt()) {
                    val kind = SignKind.entries[input.readUnsignedByte() - 1]
                    RoadSign(kind, input.readInt() / 10.0, input.readInt() / 10.0)
                },
            )
        }
    }
}

/**
 * A következő átjáró távolsága az útvonalon, ha [limit]-en belül van.
 * @param from az a szakasz, ahol a kamion jár
 * @param along az útvonal elejétől megtett távolság
 */
fun Route.nextCrossing(signs: RoadSigns, from: Int, along: Double, limit: Double = CROSSING_WARNING_DISTANCE): Double? {
    if (from >= size - 1) return null
    val crossings = signs.near(x(from).toDouble(), z(from).toDouble(), limit + 300)
        .filter { it.kind == SignKind.LEVEL_CROSSING }
    if (crossings.isEmpty()) return null
    for (i in from until size - 1) {
        if (this.along[i] - along > limit) return null
        if (ferry[i]) return null
        val distance = crossings.mapNotNull {
            positionOnSegment(x(i), z(i), x(i + 1), z(i + 1), it.x, it.z)
        }.map { this.along[i] + it - along }.filter { it in 0.0..limit }.minOrNull()
        if (distance != null) return distance
    }
    return null
}

/** A pont vetülete a szakasz elejétől mérve, ha a szakasz az átjárón halad át. */
fun positionOnSegment(ax: Float, az: Float, bx: Float, bz: Float, x: Double, z: Double): Double? {
    val dx = (bx - ax).toDouble()
    val dz = (bz - az).toDouble()
    val length = hypot(dx, dz)
    if (length == 0.0) return null
    val t = (((x - ax) * dx + (z - az) * dz) / (length * length)).coerceIn(0.0, 1.0)
    return if (hypot(x - ax - t * dx, z - az - t * dz) <= ON_ROAD) t * length else null
}
