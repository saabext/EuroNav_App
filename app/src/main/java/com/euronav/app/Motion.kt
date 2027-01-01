package com.euronav.app

import kotlin.math.PI
import kotlin.math.IEEErem
import kotlin.math.hypot

/** A kamion helye és iránya egy pillanatban. */
data class Pose(val x: Double = 0.0, val z: Double = 0.0, val heading: Double = 0.0)

/** Ennyivel a valóság mögött járunk, hogy a következő helyzet is ismert legyen (a híd kb. 60 ms-onként küld). */
private const val DELAY_MS = 110.0

/** Ha késik az adat, legfeljebb ennyi ideig visszük tovább a mozgást az utolsó sebességgel. */
private const val COAST_MS = 300.0

/** Két adat között ekkora ugrás már áthelyezés (komp, betöltés), nem vezetés. */
private const val JUMP_METERS = 60.0

/**
 * A ritkán és egyenetlenül érkező helyzetek közti mozgás kiszámítása minden képkockára. A híd időbélyege
 * szerint halad, ezért a Wi-Fi ingadozása nem látszik rajta.
 */
class Motion {
    private class Sample(val time: Double, val x: Double, val z: Double, val heading: Double)

    private val samples = ArrayDeque<Sample>()

    /** A telefon és a számítógép órájának különbsége a leggyorsabban megérkezett üzenetek alapján. */
    private var offset = 0.0

    /** Ugyanez elsimítva: a pontosítás ne rántsa meg a képet. */
    private var eased = 0.0
    private var easedAt = Double.NaN

    /**
     * @param sentMs a híd időbélyege
     * @param receivedMs a telefon órája a beérkezéskor
     */
    fun add(sentMs: Double, receivedMs: Double, x: Double, z: Double, heading: Double) {
        val last = samples.lastOrNull()
        val late = receivedMs - sentMs
        if (last == null || sentMs <= last.time || sentMs - last.time > 2000 || hypot(x - last.x, z - last.z) > JUMP_METERS) {
            if (last != null && sentMs == last.time) return
            samples.clear()
            offset = late
            eased = late
        } else {
            offset = if (late < offset) late else offset + (late - offset) * 0.01
        }
        // A megtett fordulat folytonos marad, a ±180 foknál sem perdül vissza.
        val turned = samples.lastOrNull()?.let { it.heading + (heading - it.heading).IEEErem(2 * PI) } ?: heading
        samples.addLast(Sample(sentMs, x, z, turned))
        while (samples.size > 12) samples.removeFirst()
    }

    /** A megjelenítendő helyzet a telefon órája szerinti pillanatban; null, ha még nincs adat. */
    fun at(nowMs: Double): Pose? {
        val last = samples.lastOrNull() ?: return null
        val passed = if (easedAt.isNaN()) 0.0 else (nowMs - easedAt).coerceIn(0.0, 100.0)
        easedAt = nowMs
        eased += (offset - eased) * passed / 2000
        val time = nowMs - eased - DELAY_MS
        if (samples.size == 1 || time <= samples.first().time) return samples.first().pose()
        var i = samples.size - 1
        while (i > 1 && samples[i - 1].time > time) i--
        val from = samples[i - 1]
        val to = samples[i]
        // 1 fölött az utolsó szakasz egyenes folytatása.
        val limit = if (to === last) 1 + COAST_MS / (to.time - from.time) else 1.0
        val t = ((time - from.time) / (to.time - from.time)).coerceIn(0.0, limit)
        return Pose(
            from.x + (to.x - from.x) * t,
            from.z + (to.z - from.z) * t,
            from.heading + (to.heading - from.heading) * t.coerceAtMost(2.0),
        )
    }

    private fun Sample.pose() = Pose(x, z, heading)
}
