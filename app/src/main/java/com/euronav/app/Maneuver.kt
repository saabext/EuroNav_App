package com.euronav.app

import kotlin.math.roundToInt

/** Utasítások; a sorrend megegyezik a tools/graph/turns.py kódjaival. */
enum class Action(val text: String) {
    STRAIGHT("Tovább egyenesen"),
    SLIGHT_LEFT("Enyhén balra"),
    LEFT("Fordulj balra"),
    SHARP_LEFT("Fordulj élesen balra"),
    SLIGHT_RIGHT("Enyhén jobbra"),
    RIGHT("Fordulj jobbra"),
    SHARP_RIGHT("Fordulj élesen jobbra"),
    KEEP_LEFT("Tarts balra"),
    KEEP_RIGHT("Tarts jobbra"),
    EXIT_LEFT("Hajts le balra"),
    EXIT_RIGHT("Hajts le jobbra"),
    ROUNDABOUT("Körforgalom"),
    U_TURN("Fordulj vissza"),
    FERRY("Szállj fel a kompra"),
    ARRIVE("Megérkezés"),
    PARKING("Pihenő: parkoló"),
    REST_AREA("Pihenő: pihenőhely"),
}

/** A nyíl iránya fokban, jobbra pozitív. */
fun arrowAngle(action: Action): Int = when (action) {
    Action.U_TURN -> -180
    Action.SHARP_LEFT -> -135
    Action.LEFT -> -90
    Action.SLIGHT_LEFT, Action.KEEP_LEFT, Action.EXIT_LEFT -> -40
    Action.SLIGHT_RIGHT, Action.KEEP_RIGHT, Action.EXIT_RIGHT -> 40
    Action.RIGHT -> 90
    Action.SHARP_RIGHT -> 135
    else -> 0
}

/** Egy sáv nyilai és az, hogy a tervezett útvonalhoz jó-e. Üres nyíllista: a sávból nincs továbbút. */
data class Lane(val arrows: List<Action>, val good: Boolean)

/**
 * @param at az útvonal elejétől mért távolság, ahol a manőver kezdődik
 * @param junctionAt a kereszteződés eleje; eddig kell a jó sávba kerülni
 * @param angle a haladási irány változása fokban, jobbra pozitív
 */
data class Maneuver(
    val action: Action,
    val at: Double,
    val junctionAt: Double = at,
    val exitNumber: Int = 0,
    val angle: Int = 0,
    val lanes: List<Lane> = emptyList(),
) {
    val text: String
        get() = if (action == Action.ROUNDABOUT) "Körforgalom, $exitNumber. kijárat" else action.text

    /** Csak akkor érdemes sávot mutatni, ha nem mindegy, melyikben haladunk. */
    val needsLane: Boolean get() = lanes.size > 1 && lanes.any { !it.good } && lanes.any { it.good }
}

/** Amit a felső sáv mutat. */
data class Guidance(
    val next: Maneuver,
    val distance: Double,
    /** A következő utáni irányváltás, ha szorosan követi. */
    val then: Maneuver?,
    /** A legközelebbi kereszteződés, ahol számít a sáv; ez lehet egy egyenes áthaladás is. */
    val laneChoice: Maneuver?,
    val laneDistance: Double,
)

private const val LANES_VISIBLE = 1000.0
private const val THEN_WITHIN = 300.0

/** @param along az útvonal elejétől megtett távolság */
fun guidance(maneuvers: List<Maneuver>, along: Double): Guidance? {
    val ahead = maneuvers.filter { it.at >= along }
    val turns = ahead.filter { it.action != Action.STRAIGHT }
    val next = turns.firstOrNull() ?: return null
    val then = turns.getOrNull(1)?.takeIf { it.at - next.at <= THEN_WITHIN && it.action != Action.ARRIVE }
    val lane = ahead.firstOrNull { it.needsLane && it.at <= next.at && it.junctionAt - along <= LANES_VISIBLE }
    return Guidance(next, next.at - along, then, lane, ((lane?.junctionAt ?: along) - along).coerceAtLeast(0.0))
}

fun formatDistance(meters: Double): String = when {
    meters < 15 -> "Most"
    meters < 1000 -> "${(meters / 10).roundToInt() * 10} m"
    meters < 10_000 -> "%.1f km".format(java.util.Locale.ROOT, meters / 1000).replace('.', ',')
    else -> "${(meters / 1000).roundToInt()} km"
}
