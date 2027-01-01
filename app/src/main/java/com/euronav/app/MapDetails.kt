package com.euronav.app

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

/** Ennél tágabb nézetben (méter/dp) már csak a térképképek látszanak; előtte fokozatosan elhalványul. */
private const val DETAIL_UNTIL = 2.0
private const val DETAIL_FULL = 1.5

private const val LANE_WIDTH = 4.9f
private const val MAX_CELLS = 200
private const val NEW_CELLS_PER_FRAME = 4

/** Eddig a nézetig (méter/dp) rajzoljuk a térképet alakzatokból a képek helyett. */
private const val SHAPES_UNTIL = 3.2

/** Ennyi képernyőmagasságnyira előre; távolabb a képek is élesek. */
private const val SHAPES_AHEAD = 1.2f

private val GROUND = Color(0xFF484E66)

/** Burkolat (a sávok ennél világosabbak), telephely, épület, zöldterület. */
private val AREA_COLORS = listOf(Color(0xFFD6DAE6), Color(0xFFECCB99), Color(0xFFE1A338), Color(0xFFAACB96))

/** Közeli nézet: a térkép éles alakzatokból, a közelről elmosódott térképképek helyett. */
class MapDetails(context: Context) {
    private class Cell(
        val lanes: Path,
        val buildings: Path,
        val areas: Array<Path?>,
        val pieces: Array<Path?>,
        val roads: Map<Float, Path>,
    )

    private val shapesFile = BridgeFile(context, "map.bin")
    private var shapes by mutableStateOf<MapShapes?>(null)
    private var shapesSource: MapShapes? = null

    /** Útszámok, határátkelők és más táblák; a térképképekre ezek rá vannak rajzolva. */
    val icons: List<MapIcon> get() = shapes?.icons.orEmpty()
    var images by mutableStateOf<List<ImageBitmap?>>(emptyList())
        private set

    /** Ebben a nézetben alakzatokból rajzolunk, nem kellenek a részletes képek. */
    fun coversTiles(unitsPerDp: Double): Boolean = shapes != null && unitsPerDp <= SHAPES_UNTIL

    suspend fun loadShapes(host: String) {
        if (host.isBlank()) return
        while (shapes == null) {
            val read = withContext(Dispatchers.IO) { shapesFile.fetch(host) { MapShapes.read(it) } }
            images = withContext(Dispatchers.IO) {
                read?.images.orEmpty().map { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            }
            shapes = read
            if (read == null) delay(60_000)
        }
    }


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
        val houses = Path()
        for (c in source?.inCell(cx, cz).orEmpty()) houses.polygon(c)
        val areas = arrayOfNulls<Path>(16)
        val pieces = arrayOfNulls<Path>(2)
        val surfaces = HashMap<Float, Path>()
        shapesSource?.run {
            forEachArea(cx, cz) { layer, corners ->
                (areas[layer] ?: Path().also { areas[layer] = it }).polygon(corners)
            }
            forEachPiece(cx, cz) { over, corners ->
                val layer = if (over) 1 else 0
                (pieces[layer] ?: Path().also { pieces[layer] = it }).polygon(corners)
            }
            forEachRoad(cx, cz) { width, line ->
                val path = surfaces.getOrPut(width) { Path() }
                path.moveTo(line[0], line[1])
                for (i in 2 until line.size step 2) path.lineTo(line[i], line[i + 1])
            }
        }
        return Cell(roads, houses, areas, pieces, surfaces)
    }

    private fun Path.polygon(corners: FloatArray) {
        moveTo(corners[0], corners[1])
        for (i in 2 until corners.size step 2) lineTo(corners[i], corners[i + 1])
        close()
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
        view: Perspective,
    ) {
        val houses = buildings
        val surface = shapes
        if (network !== graph || houses !== source || surface !== shapesSource) {
            graph = network
            source = houses
            shapesSource = surface
            cells.clear()
        }
        val alpha = ((DETAIL_UNTIL - unitsPerDp) / (DETAIL_UNTIL - DETAIL_FULL)).coerceIn(0.0, 1.0).toFloat()
        val covers = coversTiles(unitsPerDp)
        if (!covers && (alpha == 0f || (network == null && houses == null))) return
        val limit = if (covers) view.height * SHAPES_AHEAD else view.ahead

        // Csak a képernyőre eső négyzetek.
        val margin = (DETAIL_CELL * 0.75 / unitsPerPx).toFloat()
        val reach = limit * unitsPerPx + DETAIL_CELL
        val visible = ArrayList<Triple<Int, Int, Double>>()
        for (cx in detailCell(centerX - reach)..detailCell(centerX + reach)) {
            for (cz in detailCell(centerZ - reach)..detailCell(centerZ + reach)) {
                val dx = (cx + 0.5) * DETAIL_CELL - centerX
                val dz = (cz + 0.5) * DETAIL_CELL - centerZ
                val forward = (dx * sin(bearing) - dz * cos(bearing)) / unitsPerPx
                val right = (dx * cos(bearing) + dz * sin(bearing)) / unitsPerPx
                if (view.isVisible(right.toFloat(), forward.toFloat(), margin, limit)) {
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
        val areaColors = AREA_COLORS.map { shade(it, night) }
        if (covers) {
            // Előbb minden négyzet alapja, hogy az egyik ne takarja el a szomszédból átnyúló alakzatot.
            val side = DETAIL_CELL.toFloat() + pixel
            each { drawRect(shade(GROUND, night), size = Size(side, side)) }
            for (layer in 0 until 12) each { cell -> cell.areas[layer]?.let { drawPath(it, areaColors[layer % 4]) } }
        }
        if (alpha > 0f) each {
            drawPath(it.buildings, fill, alpha)
            drawPath(it.buildings, outline, alpha, Stroke(width = 1.5f * pixel))
        }
        if (covers) {
            each { cell -> cell.pieces[0]?.let { drawPath(it, areaColors[0]) } }
            for (layer in 12 until 16) each { cell -> cell.areas[layer]?.let { drawPath(it, areaColors[layer % 4]) } }
            each { cell -> cell.pieces[1]?.let { drawPath(it, areaColors[0]) } }
            each { cell ->
                for ((width, path) in cell.roads) {
                    drawPath(path, areaColors[0], style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
        val stroke = Stroke(width = LANE_WIDTH, cap = StrokeCap.Round, join = StrokeJoin.Round)
        each { drawPath(it.lanes, road, if (covers) 1f else alpha, stroke) }
    }

    /** Éjjel ugyanaz a sötétítés, mint a térképképeken. */
    private fun shade(color: Color, night: Boolean) =
        if (night) Color(color.red * 0.45f, color.green * 0.48f, color.blue * 0.6f) else color
}
