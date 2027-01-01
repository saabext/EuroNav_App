package com.euronav.app

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** A ts-map csempék letöltése a hídról, memória- és lemezgyorsítótárral. */
class TileStore(context: Context, private val scope: CoroutineScope) {
    private val http = OkHttpClient.Builder()
        .cache(Cache(File(context.cacheDir, "tiles-logok"), 256L * 1024 * 1024))
        .connectTimeout(3, TimeUnit.SECONDS)
        .build()

    private val memory = object : LruCache<String, ImageBitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val pending = HashSet<String>()
    private val failedAt = HashMap<String, Long>()
    private var host = ""

    @Volatile
    private var lastFailure = ""

    var info by mutableStateOf<MapInfo?>(null)
        private set

    var cities by mutableStateOf<List<City>>(emptyList())
        private set

    /** Minden új csempénél nő, hogy a térkép újrarajzolódjon. */
    var version by mutableIntStateOf(0)
        private set

    suspend fun load(newHost: String) {
        host = newHost
        info = null
        cities = emptyList()
        memory.evictAll()
        failedAt.clear()
        error = null
        if (newHost.isBlank()) return
        while (info == null) {
            info = withContext(Dispatchers.IO) { fetchInfo(newHost) }
            if (info == null) delay(3000)
        }
        cities = withContext(Dispatchers.IO) { fetchCities(newHost) }
    }

    /** Hibaüzenet a legutóbbi sikertelen letöltésről; siker esetén törlődik. */
    var error by mutableStateOf<String?>(null)
        private set

    /** Csak a memóriából olvas, letöltést nem indít. */
    fun peek(zoom: Int, x: Int, y: Int): ImageBitmap? = memory.get("$host/$zoom/$x/$y")

    /** A memóriában lévő csempét adja vissza; ha nincs, elindítja a letöltést. */
    fun get(zoom: Int, x: Int, y: Int): ImageBitmap? {
        val key = "$host/$zoom/$x/$y"
        memory.get(key)?.let { return it }
        val last = failedAt[key]
        if (last != null && System.currentTimeMillis() - last < 15_000) return null
        if (pending.size >= 12 || !pending.add(key)) return null
        val url = "http://$host:25555/tiles/Tiles/$zoom/$x/$y.png"
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                fetch(url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
            }
            pending.remove(key)
            if (bitmap == null) {
                failedAt[key] = System.currentTimeMillis()
                error = "Nem jön meg a csempe: $zoom/$x/$y ($lastFailure)"
            } else {
                error = null
                memory.put(key, bitmap)
                version++
            }
        }
        return null
    }

    private fun fetch(url: String): ByteArray? {
        fun request(cacheOnly: Boolean): ByteArray? = try {
            val builder = Request.Builder().url(url)
            if (cacheOnly) builder.cacheControl(CacheControl.FORCE_CACHE)
            http.newCall(builder.build()).execute().use {
                if (!it.isSuccessful && !cacheOnly) lastFailure = "HTTP ${it.code}"
                if (it.isSuccessful) it.body?.bytes() else null
            }
        } catch (e: Exception) {
            if (!cacheOnly) lastFailure = e.javaClass.simpleName
            null
        }
        return request(false) ?: request(true)
    }

    private fun fetchCities(target: String): List<City> = try {
        val bytes = fetch("http://$target:25555/tiles/Cities.json")
        val array = JSONArray(String(bytes!!, Charsets.UTF_8).removePrefix("\uFEFF"))
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val hungarian = item.optJSONObject("LocalizedNames")?.optString("hu_hu").orEmpty()
            val localized = item.optJSONObject("LocalizedNames")
            val aliases = buildList {
                add(item.getString("Name"))
                localized?.keys()?.forEach { add(localized.optString(it)) }
            }
            City(hungarian.ifBlank { item.getString("Name") }, item.getDouble("X"), item.getDouble("Y"), aliases)
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun fetchInfo(target: String): MapInfo? = try {
        fetch("http://$target:25555/tiles/TileMapInfo.json")?.let { bytes ->
            val root = JSONObject(String(bytes, Charsets.UTF_8).removePrefix("\uFEFF"))
            val map = root.optJSONObject("map") ?: root
            MapInfo(
                x1 = map.getDouble("x1"),
                x2 = map.getDouble("x2"),
                y1 = map.getDouble("y1"),
                y2 = map.getDouble("y2"),
                tileSize = map.optInt("tileSize", 256),
                minZoom = map.optInt("minZoom", 0),
                maxZoom = map.optInt("maxZoom", 8),
            )
        }
    } catch (e: Exception) {
        null
    }
}
