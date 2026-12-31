package com.euronav.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

private const val REPLAN_MILLIS = 4000L
private const val OFF_ROUTE_FRAMES = 30
private const val ARRIVED_WITHIN = 60.0

/** Az úthálózat letöltése a hídról, útvonaltervezés és újratervezés a telemetria alapján. */
class Navigator(context: Context, private val scope: CoroutineScope) {
    private val file = BridgeFile(context, "route3.bin")

    /** Az úthálózat; a térkép közeli nézete is ebből rajzol. */
    var graph by mutableStateOf<RoadGraph?>(null)
        private set
    private var planning: Job? = null
    private val jobs = JobTracker()
    private var plannedFor: JobTarget? = null
    private var company: Company? = null
    private var plannedAt = 0L
    private var offFrames = 0

    var route by mutableStateOf<Route?>(null)
        private set

    /** Az útvonal ennyiedik szakaszától kell még megtenni. */
    var segment by mutableIntStateOf(0)
        private set

    /** A következő teendő; null, ha nincs útvonal. */
    var guidance by mutableStateOf<Guidance?>(null)
        private set

    /** Ahová most vezet: felvétel vagy lerakodás. */
    var target by mutableStateOf<JobTarget?>(null)
        private set

    /** Rövid tájékoztatás, ha nincs (még) útvonal. */
    var status by mutableStateOf<String?>(null)
        private set

    /** A hálózat betöltése: előbb a hídról, ha onnan nem megy, a korábban mentett példányból. */
    suspend fun load(host: String) {
        clear()
        graph = null
        if (host.isBlank()) return
        status = "Úthálózat betöltése…"
        while (graph == null) {
            graph = withContext(Dispatchers.IO) { file.fetch(host) { RoadGraph.read(it) } }
            if (graph == null) {
                status = "Nincs útvonalfájl (route3.bin a tiles mappában)"
                delay(10_000)
            }
        }
        status = null
    }

    private fun clear() {
        planning?.cancel()
        planning = null
        route = null
        segment = 0
        guidance = null
        plannedFor = null
        company = null
        plannedAt = 0
        offFrames = 0
    }

    /** Minden telemetria-keretnél hívandó. */
    fun update(telemetry: Telemetry, cities: List<City>) {
        val network = graph ?: return
        val wanted = jobs.target(telemetry)
        target = wanted
        val city = wanted?.let { findCity(cities, it.city) }
        if (wanted == null || city == null) {
            clear()
            status = if (wanted == null || cities.isEmpty()) null else "Ismeretlen város: ${wanted.city}"
            return
        }
        if (wanted != plannedFor) {
            clear()
            plannedFor = wanted
            company = findCompany(network.companies, wanted, city)
        }
        val site = company
        if (site != null && network.distanceTo(site, telemetry.x, telemetry.z) < ARRIVED_WITHIN) {
            // A telephelyen belül nincs mit tervezni.
            planning?.cancel()
            route = null
            guidance = null
            status = "Megérkeztél"
            return
        }
        val current = route
        if (current != null && current.size > 1) {
            val progress = current.progress(segment, telemetry.x, telemetry.z, telemetry.heading)
            val off = progress.distance > OFF_ROUTE_DISTANCE || (progress.wrongWay && telemetry.speedKmh > 5)
            if (off) {
                offFrames++
            } else {
                offFrames = 0
                segment = progress.segment
                guidance = guidance(current.maneuvers, progress.along)
            }
            // Kompon (vonaton) ülve nem tervezünk újra.
            if (offFrames < OFF_ROUTE_FRAMES || current.ferry[segment]) return
        }
        if (System.currentTimeMillis() - plannedAt >= REPLAN_MILLIS) plan(network, telemetry, city)
    }

    private fun plan(network: RoadGraph, telemetry: Telemetry, city: City) {
        if (planning?.isActive == true) return
        plannedAt = System.currentTimeMillis()
        if (route == null) status = "Útvonal tervezése…"
        planning = scope.launch {
            val site = company
            val (result, exact) = withContext(Dispatchers.Default) {
                val t = telemetry
                val gate = site?.let { network.route(t.x, t.z, t.heading, it) }
                val found = gate ?: network.route(t.x, t.z, t.heading, city.x, city.z)
                coroutineContext.ensureActive()
                found to (gate != null)
            }
            plannedAt = System.currentTimeMillis()
            offFrames = 0
            if (result != null) {
                route = result
                segment = 0
                guidance = guidance(result.maneuvers, 0.0)
                status = if (exact) null else "A cég pontos helye nem ismert, a városig vezetlek"
            } else if (route == null) {
                status = "Innen nem találok útvonalat"
            }
        }
    }
}
