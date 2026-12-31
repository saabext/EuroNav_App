package com.euronav.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Ennél tágabb nézetben (méter/dp) már csak a térképképek látszanak; előtte fokozatosan elhalványul. */
private const val DETAIL_UNTIL = 2.0
private const val DETAIL_FULL = 1.5

private const val LANE_WIDTH = 4.9f
private const val MAX_CELLS = 200
private const val NEW_CELLS_PER_FRAME = 12

/** Közeli nézet: az utak éles vonalakként és az épületek alaprajza a (közelről elmosódott) térképképek fölött. */
class MapDetails(context: Context) {
    private class Cell(val roads: Path, val buildings: Path)

    private val file = BridgeFile(context, "buildings.bin")
    private var buildings by mutableStateOf<Buildings?>(null)
    private var graph: RoadGraph? = null
    private var source: Buildings? = null
    private val cells = LinkedHashMap<Long, Cell>(64, 0.75f, true)

    suspend fun load(host: String) {
        if (host.isBlank()) return
        while (buildings == null) {
            buildings = withContext(Dispatchers.IO) { file.fetch(host) { Buildings.read(it) } }
            if (buildings == null) delay(30_000)
        }
    }

    private fun build(cx: Int, cz: Int): Cell {
        val roads = Path()
        val originX = (cx * DETAIL_CELL).toFloat()
        val originZ = (cz * DETAIL_CELL).toFloat()
        graph?.forEachRoadIn(cx, cz) { line ->
            roads.moveTo(line[0] - originX, line[1] - originZ)
            for (i in 2 until line.size step 2) roads.lineTo(line[i] - originX, line[i + 1] - originZ)
        }
        val shapes = Path()
        for (c in source?.inCell(cx, cz).orEmpty()) {
            shapes.moveTo(c[0], c[1])
            for (i in 2 until 8 step 2) shapes.lineTo(c[i], c[i + 1])
            shapes.close()
        }
        return Cell(roads, shapes)
    }

    /** A térkép elforgatott rajzterében hívandó; az `anchor` a nézet közepének (center) képpontja. */
    fun draw(
        scope: DrawScope,
        network: RoadGraph?,
        night: Boolean,
        anchor: Offset,
        centerX: Double,
        centerZ: Double,
        bearing: Double,
        unitsPerPx: Double,
        unitsPerDp: Double,
    ) {
        val shapes = buildings
        if (network !== graph || shapes !== source) {
            graph = network
            source = shapes
            cells.clear()
        }
        val alpha = ((DETAIL_UNTIL - unitsPerDp) / (DETAIL_UNTIL - DETAIL_FULL)).coerceIn(0.0, 1.0).toFloat()
        if (alpha == 0f || (network == null && shapes == null)) return

        // Csak a képernyőre eső négyzetek: oldalt, előre és hátra külön határral.
        val margin = DETAIL_CELL * 0.75
        val side = scope.size.width / 2 * unitsPerPx + margin
        val ahead = anchor.y * unitsPerPx + margin
        val behind = (scope.size.height - anchor.y) * unitsPerPx + margin
        val reach = maxOf(side, ahead)
        val visible = ArrayList<Triple<Int, Int, Double>>()
        for (cx in detailCell(centerX - reach)..detailCell(centerX + reach)) {
            for (cz in detailCell(centerZ - reach)..detailCell(centerZ + reach)) {
                val dx = (cx + 0.5) * DETAIL_CELL - centerX
                val dz = (cz + 0.5) * DETAIL_CELL - centerZ
                val forward = dx * sin(bearing) - dz * cos(bearing)
                val right = dx * cos(bearing) + dz * sin(bearing)
                if (abs(right) <= side && forward <= ahead && forward >= -behind) {
                    visible.add(Triple(cx, cz, dx * dx + dz * dz))
                }
            }
        }
        visible.sortBy { it.third }
        var budget = NEW_CELLS_PER_FRAME
        val ready = visible.mapNotNull { (cx, cz, _) ->
            val key = detailKey(cx, cz)
            val cell = cells[key] ?: if (budget-- > 0) build(cx, cz).also { cells[key] = it } else null
            cell?.let { Triple(cx, cz, it) }
        }
        while (cells.size > MAX_CELLS) cells.remove(cells.keys.first())

        val fill = shade(Color(0xFF6A7190), night)
        val outline = shade(Color(0xFF8A92B0), night)
        val road = shade(Color.White, night)
        val pixel = unitsPerPx.toFloat()
        fun each(block: DrawScope.(Cell) -> Unit) {
            for ((cx, cz, cell) in ready) {
                val left = ((cx * DETAIL_CELL - centerX) / unitsPerPx).toFloat() + anchor.x
                val top = ((cz * DETAIL_CELL - centerZ) / unitsPerPx).toFloat() + anchor.y
                scope.withTransform({
                    translate(left, top)
                    scale(1 / pixel, 1 / pixel, Offset.Zero)
                }) { block(cell) }
            }
        }
        each {
            drawPath(it.buildings, fill, alpha)
            drawPath(it.buildings, outline, alpha, Stroke(width = 1.5f * pixel))
        }
        val stroke = Stroke(width = LANE_WIDTH, cap = StrokeCap.Round, join = StrokeJoin.Round)
        each { drawPath(it.roads, road, alpha, stroke) }
    }

    /** Éjjel ugyanaz a sötétítés, mint a térképképeken. */
    private fun shade(color: Color, night: Boolean) =
        if (night) Color(color.red * 0.45f, color.green * 0.48f, color.blue * 0.6f) else color
}
