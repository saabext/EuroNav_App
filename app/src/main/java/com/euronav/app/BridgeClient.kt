package com.euronav.app

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val RETRY_MILLIS = 1500L
private const val SILENCE_MILLIS = 6000L

enum class Link { DISCONNECTED, WAITING_FOR_GAME, LIVE }

/**
 * WebSocket kapcsolat a Windows-hídhoz. Amíg be nem zárják, korlátlanul újrapróbálkozik;
 * a némán megszakadt kapcsolatot arról veszi észre, hogy nem jön semmilyen üzenet.
 */
class BridgeClient(
    private val onFrame: (Telemetry) -> Unit,
    private val onLink: (Link) -> Unit,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .pingInterval(5, TimeUnit.SECONDS)
        .build()
    private val main = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null
    private var url: String? = null

    /** Csak a legutóbbi próbálkozás eseményei számítanak. */
    private var attempt = 0
    private var lastMessageAt = 0L

    private val reconnect = Runnable { open() }
    private val watchdog = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() - lastMessageAt > SILENCE_MILLIS) lost(attempt)
            main.postDelayed(this, 1000)
        }
    }

    fun connect(host: String) {
        close()
        if (host.isBlank()) return
        url = "ws://$host:25555/telemetry"
        open()
    }

    /** Hálózatváltáskor azonnal, a várakozást átugorva próbálkozik. */
    fun reconnectNow() {
        if (url == null) return
        onLink(Link.DISCONNECTED)
        open()
    }

    fun close() {
        attempt++
        main.removeCallbacksAndMessages(null)
        socket?.cancel()
        socket = null
        url = null
        onLink(Link.DISCONNECTED)
    }

    private fun open() {
        val request = try {
            Request.Builder().url(url ?: return).build()
        } catch (e: IllegalArgumentException) {
            return
        }
        main.removeCallbacks(reconnect)
        main.removeCallbacks(watchdog)
        socket?.cancel()
        val current = ++attempt
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = post(current) {
                lastMessageAt = SystemClock.elapsedRealtime()
                main.postDelayed(watchdog, 1000)
                onLink(Link.WAITING_FOR_GAME)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val received = System.nanoTime() / 1e6
                val frame = parse(text)?.copy(receivedMs = received)
                post(current) {
                    lastMessageAt = SystemClock.elapsedRealtime()
                    if (frame == null) {
                        onLink(Link.WAITING_FOR_GAME)
                    } else {
                        onLink(Link.LIVE)
                        onFrame(frame)
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                post(current) { lost(current) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                post(current) { lost(current) }
        })
    }

    private fun lost(current: Int) {
        if (current != attempt) return
        attempt++
        main.removeCallbacks(watchdog)
        socket?.cancel()
        onLink(Link.DISCONNECTED)
        main.postDelayed(reconnect, RETRY_MILLIS)
    }

    private fun post(current: Int, block: () -> Unit) {
        main.post { if (current == attempt) block() }
    }

    private fun parse(text: String): Telemetry? = try {
        val root = JSONObject(text)
        val truck = root.getJSONObject("truck")
        val driver = root.optJSONObject("driver") ?: JSONObject()
        val nav = root.optJSONObject("navigation") ?: JSONObject()
        val job = root.optJSONObject("job") ?: JSONObject()
        Telemetry(
            x = truck.getDouble("x"),
            z = truck.getDouble("z"),
            heading = truck.optDouble("heading", 0.0),
            speedKmh = truck.optDouble("speedKmh", 0.0),
            speedLimitKmh = nav.optDouble("navigationSpeedLimit", 0.0),
            gameTime = driver.optString("gameTimeLabel", "12:00"),
            restMinutes = driver.optDouble("nextRestStopMinutes", 0.0),
            routeMeters = nav.optDouble("distanceRemainingMeters", 0.0),
            routeSeconds = nav.optDouble("timeRemainingSeconds", 0.0),
            destinationCity = job.optString("destinationCity", ""),
            destinationCompany = job.optString("destinationCompany", ""),
            destinationCompanyId = job.optString("destinationCompanyId", ""),
            sourceCity = job.optString("sourceCity", ""),
            sourceCompany = job.optString("sourceCompany", ""),
            sourceCompanyId = job.optString("sourceCompanyId", ""),
            cargo = job.optString("cargo", ""),
            cargoTonnes = job.optDouble("cargoMassTonnes", 0.0),
            income = job.optLong("income", 0),
            deliveryMinutes = job.optDouble("remainingDeliveryMinutes", 0.0),
            cargoDamage = job.optDouble("cargoDamage", 0.0),
            trailerAttached = root.optJSONObject("trailer")?.optBoolean("attached", false) ?: false,
            cargoLoaded = if (job.has("cargoLoaded")) job.optBoolean("cargoLoaded") else null,
            paused = root.optBoolean("gamePaused", false),
            gps = nav.optJSONObject("destination")?.let {
                GpsTarget(it.getDouble("x"), it.getDouble("z"), it.optString("pickupCompanyId", ""))
            },
            gpsMissing = nav.optBoolean("destinationNeeded", false) && nav.isNull("destination"),
            fuelLiters = truck.optDouble("fuelLiters", 0.0),
            fuelCapacity = truck.optDouble("fuelCapacityLiters", 0.0),
            fuelRangeKm = truck.optDouble("fuelRangeKm", 0.0),
            fuelWarning = truck.optJSONObject("warnings")?.optBoolean("fuelWarning", false) ?: false,
            sentMs = root.optLong("timestamp", 0),
        )
    } catch (e: Exception) {
        null
    }
}
