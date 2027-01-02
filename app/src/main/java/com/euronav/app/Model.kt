package com.euronav.app

import kotlin.math.roundToInt

/** A Windows-híd egy telemetria-kerete, csak az app által használt mezőkkel. */
data class Telemetry(
    val x: Double = 0.0,
    val z: Double = 0.0,
    /** Irány radiánban, északtól az óramutató járása szerint. */
    val heading: Double = 0.0,
    val speedKmh: Double = 0.0,
    val speedLimitKmh: Double = 0.0,
    val gameTime: String = "12:00",
    val restMinutes: Double = 0.0,
    /** Hamis, ha a játék vezetés közben sem számolja visszafelé (ki van kapcsolva a kötelező pihenő). */
    val restCounted: Boolean = true,
    val routeMeters: Double = 0.0,
    val routeSeconds: Double = 0.0,
    val destinationCity: String = "",
    val destinationCompany: String = "",
    val destinationCompanyId: String = "",
    val sourceCity: String = "",
    val sourceCompany: String = "",
    val sourceCompanyId: String = "",
    val cargo: String = "",
    val cargoTonnes: Double = 0.0,
    val income: Long = 0,
    val deliveryMinutes: Double = 0.0,
    /** 0..1 */
    val cargoDamage: Double = 0.0,
    val trailerAttached: Boolean = false,
    /** null, ha a híd régebbi, és ezt nem küldi. */
    val cargoLoaded: Boolean? = null,
    val paused: Boolean = false,
    val fuelLiters: Double = 0.0,
    val fuelCapacity: Double = 0.0,
    /** Az üzemanyaggal még megtehető út, kijelzett km. */
    val fuelRangeKm: Double = 0.0,
    /** A kamion műszerfalán ég a tartalék lámpa. */
    val fuelWarning: Boolean = false,
    /** A játékban beállított cél a legfrissebb mentésből, amíg a fuvar adatai még nem jönnek. */
    val gps: GpsTarget? = null,
    /** Van cél a játékban, de a híd nem (vagy még nem) tudja, hol. */
    val gpsMissing: Boolean = false,
    /** A számítógép órája a kiolvasáskor (ms); 0, ha a híd nem küldi. */
    val sentMs: Long = 0,
    /** A telefon órája a beérkezéskor (ms). */
    val receivedMs: Double = 0.0,
)

/** A pihenő tervezéséhez: amit a játék nem számol, az nem is jár le. */
val Telemetry.restLeft: Double get() = if (restCounted) restMinutes else Double.MAX_VALUE

/** @param pickupCompanyId az elfogadott, de még fel nem vett fuvar felvételi helye; üres, ha nincs ilyen */
data class GpsTarget(val x: Double, val z: Double, val pickupCompanyId: String = "")

/** A tank töltöttsége százalékban; null, ha nincs róla adat. */
fun fuelPercent(t: Telemetry): Int? =
    if (t.fuelCapacity <= 0) null else (t.fuelLiters / t.fuelCapacity * 100).roundToInt().coerceIn(0, 100)

/** Ideje tankolni: ég a tartalék lámpa, vagy 15% alatt van a tank. */
fun isFuelLow(t: Telemetry): Boolean = t.fuelWarning || (fuelPercent(t) ?: 100) < 15

/** Kis tűréssel a korlátozás felett haladunk-e. */
fun isSpeeding(t: Telemetry): Boolean = t.speedLimitKmh > 0 && t.speedKmh > t.speedLimitKmh + 2

enum class ThemeMode(val label: String) { AUTO("Automatikus"), DAY("Nappali"), NIGHT("Éjszakai") }

fun gameMinutes(label: String): Int? {
    val parts = label.split(":")
    if (parts.size != 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    return if (h in 0..23 && m in 0..59) h * 60 + m else null
}

fun isNight(mode: ThemeMode, gameTime: String): Boolean = when (mode) {
    ThemeMode.DAY -> false
    ThemeMode.NIGHT -> true
    ThemeMode.AUTO -> {
        val hour = (gameMinutes(gameTime) ?: 720) / 60
        hour >= 20 || hour < 6
    }
}

fun formatDuration(minutes: Int): String =
    if (minutes >= 60) "${minutes / 60} ó ${(minutes % 60).toString().padStart(2, '0')} p" else "$minutes p"

fun arrivalTime(gameTime: String, routeSeconds: Double): String {
    val now = gameMinutes(gameTime) ?: return "--:--"
    val total = (now + (routeSeconds / 60).toInt()) % 1440
    return "%02d:%02d".format(total / 60, total % 60)
}
