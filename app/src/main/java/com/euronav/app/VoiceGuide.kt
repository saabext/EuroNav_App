package com.euronav.app

import kotlin.math.abs
import kotlin.math.roundToInt

/** Mit mondjon ki az alkalmazás. */
enum class VoiceMode(val symbol: String, val label: String) {
    ALL("🔊", "Minden hang"),
    WARNINGS("🔔", "Csak figyelmeztetések"),
    MUTE("🔇", "Némítva"),
}

/** @param urgent azonnal el kell hangzania, a még sorban álló mondatok helyett */
data class Phrase(val text: String, val urgent: Boolean = false)

private val ORDINALS = listOf("első", "második", "harmadik", "negyedik", "ötödik", "hatodik", "hetedik", "nyolcadik")
private val COUNTS = listOf("", "", "két", "három", "négy", "öt", "hat")

/** Az utasítás úgy, ahogy a „300 méter múlva” vagy a „most” után folytatódik. */
private fun instruction(m: Maneuver, pickup: Boolean): String = when (m.action) {
    Action.STRAIGHT -> "haladj tovább egyenesen"
    Action.SLIGHT_LEFT -> "tarts enyhén balra"
    Action.LEFT -> "fordulj balra"
    Action.SHARP_LEFT -> "fordulj élesen balra"
    Action.SLIGHT_RIGHT -> "tarts enyhén jobbra"
    Action.RIGHT -> "fordulj jobbra"
    Action.SHARP_RIGHT -> "fordulj élesen jobbra"
    Action.KEEP_LEFT -> "tarts balra"
    Action.KEEP_RIGHT -> "tarts jobbra"
    Action.EXIT_LEFT -> "hajts le balra"
    Action.EXIT_RIGHT -> "hajts le jobbra"
    Action.ROUNDABOUT -> ORDINALS.getOrNull(m.exitNumber - 1)
        ?.let { "a körforgalomban a $it kijáraton hajts ki".replace("a ötödik", "az ötödik").replace("a első", "az első") }
        ?: "hajts be a körforgalomba"
    Action.U_TURN -> "fordulj vissza"
    Action.FERRY -> "szállj fel a kompra"
    Action.ARRIVE -> if (pickup) "megérkezel a felvétel helyére" else "megérkezel a lerakodás helyére"
    Action.PARKING, Action.REST_AREA -> "megérkezel a betervezett pihenőhöz"
}

private fun nowText(m: Maneuver): String? = when (m.action) {
    Action.ARRIVE -> null // A telephelyre érve külön szólunk.
    Action.PARKING, Action.REST_AREA -> "Itt a betervezett pihenő"
    Action.ROUNDABOUT -> ORDINALS.getOrNull(m.exitNumber - 1)?.let { "Körforgalom, $it kijárat" } ?: "Körforgalom"
    else -> "Most " + instruction(m, false)
}

/** „Sorolj a két jobb oldali sáv egyikébe”; null, ha nem mondható el egyszerűen. */
fun laneText(lanes: List<Lane>): String? {
    val good = lanes.indices.filter { lanes[it].good }
    if (good.isEmpty() || good.size == lanes.size || good.last() - good.first() != good.size - 1) return null
    val count = COUNTS.getOrNull(good.size)
    return when {
        good.size == 1 && good[0] == 0 -> "Sorolj a bal szélső sávba"
        good.size == 1 && good[0] == lanes.lastIndex -> "Sorolj a jobb szélső sávba"
        good.size == 1 && lanes.size == 3 -> "Sorolj a középső sávba"
        good.size == 1 -> ORDINALS.getOrNull(good[0])?.let { "Sorolj balról a $it sávba".replace("a ötödik", "az ötödik") }
        count == null -> null
        good[0] == 0 -> "Sorolj a $count bal oldali sáv egyikébe"
        good.last() == lanes.lastIndex -> "Sorolj a $count jobb oldali sáv egyikébe"
        else -> "Sorolj a középső sávok egyikébe"
    }
}

/** Kerekítve, ahogy élőszóban mondanánk. */
fun spokenDistance(meters: Double): String {
    val step = if (meters >= 200) 50 else 10
    return "${(meters / step).roundToInt() * step} méter"
}

fun spokenDuration(minutes: Int): String = when {
    minutes < 60 -> "$minutes perc"
    minutes % 60 == 0 -> "${minutes / 60} óra"
    else -> "${minutes / 60} óra ${minutes % 60} perc"
}

fun cameraText(t: Telemetry): String = "Sebességmérő kamera van előtted." +
    if (isSpeeding(t)) " Lassíts! A korlátozás ${t.speedLimitKmh.roundToInt()}." else ""

fun restText(need: RestNeed, restMinutes: Double): String? {
    if (need == RestNeed.NONE) return null
    if (restMinutes <= 0) return "Lejárt a vezetési időd, pihenned kell."
    val left = "Még ${spokenDuration(restMinutes.roundToInt().coerceAtLeast(1))} vezetési időd van."
    return left + if (need == RestNeed.PLAN) " Pihenőt keresek az útvonalon." else " A fuvar előbb kész lesz."
}

/**
 * Az irányváltások bemondása: egyszer jó előre, egyszer közvetlenül előtte. A távolságok a sebességhez
 * igazodnak, mert a mondat végéig is haladunk.
 */
class VoiceGuide {
    private enum class Stage { NEW, PREPARED, DONE }

    private var route: Route? = null
    private var maneuver: Maneuver? = null
    private var distance = 0.0
    private var stage = Stage.NEW

    /** Minden telemetria-keretnél hívandó; amit visszaad, azt egyszer kell kimondani. */
    fun update(current: Route?, guidance: Guidance?, speedKmh: Double, pickup: Boolean): Phrase? {
        if (current == null || guidance == null) {
            route = null
            maneuver = null
            return null
        }
        val next = guidance.next
        if (next !== maneuver) {
            // Újratervezés után ugyanazt a kanyart ne mondjuk el még egyszer.
            val same = route !== current && next.action == maneuver?.action &&
                next.exitNumber == maneuver?.exitNumber && abs(guidance.distance - distance) < 80
            if (!same) stage = Stage.NEW
            maneuver = next
        }
        route = current
        distance = guidance.distance

        val speed = abs(speedKmh) / 3.6
        val nowAt = (speed * 5 + 15).coerceIn(40.0, 150.0)
        val prepareAt = (speed * 24).coerceIn(250.0, 700.0)
        val then = guidance.then?.takeIf { it.at - next.at <= (speed * 7).coerceIn(60.0, 150.0) }
        val after = then?.let { ", utána " + instruction(it, pickup) }.orEmpty()
        return when {
            stage != Stage.DONE && distance <= nowAt -> {
                stage = Stage.DONE
                nowText(next)?.let { Phrase("$it$after.", urgent = true) }
            }
            // Ha már majdnem ott vagyunk, a „most” elég: a két mondat összeérne.
            stage == Stage.NEW && distance <= prepareAt && distance > nowAt * 1.6 -> {
                stage = Stage.PREPARED
                val lanes = if (next.needsLane) laneText(next.lanes)?.let { " $it." }.orEmpty() else ""
                Phrase("${spokenDistance(distance)} múlva ${instruction(next, pickup)}$after.$lanes")
            }
            else -> null
        }
    }
}
