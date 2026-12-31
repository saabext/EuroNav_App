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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

private const val REPLAN_MILLIS = 4000L
private const val OFF_ROUTE_FRAMES = 30

/** Az úthálózat letöltése a hídról, útvonaltervezés és újratervezés a telemetria alapján. */
class Navigator(context: Context, private val scope: CoroutineScope) {
    private val saved = File(context.filesDir, "route2.bin")
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private var graph by mutableStateOf<RoadGraph?>(null)
    private var planning: Job? = null
    private var plannedFor = ""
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
            graph = withContext(Dispatchers.IO) {
                download("http://$host:25555/tiles/route2.bin")
                readSaved()
            }
            if (graph == null) {
                status = "Nincs útvonalfájl (route2.bin a tiles mappában)"
                delay(10_000)
            }
        }
        status = null
    }

    private fun download(url: String) {
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null) return
                val partial = File(saved.path + ".part")
                partial.outputStream().use { body.byteStream().copyTo(it) }
                partial.renameTo(saved)
            }
        } catch (e: Exception) {
            // Marad a korábban mentett példány.
        }
    }

    private fun readSaved(): RoadGraph? = try {
        GZIPInputStream(saved.inputStream(), 64 * 1024).buffered(64 * 1024).use { RoadGraph.read(it) }
    } catch (e: Exception) {
        null
    }

    private fun clear() {
        planning?.cancel()
        planning = null
        route = null
        segment = 0
        guidance = null
        plannedFor = ""
        plannedAt = 0
        offFrames = 0
    }

    /** Minden telemetria-keretnél hívandó. */
    fun update(telemetry: Telemetry, cities: List<City>) {
        val network = graph ?: return
        val city = findCity(cities, telemetry.destinationCity)
        if (city == null) {
            clear()
            status = if (telemetry.destinationCity.isBlank() || cities.isEmpty()) {
                null
            } else {
                "Ismeretlen célváros: ${telemetry.destinationCity}"
            }
            return
        }
        if (city.name != plannedFor) {
            clear()
            plannedFor = city.name
            plan(network, telemetry, city)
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
            val result = withContext(Dispatchers.Default) {
                network.route(telemetry.x, telemetry.z, telemetry.heading, city.x, city.z)
                    .also { coroutineContext.ensureActive() }
            }
            plannedAt = System.currentTimeMillis()
            offFrames = 0
            if (result != null) {
                route = result
                segment = 0
                guidance = guidance(result.maneuvers, 0.0)
                status = null
            } else if (route == null) {
                status = "Innen nem találok útvonalat"
            }
        }
    }
}
