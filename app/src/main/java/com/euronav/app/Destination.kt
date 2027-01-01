package com.euronav.app

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.hypot

/** Választható célpontok; az első öt sorrendje a `places.bin` kódjait követi. */
enum class PlaceKind(val label: String, val symbol: String) {
    SERVICE("Szerviz", "🔧"),
    GARAGE("Garázs", "🏠"),
    FUEL("Kút", "⛽"),
    DEALER("Kamionkereskedés", "🚚"),
    RECRUITMENT("Munkaközvetítő", "👤"),
    REST("Pihenő", "🅿"),
    CITY("Város", "🏙"),
}

data class Place(val kind: PlaceKind, val x: Double, val z: Double)

/**
 * A felhasználó által választott vagy a játék GPS-éből átvett cél.
 * @param pickup egy elfogadott fuvar rakományáért megyünk
 * @param fuel fogytán lévő üzemanyag miatt betervezett kút
 * @param friend a másik játékos; a cél vele együtt mozog
 */
data class Destination(
    val name: String,
    val x: Double,
    val z: Double,
    val pickup: Boolean = false,
    val fuel: Boolean = false,
    val friend: Boolean = false,
)

/** Ilyen közel kell lennie a felvételi cégnek a kijelölt ponthoz. */
private const val PICKUP_AT_COMPANY = 400.0

/** A játékban beállított cél megnevezve; a fuvar felvételi helye csak akkor, ha a pont tényleg ott van. */
fun gpsDestination(gps: GpsTarget, companies: List<Company>, cities: List<City>): Destination {
    val pickup = gps.pickupCompanyId.isNotEmpty() &&
        companies.any { it.id == gps.pickupCompanyId && hypot(it.x - gps.x, it.z - gps.z) < PICKUP_AT_COMPANY }
    val name = destinationName(if (pickup) "Felvétel" else "A játékban beállított cél", cities, gps.x, gps.z)
    return Destination(name, gps.x, gps.z, pickup)
}

/** A `places.bin` tartalma. */
fun readPlaces(stream: InputStream): List<Place> {
    val input = DataInputStream(stream)
    val magic = ByteArray(4).also { input.readFully(it) }
    require(String(magic) == "ENPL" && input.readInt() == 1) { "Nem célpontfájl" }
    return List(input.readInt()) {
        val kind = PlaceKind.entries[input.readUnsignedByte() - 1]
        Place(kind, input.readInt() / 10.0, input.readInt() / 10.0)
    }
}

/** „Szerviz · Nürnberg közelében” */
fun destinationName(label: String, cities: List<City>, x: Double, z: Double): String {
    val near = placeName(cities, x, z)
        ?: cities.minByOrNull { hypot(it.x - x, it.z - z) }?.let { "${it.name} irányában" }
    return if (near == null) label else "$label · $near"
}

/** Egy sor a célválasztóban; a távolság légvonalban, valós méterben. */
data class Choice(val destination: Destination, val distance: Double)

/** A legközelebbi célok az adott fajtából; városnál a név részlete szerint szűrve. */
fun choices(
    kind: PlaceKind,
    places: List<Place>,
    signs: RoadSigns?,
    cities: List<City>,
    x: Double,
    z: Double,
    search: String = "",
    limit: Int = 30,
): List<Choice> {
    fun away(px: Double, pz: Double) = hypot(px - x, pz - z)
    if (kind == PlaceKind.CITY) {
        val wanted = search.trim()
        return cities
            .filter { c -> wanted.isEmpty() || c.name.contains(wanted, true) || c.aliases.any { it.contains(wanted, true) } }
            .map { Choice(Destination(it.name, it.x, it.z), away(it.x, it.z)) }
            .sortedBy { it.distance }.take(limit)
    }
    val points = if (kind == PlaceKind.REST) {
        signs?.all.orEmpty().filter { it.kind == SignKind.PARKING || it.kind == SignKind.REST_AREA }
            .map { (if (it.kind == SignKind.REST_AREA) "Pihenőhely" else "Parkoló") to (it.x to it.z) }
    } else {
        places.filter { it.kind == kind }.map { kind.label to (it.x to it.z) }
    }
    return points.sortedBy { (_, p) -> away(p.first, p.second) }.take(limit).map { (label, p) ->
        Choice(Destination(destinationName(label, cities, p.first, p.second), p.first, p.second), away(p.first, p.second))
    }
}
