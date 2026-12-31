package com.euronav.app

import kotlin.math.cos
import kotlin.math.sin

/** Kézzel elmozdított nézet. Ha nincs ilyen, a térkép a kamiont követi. */
data class FreeView(val x: Double, val z: Double, val bearing: Double)

/**
 * Ujjmozdulat alkalmazása a nézetre.
 * @param panX képernyőn mért elmozdulás jobbra, pixelben
 * @param panY képernyőn mért elmozdulás lefelé, pixelben (a döntéssel már korrigálva)
 * @param rotationDegrees a kétujjas forgatás, az óramutató járása szerint
 */
fun FreeView.moved(panX: Double, panY: Double, rotationDegrees: Double, unitsPerPx: Double): FreeView {
    val dx = panX * cos(bearing) - panY * sin(bearing)
    val dz = panX * sin(bearing) + panY * cos(bearing)
    return FreeView(
        x = x - dx * unitsPerPx,
        z = z - dz * unitsPerPx,
        bearing = bearing - Math.toRadians(rotationDegrees),
    )
}
