package com.euronav.app

/** NONE: van még idő; WARN: lejár, de a fuvar előbb kész; PLAN: pihenőt kell az útvonalba tenni. */
enum class RestNeed { NONE, WARN, PLAN }

/** Ennyi vezetési időnél (perc) kezdünk foglalkozni a pihenővel. */
const val REST_NOTICE_MINUTES = 120.0

/** Ha már terveztünk pihenőt, csak ekkora tartalékkal mondunk le róla, hogy ne váltogasson. */
private const val KEEP_PLAN_MARGIN = 10.0

/** Egy játékbeli méter ennyi „térképes” méter a játék kijelzőin. */
const val MAP_SCALE = 19.0

/** Ennyi játékbeli perc vezetés után már biztosan csökkennie kellett volna. */
private const val REST_FROZEN_MINUTES = 15

/**
 * Az 1.60-as játék óta a kötelező pihenő külön kikapcsolható; ekkor a hátralévő idő egy értéken áll.
 * Az álló számot félrevezető volna kiírni.
 */
class RestWatch {
    private var rest = -1.0
    private var minute = -1
    private var driven = 0

    fun check(telemetry: Telemetry): Telemetry {
        val now = gameMinutes(telemetry.gameTime) ?: return telemetry
        if (telemetry.restMinutes != rest) {
            rest = telemetry.restMinutes
            driven = 0
        } else if (minute >= 0 && telemetry.speedKmh > 5 && !telemetry.paused) {
            // Kompnál, alvásnál nagyot ugrik az óra: az nem vezetés.
            val passed = (now - minute + 1440) % 1440
            if (passed <= 3) driven += passed
        }
        minute = now
        return if (rest > 0 && driven >= REST_FROZEN_MINUTES) telemetry.copy(restCounted = false) else telemetry
    }
}

class RestAdvisor {
    private var seen = false
    private var planning = false

    /** @param finishMinutes ennyi vezetés van még a fuvar végéig; null, ha nem tudható */
    fun need(restMinutes: Double, finishMinutes: Double?): RestNeed {
        // Kikapcsolt fáradtságnál végig nulla érkezik: akkor nincs teendő.
        if (restMinutes > 0) seen = true
        if (!seen || restMinutes > REST_NOTICE_MINUTES) {
            planning = false
            return RestNeed.NONE
        }
        val margin = if (planning) KEEP_PLAN_MARGIN else 0.0
        planning = finishMinutes == null || finishMinutes > restMinutes - margin
        return if (planning) RestNeed.PLAN else RestNeed.WARN
    }
}

/** Játékbeli vezetési idő percben ekkora (valós méterben mért) útra, a játék GPS-ének átlagával. */
fun driveMinutes(meters: Double, telemetry: Telemetry): Double {
    val average = if (telemetry.routeMeters > 1000 && telemetry.routeSeconds > 60) {
        (telemetry.routeMeters / telemetry.routeSeconds * 3.6).coerceIn(40.0, 85.0)
    } else {
        65.0
    }
    return meters * MAP_SCALE / 1000 / average * 60
}
