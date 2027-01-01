package com.euronav.app

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.hypot

private const val REPLAN_MILLIS = 4000L
private const val OFF_ROUTE_FRAMES = 30
private const val ARRIVED_WITHIN = 60.0

/** Választott célnál az útvonal végétől, illetve magától a ponttól ennyire már megérkeztünk. */
private const val GOAL_REACHED = 40.0
private const val GOAL_TOUCHED = 20.0

/** Ennyire eltávolodva a választott cél magától törlődik, és jöhet újra a fuvar. */
private const val GOAL_LEFT = 300.0

/** Ha a kútig hátralévő út ennyivel megnő, elmentünk mellette. */
private const val STATION_MISSED = 500.0

/** Ekkora távolságon belül a kút udvarán vagyunk, ilyenkor nem keresünk másikat. */
private const val STATION_YARD = 150.0

/** A pihenő ekkora körzetében (a parkolón belül) nem tervezünk újra. */
private const val STOP_AREA = 150.0
private const val STOP_RETRY_MILLIS = 60_000L

private class Plan(val route: Route?, val exact: Boolean, val next: StopAhead?, val deliveryLength: Double?)

/** Az úthálózat letöltése a hídról, útvonaltervezés és újratervezés a telemetria alapján. */
class Navigator(context: Context, private val scope: CoroutineScope) {
    private val file = BridgeFile(context, "route4.bin")

    /** Az úthálózat; a térkép közeli nézete is ebből rajzol. */
    var graph by mutableStateOf<RoadGraph?>(null)
        private set
    private val logosFile = BridgeFile(context, "logos.bin")

    /** Cégazonosító -> térképikon. */
    var logos by mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
        private set
    private val placesFile = BridgeFile(context, "places.bin")

    /** Szervizek, garázsok, kutak és más választható célok. */
    var places by mutableStateOf<List<Place>>(emptyList())
        private set

    /** A felhasználó által választott cél; amíg van, elsőbbsége van a fuvarral szemben. */
    var destination by mutableStateOf<Destination?>(null)
        private set
    private var goal: Goal? = null

    /** A cél arrébb került, ezért új útvonal kell. */
    private var goalMoved = false

    private val fuel = FuelAdvisor()
    private var searchingFuel: Job? = null

    /** A betervezett kút; a felhasználó korábbi célja tankolás után visszaáll. */
    private var station: Place? = null
    private var afterFuel: Destination? = null

    /** A kútig hátralévő út eddigi legkisebb értéke; ha ehhez képest nagyot nő, elmentünk mellette. */
    private var stationLeft = Double.MAX_VALUE

    /** Tankolás utánra hátralévő vezetés percben, hogy a pihenő a teljes úthoz igazodjon. */
    private var minutesAfter: Double? = 0.0

    /** A legutóbbi kimondandó üzenet a tankolásról. */
    var fuelNotice by mutableStateOf<FuelNotice?>(null)
        private set

    /** A játékból átvett cél és a megnevezése; a [doneGps]-t már elértük és elhagytuk. */
    private var gps: GpsTarget? = null
    private var gpsPlace: Destination? = null
    private var doneGps: GpsTarget? = null
    private val signsFile = BridgeFile(context, "signs3.bin")

    /** Jelzőlámpák, vasúti átjárók, parkolók és pihenőhelyek. */
    var signs by mutableStateOf<RoadSigns?>(null)
        private set

    /** Távolság a következő vasúti átjáróig, ha 600 méteren belül van. */
    var crossingDistance by mutableStateOf<Double?>(null)
        private set

    /** Távolság a következő, a mi irányunkat figyelő sebességmérő kameráig. */
    var cameraDistance by mutableStateOf<Double?>(null)
        private set

    /** Hányadik kamera van előttünk az indulás óta; minden újnál nő. */
    var cameraNumber by mutableStateOf(0)
        private set

    /** A felvétel vagy a lerakodás telephelyén vagyunk. */
    var arrived by mutableStateOf(false)
        private set

    /** Hányszor kellett letérés miatt újratervezni. */
    var detours by mutableIntStateOf(0)
        private set
    private var along = 0.0
    private var frame = 0

    private var planning: Job? = null
    private val jobs = JobTracker()
    private var plannedFor: JobTarget? = null
    private var company: Company? = null
    private var delivery: JobTarget? = null
    private var deliveryCity: City? = null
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

    private val advisor = RestAdvisor()

    /** Lejár-e a vezetési idő, és kell-e miatta pihenő. */
    var restNeed by mutableStateOf(RestNeed.NONE)
        private set

    /** Távolság (valós méter) a következő pihenőig az útvonalon; ha be van tervezve, akkor addig. */
    var restDistance by mutableStateOf<Double?>(null)
        private set

    private var nextStop: StopAhead? = null
    private var searchingStop: Job? = null
    private val skippedStops = HashSet<RestStop>()
    private var visitedStop = false
    private var retryStopAt = 0L

    /** Felvételnél: a felvétel és a lerakodás közti út hossza. */
    private var deliveryLength: Double? = null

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
                status = "Nincs útvonalfájl (route4.bin a tiles mappában)"
                delay(10_000)
            }
        }
        status = null
    }

    suspend fun loadSigns(host: String) {
        if (host.isBlank()) return
        while (signs == null) {
            signs = withContext(Dispatchers.IO) { signsFile.fetch(host) { RoadSigns.read(it) } }
            if (signs == null) delay(30_000)
        }
    }

    suspend fun loadLogos(host: String) {
        if (host.isBlank()) return
        while (logos.isEmpty()) {
            logos = withContext(Dispatchers.IO) {
                logosFile.fetch(host) { readLogos(it) }.orEmpty().mapNotNull { (id, png) ->
                    BitmapFactory.decodeByteArray(png, 0, png.size)?.let { id to it.asImageBitmap() }
                }.toMap()
            }
            if (logos.isEmpty()) delay(60_000)
        }
    }

    suspend fun loadPlaces(host: String) {
        if (host.isBlank()) return
        while (places.isEmpty()) {
            places = withContext(Dispatchers.IO) { placesFile.fetch(host) { readPlaces(it) } }.orEmpty()
            if (places.isEmpty()) delay(30_000)
        }
    }

    /** Ide vezessen; null: vissza a fuvarhoz. */
    fun goTo(wanted: Destination?) {
        // A betervezett kút törlésekor (vagy tankolás után) a korábban választott cél jön vissza.
        destination = wanted ?: if (destination?.fuel == true) afterFuel else null
        station = null
        afterFuel = null
        stationLeft = Double.MAX_VALUE
        arrived = false
    }

    /** A másik játékos odébb ment: ha hozzá vezetünk, a cél vele mozog. A régi út az új elkészültéig látszik. */
    fun friendAt(friend: Telemetry, me: Telemetry) {
        val network = graph ?: return
        afterFuel?.takeIf { it.friend }?.let { afterFuel = it.copy(x = friend.x, z = friend.z) }
        val wanted = destination?.takeIf { it.friend } ?: return
        if (arrived || !friendMoved(wanted, friend, me)) return
        val end = network.goalAt(friend.x, friend.z) ?: return
        val moved = wanted.copy(x = friend.x, z = friend.z)
        destination = moved
        if (plannedFor?.custom?.friend != true) return
        plannedFor = JobTarget(false, "", "", "", moved)
        goal = end
        goalMoved = true
    }

    private fun updateSigns(network: RoadGraph, telemetry: Telemetry) {
        val known = signs ?: return
        // Másodpercenként négyszer bőven elég.
        if (frame++ % 5 != 0) return
        val current = route
        fun next(kind: SignKind): Double? =
            if (current == null || offFrames > 0) {
                // Nincs útvonal, vagy letértünk róla: a valódi utat nézzük magunk előtt.
                network.nextSign(known, kind, telemetry.x, telemetry.z, telemetry.heading)
            } else {
                current.nextSign(known, kind, segment, along)
            }
        crossingDistance = next(SignKind.LEVEL_CROSSING)
        val camera = next(SignKind.SPEED_CAMERA)
        if (isAnotherSign(cameraDistance, camera)) cameraNumber++
        cameraDistance = camera
    }

    private fun clear() {
        planning?.cancel()
        planning = null
        route = null
        segment = 0
        guidance = null
        plannedFor = null
        company = null
        goal = null
        goalMoved = false
        searchingStop?.cancel()
        nextStop = null
        restDistance = null
        deliveryLength = null
        visitedStop = false
        retryStopAt = 0
        plannedAt = 0
        offFrames = 0
    }

    /** Minden telemetria-keretnél hívandó. */
    fun update(telemetry: Telemetry, cities: List<City>) {
        val network = graph ?: return
        updateFuel(network, telemetry, cities)
        updateRoute(network, telemetry, cities)
        updateSigns(network, telemetry)
    }

    /** Ha fogytán az üzemanyag, betervezi a legközelebbi kutat; ha elmentünk mellette, a következőt. */
    private fun updateFuel(network: RoadGraph, telemetry: Telemetry, cities: List<City>) {
        if (fuel.refueled(telemetry)) {
            searchingFuel?.cancel()
            if (destination?.fuel == true) goTo(null)
            return
        }
        if (searchingFuel?.isActive == true || places.isEmpty()) return
        val current = route
        if (current != null && current.ferry.getOrElse(segment) { false }) return
        val planned = station
        var missed = false
        if (planned != null && !arrived && current != null && plannedFor?.custom?.fuel == true) {
            val left = current.along.last() - along
            stationLeft = minOf(stationLeft, left)
            missed = left > stationLeft + STATION_MISSED &&
                hypot(planned.x - telemetry.x, planned.z - telemetry.z) > STATION_YARD
            // Innen számítva újra a legjobbat keressük; ez lehet ugyanaz a kút is.
            if (missed) stationLeft = left
        }
        if (!missed && !fuel.needsStation(telemetry)) return
        val end = when {
            // A kúthoz vezető útvonal vége maga a kút: ilyenkor nincs mihez mérni a kerülőt.
            destination?.fuel == true -> afterFuel?.let { it.x to it.z } ?: company?.let { it.x to it.z }
            current != null -> current.x(current.size - 1).toDouble() to current.z(current.size - 1).toDouble()
            else -> null
        }
        searchingFuel = scope.launch {
            val found = withContext(Dispatchers.Default) {
                nearestStation(network, places, telemetry.x, telemetry.z, telemetry.heading, end)
            }
            if (!missed) {
                fuel.done(telemetry)
                fuelNotice = FuelNotice((fuelNotice?.number ?: 0) + 1, fuelPercent(telemetry) ?: 0, found != null)
            }
            if (found == null || found == station) return@launch
            val before = if (destination?.fuel == true) afterFuel else destination
            goTo(Destination(destinationName("Tankolás", cities, found.x, found.z), found.x, found.z, fuel = true))
            station = found
            afterFuel = before
        }
    }

    private fun updateRoute(network: RoadGraph, telemetry: Telemetry, cities: List<City>) {
        val job = jobs.target(telemetry)
        // Ha közben más lett a cél (vagy már nincs), legközelebb ugyanoda is vezethet.
        if (telemetry.gps != doneGps) doneGps = null
        val custom = destination ?: if (job == null) gpsTarget(network, telemetry, cities) else null
        val wanted = if (custom != null) JobTarget(false, "", "", "", custom) else job
        target = wanted
        val city = if (custom != null) City(custom.name, custom.x, custom.z) else job?.let { findCity(cities, it.city) }
        if (wanted == null || city == null) {
            clear()
            arrived = false
            // Útvonal nélkül csak figyelmeztetni tudunk.
            minutesAfter = 0.0
            restNeed = advisor.need(telemetry.restMinutes, 0.0)
            status = when {
                wanted != null && cities.isNotEmpty() -> "Ismeretlen város: ${wanted.city}"
                wanted == null && telemetry.gpsMissing -> "A célt a játék következő mentése után látom (pl. gyorsmentés)"
                wanted == null && telemetry.gps == null && telemetry.routeMeters > 1000 -> "A játékban beállított célt itt a 📍 gombbal add meg"
                else -> null
            }
            return
        }
        if (wanted != plannedFor) {
            clear()
            plannedFor = wanted
            arrived = false
            if (custom != null) {
                goal = network.goalAt(custom.x, custom.z)
            } else {
                delivery = jobs.delivery(telemetry)
                deliveryCity = findCity(cities, telemetry.destinationCity)
                company = findCompany(network.companies, wanted, city)
            }
        }
        if (custom != null) {
            val end = goal
            if (end == null) {
                status = "A kijelölt pont közelében nincs út"
                return
            }
            if (reached(end, telemetry)) {
                if (end.distance(telemetry.x, telemetry.z) > GOAL_LEFT && hypot(end.x - telemetry.x, end.z - telemetry.z) > GOAL_LEFT) {
                    // Áthajtottunk a kúton tankolás nélkül: jöhet a következő.
                    if (destination?.fuel == true) fuel.passed()
                    if (destination != null) goTo(null) else doneGps = telemetry.gps
                    return
                }
                planning?.cancel()
                route = null
                guidance = null
                restDistance = null
                restNeed = advisor.need(telemetry.restMinutes, if (custom.fuel) minutesAfter else 0.0)
                status = "Megérkeztél"
                arrived = true
                return
            }
        }
        val site = company
        if (site != null && network.distanceTo(site, telemetry.x, telemetry.z) < ARRIVED_WITHIN) {
            // A telephelyen belül nincs mit tervezni.
            planning?.cancel()
            route = null
            guidance = null
            restDistance = null
            restNeed = advisor.need(telemetry.restMinutes, if (wanted.pickup) null else 0.0)
            status = "Megérkeztél"
            arrived = true
            return
        }
        arrived = false
        val current = route
        if (current != null && current.size > 1) {
            val progress = current.progress(segment, telemetry.x, telemetry.z, telemetry.heading)
            val off = progress.distance > OFF_ROUTE_DISTANCE || (progress.wrongWay && telemetry.speedKmh > 5)
            if (off) {
                offFrames++
            } else {
                offFrames = 0
                segment = progress.segment
                along = progress.along
                guidance = guidance(current.maneuvers, progress.along)
            }
            if (current.ferry[segment]) return // Kompon (vonaton) ülve nem tervezünk újra.
            val finish = minutesToFinish(current, telemetry, wanted)
            if (custom?.fuel != true) minutesAfter = finish
            restNeed = advisor.need(telemetry.restMinutes, finish)
            if (!restChanged(network, current, telemetry) && offFrames < OFF_ROUTE_FRAMES && !goalMoved) return
        }
        if (System.currentTimeMillis() - plannedAt >= REPLAN_MILLIS) plan(network, telemetry, city)
    }

    /** A játékban beállított cél; a neve csak akkor készül újra, ha a cél változik. */
    private fun gpsTarget(network: RoadGraph, telemetry: Telemetry, cities: List<City>): Destination? {
        val current = telemetry.gps
        if (current == null || current == doneGps) return null
        if (current != gps || gpsPlace == null) {
            gps = current
            gpsPlace = gpsDestination(current, network.companies, cities)
        }
        return gpsPlace
    }

    /** Odaértünk-e a választott célhoz; az érkezés után végig igaz marad. */
    private fun reached(end: Goal, telemetry: Telemetry): Boolean {
        if (arrived || hypot(end.x - telemetry.x, end.z - telemetry.z) < GOAL_TOUCHED) return true
        val current = route ?: return false
        return offFrames == 0 && along > 0 && current.along.last() - along < GOAL_REACHED
    }

    /** A fuvar végéig hátralévő vezetési idő; null, ha nem tudható. */
    private fun minutesToFinish(current: Route, telemetry: Telemetry, wanted: JobTarget): Double? {
        val here = driveMinutes(current.along.last() - along, telemetry)
        // Tankolás után még a fuvar is hátravan.
        if (wanted.custom?.fuel == true) return minutesAfter?.let { here + it }
        // Választott célnál a játék ideje másik útra vonatkozhat.
        if (wanted.custom != null) return here
        if (wanted.pickup) return deliveryLength?.let { here + driveMinutes(it, telemetry) }
        return if (telemetry.routeSeconds > 60) telemetry.routeSeconds / 60 else here
    }

    /** Frissíti a pihenő állapotát; igaz, ha emiatt új útvonal kell. */
    private fun restChanged(network: RoadGraph, current: Route, telemetry: Telemetry): Boolean {
        if (restNeed == RestNeed.NONE) skippedStops.clear()
        if (plannedFor?.custom?.fuel == true) return false
        val stop = current.stop
        if (stop != null) {
            restDistance = (current.stopAt - along).coerceAtLeast(0.0)
            if (restNeed != RestNeed.PLAN) return true // Kipihente magát, vagy már nem kell megállni.
            if (hypot(stop.x - telemetry.x, stop.z - telemetry.z) < STOP_AREA) {
                visitedStop = true
                offFrames = 0
                return false
            }
            val missed = visitedStop || along > current.stopAt + STOP_AREA ||
                (offFrames >= OFF_ROUTE_FRAMES && current.stopAt - along < 800)
            if (missed) {
                // Elmentünk mellette: jöhet a következő.
                skippedStops.add(stop)
                visitedStop = false
                return true
            }
            return false
        }
        if (restNeed == RestNeed.PLAN && System.currentTimeMillis() >= retryStopAt) return true
        val next = nextStop
        restDistance = next?.let { it.at - along }?.takeIf { it >= 0 }
        if (next != null && next.at < along && searchingStop?.isActive != true) {
            // Az előző pihenőt elhagytuk: megkeressük az utána következőt.
            nextStop = null
            val from = along
            searchingStop = scope.launch {
                nextStop = withContext(Dispatchers.Default) { network.stopAhead(current, from, emptySet(), false) }
            }
        }
        return false
    }

    private fun plan(network: RoadGraph, telemetry: Telemetry, city: City) {
        if (planning?.isActive == true) return
        plannedAt = System.currentTimeMillis()
        goalMoved = false
        if (route != null && offFrames >= OFF_ROUTE_FRAMES) detours++
        if (route == null) status = "Útvonal tervezése…"
        planning = scope.launch {
            val site = company
            val point = goal
            // Ha tankolni megyünk, a pihenőt csak utána, a fuvar útjába illesztjük.
            val withRest = restNeed == RestNeed.PLAN && plannedFor?.custom?.fuel != true
            val skipped = skippedStops.toSet()
            val last = delivery
            val lastCity = deliveryCity
            val needLength = plannedFor?.pickup == true && deliveryLength == null
            val plan = withContext(Dispatchers.Default) {
                val t = telemetry
                val gate = site?.let { network.route(t.x, t.z, t.heading, it) }
                val direct = gate ?: if (point != null) network.route(t.x, t.z, t.heading, point) else network.route(t.x, t.z, t.heading, city.x, city.z)
                val stop = direct?.let { network.stopAhead(it, 0.0, skipped, wide = withRest) }
                val goals = if (gate != null) site.gates else null
                val goalX = if (gate != null) site.x else city.x
                val goalZ = if (gate != null) site.z else city.z
                val via = if (withRest && stop != null) {
                    network.routeVia(t.x, t.z, t.heading, stop.stop, goalX, goalZ, goals, point)
                } else {
                    null
                }
                val length = if (needLength && site != null && last != null && lastCity != null) {
                    val end = findCompany(network.companies, last, lastCity)?.takeIf { it.gates.isNotEmpty() }
                    network.distanceFrom(site, end?.x ?: lastCity.x, end?.z ?: lastCity.z, end?.gates)
                } else {
                    null
                }
                coroutineContext.ensureActive()
                Plan(via ?: direct, gate != null || point != null, stop, length)
            }
            val result = plan.route
            plannedAt = System.currentTimeMillis()
            offFrames = 0
            if (plan.deliveryLength != null) deliveryLength = plan.deliveryLength
            if (result != null) {
                route = result
                segment = 0
                along = 0.0
                visitedStop = false
                nextStop = plan.next
                restDistance = if (result.stop != null) result.stopAt else plan.next?.at
                if (withRest && result.stop == null) retryStopAt = plannedAt + STOP_RETRY_MILLIS
                guidance = guidance(result.maneuvers, 0.0)
                status = if (plan.exact) null else "A cég pontos helye nem ismert, a városig vezetlek"
            } else if (route == null) {
                status = "Innen nem találok útvonalat"
            }
        }
    }
}
