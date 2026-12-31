package com.euronav.app

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** WebSocket kapcsolat a Windows-hídhoz, automatikus újracsatlakozással. */
class BridgeClient(
    private val onFrame: (Telemetry) -> Unit,
    private val onConnected: (Boolean) -> Unit,
) {
    private val http = OkHttpClient.Builder().pingInterval(10, TimeUnit.SECONDS).build()
    private val main = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null
    private var url: String? = null
    private var generation = 0

    fun connect(host: String) {
        close()
        if (host.isBlank()) return
        url = "ws://$host:25555/telemetry"
        open(generation)
    }

    fun close() {
        generation++
        main.removeCallbacksAndMessages(null)
        socket?.cancel()
        socket = null
        url = null
        onConnected(false)
    }

    private fun open(current: Int) {
        val target = url ?: return
        val request = try {
            Request.Builder().url(target).build()
        } catch (e: IllegalArgumentException) {
            return
        }
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = post(current) {
                onConnected(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = parse(text) ?: return
                post(current) { onFrame(frame) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                retry(current)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                retry(current)
        })
    }

    private fun retry(current: Int) = post(current) {
        onConnected(false)
        main.postDelayed({ if (current == generation) open(current) }, 2000)
    }

    private fun post(current: Int, block: () -> Unit) {
        main.post { if (current == generation) block() }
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
            trailerAttached = root.optJSONObject("trailer")?.optBoolean("attached", false) ?: false,
            cargoLoaded = if (job.has("cargoLoaded")) job.optBoolean("cargoLoaded") else null,
            paused = root.optBoolean("gamePaused", false),
        )
    } catch (e: Exception) {
        null
    }
}
