package com.euronav.app

import kotlin.math.hypot

/** E fölött tekintjük úgy, hogy tankoltunk; a küszöb fölött jóval, hogy ne váltogasson. */
private const val REFUELED_PERCENT = 25

/** Ha az első figyelmeztetés után sem tankoltunk, ennyinél még egyszer szólunk. */
private const val CRITICAL_PERCENT = 5

/** Ennyi légvonalban közeli kutat vizsgálunk meg valódi útvonallal. */
private const val FUEL_CANDIDATES = 25

/** Mikor kell kutat keresni, és mikor végeztünk a tankolással. */
class FuelAdvisor {
    /** 0: nem szóltunk, 1: szóltunk, 2: a végső figyelmeztetés is megvolt. */
    private var warned = 0

    /** Igaz, ha most kell kutat tervezni; addig ismétli, amíg a [done] meg nem erősíti. */
    fun needsStation(t: Telemetry): Boolean {
        val percent = fuelPercent(t) ?: return false
        return isFuelLow(t) && (warned == 0 || (warned == 1 && percent < CRITICAL_PERCENT))
    }

    fun done(t: Telemetry) {
        warned = if ((fuelPercent(t) ?: 100) < CRITICAL_PERCENT) 2 else 1
    }

    /** Tankolás nélkül hagytuk el a kutat; ha továbbra is kevés az üzemanyag, újra keresünk. */
    fun passed() {
        warned = 0
    }

    fun refueled(t: Telemetry): Boolean {
        val full = !isFuelLow(t) && (fuelPercent(t) ?: 0) >= REFUELED_PERCENT
        if (full) warned = 0
        return full
    }
}

/**
 * A legjobb kút: közel van az úton mérve, és a további út felé kevés kerülővel jár. Így nem a hátunk mögötti,
 * légvonalban közeli kutat kapjuk, ha ahhoz messze kellene visszafordulni.
 * @param end az útvonal vége, ahová tankolás után megyünk; null, ha nincs
 */
fun nearestStation(
    graph: RoadGraph,
    places: List<Place>,
    x: Double,
    z: Double,
    heading: Double,
    end: Pair<Double, Double>?,
): Place? {
    var best: Place? = null
    var bestScore = Double.MAX_VALUE
    val near = places.filter { it.kind == PlaceKind.FUEL }
        .sortedBy { hypot(it.x - x, it.z - z) }.take(FUEL_CANDIDATES)
    for (place in near) {
        if (hypot(place.x - x, place.z - z) >= bestScore) break // a többi már biztosan messzebb van
        val length = graph.goalAt(place.x, place.z)?.let { graph.route(x, z, heading, it) }?.length ?: continue
        val detour = if (end == null) {
            0.0
        } else {
            length + hypot(end.first - place.x, end.second - place.z) - hypot(end.first - x, end.second - z)
        }
        val score = length + maxOf(detour, 0.0)
        if (score < bestScore) {
            best = place
            bestScore = score
        }
    }
    return best
}

/** Egy kimondandó üzenet a tankolásról; a [number] különbözteti meg az azonosakat. */
data class FuelNotice(val number: Int, val percent: Int, val found: Boolean) {
    val text: String
        get() = "Fogytán az üzemanyag, $percent százalék van a tankban. " +
            if (found) "A legközelebbi kúthoz vezetlek." else "Nem találtam elérhető kutat a közelben."
}
