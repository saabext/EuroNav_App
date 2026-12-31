package com.euronav.app

import kotlin.math.ceil
import kotlin.math.ln

/** A ts-map TileMapInfo.json tartalma: a játékbeli koordináták és a csempék kapcsolata. */
data class MapInfo(
    val x1: Double,
    val x2: Double,
    val y1: Double,
    val y2: Double,
    val tileSize: Int,
    val minZoom: Int,
    val maxZoom: Int,
) {
    /** Hány játékbeli egység egy csempe oldala az adott nagyításon. */
    fun tileSpanX(zoom: Int): Double = (x2 - x1) / (1 shl zoom)
    fun tileSpanY(zoom: Int): Double = (y2 - y1) / (1 shl zoom)

    /** A legkisebb nagyítás, amelynek felbontása eléri a kért egység/pixel értéket. */
    fun zoomFor(unitsPerPixel: Double): Int {
        val wanted = ceil(ln((x2 - x1) / (tileSize * unitsPerPixel)) / ln(2.0)).toInt()
        return wanted.coerceIn(minZoom, maxZoom)
    }

    /** Mint a [zoomFor], de visszalép, amíg a látott terület csempéi beleférnek a keretbe. */
    fun zoomForView(unitsPerPixel: Double, radius: Double, maxTiles: Int): Int {
        var zoom = zoomFor(unitsPerPixel)
        while (zoom > minZoom &&
            (2 * radius / tileSpanX(zoom) + 1) * (2 * radius / tileSpanY(zoom) + 1) > maxTiles
        ) {
            zoom--
        }
        return zoom
    }
}
