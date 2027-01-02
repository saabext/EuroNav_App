package com.euronav.app

import kotlin.math.cos
import kotlin.math.sin

/**
 * A hátradöntött térkép távlata: mintha a kamiont hátulról, felülről követné egy kamera.
 * Minden hossz a képernyő magasságához viszonyított vagy képpontban értendő.
 */
class Perspective(val width: Float, val height: Float) {
    private val sine = sin(Math.toRadians(TILT_DEGREES)).toFloat()
    private val cosine = cos(Math.toRadians(TILT_DEGREES)).toFloat()

    /** A kamera távolsága a térkép síkjától. */
    val camera = height * CAMERA_DISTANCE

    /** A kamion helye a képernyőn. */
    val truckX = width / 2
    val truckY = height * TRUCK_Y

    /** Meddig kell rajzolni a kamion elé, illetve mögé; távolabb már a pára takar. */
    val ahead = height * AHEAD
    val behind = height * BEHIND

    /** Kicsinyítés a kamiontól [forward] képpontnyira előre. */
    fun scale(forward: Float): Float = camera / (camera + forward * sine)

    fun screenX(right: Float, forward: Float): Float = truckX + right * scale(forward)
    fun screenY(forward: Float): Float = truckY - forward * cosine * scale(forward)

    /** Mint a [scale], de a talaj fölött [up] képponttal. */
    fun scale(forward: Float, up: Float): Float = camera / (camera + forward * sine - up * cosine)
    fun screenX(right: Float, forward: Float, up: Float): Float = truckX + right * scale(forward, up)
    fun screenY(forward: Float, up: Float): Float = truckY - (forward * cosine + up * sine) * scale(forward, up)

    /** A képernyő pontja alatt lévő hely a térképen (jobbra, előre); null a horizont párájában. */
    fun groundAt(x: Float, y: Float): Pair<Float, Float>? {
        if (y < height * HAZE_FULL) return null
        val up = truckY - y
        val divisor = cosine * camera - up * sine
        if (divisor <= 0f) return null
        val forward = up * camera / divisor
        return if (forward > ahead) null else (x - truckX) / scale(forward) to forward
    }

    /** Ennyire oldalt lévő pont látszik még a kamiontól [forward] távolságra. */
    fun halfWidth(forward: Float): Float = width / 2 / scale(forward.coerceAtLeast(0f))

    /** Látszik-e a [margin] sugarú környezetével együtt. */
    fun isVisible(right: Float, forward: Float, margin: Float, limit: Float = ahead): Boolean =
        forward <= limit + margin && forward >= -behind - margin &&
            kotlin.math.abs(right) <= halfWidth(forward + margin) + margin

    companion object {
        const val TILT_DEGREES = 57.0
        const val TRUCK_Y = 0.76f
        const val CAMERA_DISTANCE = 1.4f
        const val AHEAD = 2.8f
        const val BEHIND = 0.4f

        /** A pára a képernyő tetejétől eddig tart, illetve eddig teljesen fedő (a magasság arányában). */
        const val HAZE_END = 0.3f
        const val HAZE_FULL = 0.2f
    }
}
