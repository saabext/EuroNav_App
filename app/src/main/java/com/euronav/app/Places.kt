package com.euronav.app

import kotlin.math.hypot

data class City(
    val name: String,
    val x: Double,
    val z: Double,
    /** A város neve a játék többi nyelvén. */
    val aliases: List<String> = emptyList(),
)

/** A fuvar célvárosa a telemetriában kapott név alapján. */
fun findCity(cities: List<City>, name: String): City? {
    if (name.isBlank()) return null
    return cities.firstOrNull { city ->
        city.name.equals(name, ignoreCase = true) || city.aliases.any { it.equals(name, ignoreCase = true) }
    }
}

private const val IN_CITY = 700.0
private const val NEAR_CITY = 4000.0

/** A kamion helyének megnevezése a legközelebbi város alapján; null, ha nincs a közelben város. */
fun placeName(cities: List<City>, x: Double, z: Double): String? {
    val city = cities.minByOrNull { hypot(it.x - x, it.z - z) } ?: return null
    val distance = hypot(city.x - x, city.z - z)
    return when {
        distance <= IN_CITY -> city.name
        distance <= NEAR_CITY -> "${city.name} közelében"
        else -> null
    }
}
