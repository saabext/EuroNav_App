package com.euronav.app

import java.text.Normalizer
import kotlin.math.hypot

/** Egy cég telephelye a térképen; a `gates` a kapujánál lévő csúcsok az úthálózatban. */
class Company(val id: String, val x: Double, val z: Double, val gates: IntArray)

/** Ahová most menni kell: a rakomány felvételéhez vagy a lerakóhelyre. */
data class JobTarget(
    val pickup: Boolean,
    val city: String,
    val company: String,
    val companyId: String,
    /** Nem fuvar, hanem a felhasználó által választott cél. */
    val custom: Destination? = null,
) {
    val label: String
        get() = custom?.let { if (it.pickup || it.fuel) it.name else "Cél: ${it.name}" }
            ?: ((if (pickup) "Felvétel: " else "Lerakodás: ") +
                listOf(company, city).filter { it.isNotBlank() }.joinToString(" · "))

    /** Ahogy a hangos navigáció mondja: „megérkezel …”. */
    val spoken: String
        get() = if (custom?.fuel == true) "a kúthoz" else if (custom != null && !custom.pickup) "a célodhoz" else if (pickup || custom != null) "a felvétel helyére" else "a lerakodás helyére"
}

/** Követi, hogy az aktuális fuvar rakományát felvettük-e már. */
class JobTracker {
    private var pickedUp: String? = null

    /** A lerakodás helye, a felvételtől függetlenül. */
    fun delivery(t: Telemetry) = JobTarget(false, t.destinationCity, t.destinationCompany, t.destinationCompanyId)

    fun target(t: Telemetry): JobTarget? {
        if (t.destinationCity.isBlank()) {
            pickedUp = null
            return null
        }
        val job = listOf(
            t.sourceCity, t.sourceCompany, t.sourceCompanyId,
            t.destinationCity, t.destinationCompany, t.destinationCompanyId, t.cargo,
        ).joinToString("|")
        // Saját pótkocsinál a pótkocsi üresen is csatlakozik: ott a rakomány dönt, ha a híd elküldi.
        if (t.trailerAttached && t.cargoLoaded != false) pickedUp = job
        return if (pickedUp == job || t.sourceCity.isBlank()) {
            JobTarget(false, t.destinationCity, t.destinationCompany, t.destinationCompanyId)
        } else {
            JobTarget(true, t.sourceCity, t.sourceCompany, t.sourceCompanyId)
        }
    }
}

private const val COMPANY_MAX_DISTANCE = 5000.0

private fun simplified(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).lowercase().filter { it in 'a'..'z' || it in '0'..'9' }

private fun sameCompany(id: String, name: String): Boolean {
    val a = simplified(id)
    val b = simplified(name)
    if (a.isEmpty() || b.isEmpty()) return false
    return a == b || (minOf(a.length, b.length) >= 4 && (a.startsWith(b) || b.startsWith(a)))
}

/**
 * A cég telephelye a megadott városnál. Az azonosító pontos; a régebbi híd csak a kiírt nevet küldi,
 * ami cégcserélő moddal nem egyezik.
 */
fun findCompany(companies: List<Company>, target: JobTarget, city: City): Company? {
    fun nearest(matches: (Company) -> Boolean) = companies.filter(matches)
        .minByOrNull { hypot(it.x - city.x, it.z - city.z) }
        ?.takeIf { hypot(it.x - city.x, it.z - city.z) <= COMPANY_MAX_DISTANCE }
    if (target.companyId.isNotBlank()) return nearest { it.id == target.companyId }
    return nearest { simplified(it.id) == simplified(target.company) } ?: nearest { sameCompany(it.id, target.company) }
}
