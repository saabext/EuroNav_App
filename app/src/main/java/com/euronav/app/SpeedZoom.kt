package com.euronav.app

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** A nagyítás határai: ennyi játékbeli méter esik egy dp-re. */
const val CLOSEST_ZOOM = 0.25
const val WIDEST_ZOOM = 8.0

private const val SLOW_KMH = 40.0
private const val FAST_KMH = 70.0

/** 70 km/h felett ekkora nézetben, a hátradöntött térképen a következő néhány km látszik az útból. */
const val FAST_ZOOM = 2.5

/** Ennyi idő alatt teszi meg a nagyítás a hátralévő út kétharmadát. */
private const val SMOOTH_SECONDS = 1.2

/** 40 km/h alatt teljesen közel, 70 felett tág nézet, közte egyenletes (arányos) átmenet. */
fun zoomForSpeed(kmh: Double): Double {
    val t = ((abs(kmh) - SLOW_KMH) / (FAST_KMH - SLOW_KMH)).coerceIn(0.0, 1.0)
    return exp(ln(CLOSEST_ZOOM) + t * (ln(FAST_ZOOM) - ln(CLOSEST_ZOOM)))
}

/** A következő képkocka nagyítása: simán közelít a célhoz, hogy fékezéskor se ugráljon a térkép. */
fun approachZoom(current: Double, target: Double, seconds: Double): Double {
    if (abs(ln(target / current)) < 0.002) return target
    val step = 1 - exp(-seconds.coerceIn(0.0, 1.0) / SMOOTH_SECONDS)
    return exp(ln(current) + (ln(target) - ln(current)) * step)
}
