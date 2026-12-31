package com.euronav.app

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** A híd `tiles` mappájából letöltött, a telefonon megőrzött (gzip) adatfájl. */
class BridgeFile(context: Context, private val name: String) {
    private val saved = File(context.filesDir, name)

    /** Frissíti a mentett példányt, ha a híd elérhető, majd beolvassa; null, ha nincs használható fájl. */
    fun <T> fetch(host: String, read: (BufferedInputStream) -> T): T? {
        download("http://$host:25555/tiles/$name")
        return try {
            GZIPInputStream(saved.inputStream(), 64 * 1024).buffered(64 * 1024).use(read)
        } catch (e: Exception) {
            null
        }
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

    private companion object {
        val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
