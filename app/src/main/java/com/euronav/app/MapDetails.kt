package com.euronav.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/** Eddig a nézetig (méter/dp) rajzoljuk a térképet alakzatokból a képek helyett. */
private const val SHAPES_UNTIL = 3.2

/** Ennyi képernyőmagasságnyira előre; távolabb a képek is élesek. */
private const val SHAPES_AHEAD = 1.2f

/** Az épületek eddig a nézetig látszanak. */
private const val BUILDINGS_UNTIL = 2.1

private const val LANE_WIDTH = 4.9f

/** Egy elkészített darab mérete képpontban, körben egy képpont átfedéssel a szomszédokkal. */
private const val PATCH = 512
private const val MAX_PATCHES = 130
private const val WORKERS = 3
private const val MAX_CELLS = 220

private const val GROUND = 0xFF484E66.toInt()
private const val BUILDING = 0xFF6A7190.toInt()
private const val BUILDING_EDGE = 0xFF8A92B0.toInt()

/** Burkolat (a sávok ennél világosabbak), telephely, épület, zöldterület. */
private val AREA_COLORS = intArrayOf(0xFFD6DAE6.toInt(), 0xFFECCB99.toInt(), 0xFFE1A338.toInt(), 0xFFAACB96.toInt())

/**
 * Éles közeli térkép alakzatokból. A háttérben darabokban (képként) készül el az éppen szükséges
 * nagyításokban, így képkockánként csak a kész darabokat kell a helyükre tenni.
 */
class MapDetails(context: Context, private val scope: CoroutineScope) {
    private class Cell(
        val lanes: Path,
        val buildings: Path,
        val areas: Array<Path?>,
        val pieces: Array<Path?>,
        val roads: Map<Float, Path>,
    )

    /** Amiből rajzolunk; ha bármelyik változik, minden darab újra készül. */
    private class Source(val shapes: MapShapes, val buildings: Buildings?, val graph: RoadGraph?) {
        private val cells = object : LinkedHashMap<Long, Cell>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<Long, Cell>) = size > MAX_CELLS
        }

        fun cell(cx: Int, cz: Int): Cell {
            val key = detailKey(cx, cz)
            synchronized(cells) { cells[key] }?.let { return it }
            val built = build(cx, cz)
            synchronized(cells) { cells[key] = built }
            return built
        }

        private fun build(cx: Int, cz: Int): Cell {
            val lanes = Path()
            val originX = (cx * DETAIL_CELL).toFloat()
            val originZ = (cz * DETAIL_CELL).toFloat()
            graph?.forEachRoadIn(cx, cz) { line ->
                lanes.moveTo(line[0] - originX, line[1] - originZ)
                for (i in 2 until line.size step 2) lanes.lineTo(line[i] - originX, line[i + 1] - originZ)
            }
            val houses = Path()
            for (c in buildings?.inCell(cx, cz).orEmpty()) houses.polygon(c)
            val areas = arrayOfNulls<Path>(16)
            val pieces = arrayOfNulls<Path>(2)
            val surfaces = HashMap<Float, Path>()
            shapes.forEachArea(cx, cz) { layer, corners ->
                (areas[layer] ?: Path().also { areas[layer] = it }).polygon(corners)
            }
            shapes.forEachPiece(cx, cz) { over, corners ->
                val layer = if (over) 1 else 0
                (pieces[layer] ?: Path().also { pieces[layer] = it }).polygon(corners)
            }
            shapes.forEachRoad(cx, cz) { width, line ->
                val path = surfaces.getOrPut(width) { Path() }
                path.moveTo(line[0], line[1])
                for (i in 2 until line.size step 2) path.lineTo(line[i], line[i + 1])
            }
            // A befoglaló méretet előre kiszámoljuk: onnantól több szálról is rajzolható.
            val box = RectF()
            (areas.toList() + pieces + surfaces.values + lanes + houses).forEach { it?.computeBounds(box, true) }
            return Cell(lanes, houses, areas, pieces, surfaces)
        }

        private fun Path.polygon(corners: FloatArray) {
            moveTo(corners[0], corners[1])
            for (i in 2 until corners.size step 2) lineTo(corners[i], corners[i + 1])
            close()
        }
    }

    private data class Key(val level: Int, val x: Int, val z: Int)

    private val shapesFile = BridgeFile(context, "map.bin")
    private val buildingsFile = BridgeFile(context, "buildings.bin")
    private var shapes by mutableStateOf<MapShapes?>(null)
    private var buildings by mutableStateOf<Buildings?>(null)

    /** Útszámok, határátkelők és más táblák; a térképképekre ezek rá vannak rajzolva. */
    val icons: List<MapIcon> get() = shapes?.icons.orEmpty()
    var images by mutableStateOf<List<ImageBitmap?>>(emptyList())
        private set

    /** Ebben a nézetben alakzatokból rajzolunk, nem kellenek a részletes képek. */
    fun coversTiles(unitsPerDp: Double): Boolean = shapes != null && unitsPerDp <= SHAPES_UNTIL

    suspend fun load(host: String) {
        if (host.isBlank()) return
        while (buildings == null) {
            buildings = withContext(Dispatchers.IO) { buildingsFile.fetch(host) { Buildings.read(it) } }
            if (buildings == null) delay(30_000)
        }
    }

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

    // Innentől minden mező csak a fő szálról érhető el.
    private var source: Source? = null
    private val patches = LinkedHashMap<Key, Bitmap>(64, 0.75f, true)
    private val rendering = HashSet<Key>()
    private var wanted: List<Key> = emptyList()

    /** Minden elkészült darabnál nő, hogy a térkép újrarajzolódjon. */
    private var version by mutableIntStateOf(0)

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val nightFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.45f, 0.48f, 0.6f, 1f) })
    private val target = RectF()

    /**
     * A térkép elforgatott rajzterében hívandó.
     * @param anchorX a nézet közepének (center) helye a vásznon
     */
    fun draw(
        canvas: Canvas,
        network: RoadGraph?,
        night: Boolean,
        anchorX: Float,
        anchorY: Float,
        centerX: Double,
        centerZ: Double,
        bearing: Double,
        unitsPerDp: Double,
        density: Float,
        view: Perspective,
    ) {
        version // olvasás: új darabnál újrarajzol
        val surface = shapes
        val houses = buildings
        if (surface == null || unitsPerDp > SHAPES_UNTIL) return
        val old = source
        if (old == null || old.shapes !== surface || old.buildings !== houses || old.graph !== network) {
            source = Source(surface, houses, network)
            patches.clear()
            rendering.clear()
        }

        val unitsPerPx = unitsPerDp / density
        // A legközelebbi nézetben pont egy az egyhez; a köztes nagyításokhoz a legközelebbi, kettes léptékű változat.
        val base = CLOSEST_ZOOM / density
        val level = floor(ln(unitsPerPx * 1.4 / base) / ln(2.0)).toInt().coerceAtLeast(0)
        val side = PATCH * base * 2.0.pow(level)
        val limit = view.height * SHAPES_AHEAD
        val reach = hypot(limit, view.halfWidth(limit)) * unitsPerPx + side
        val c = cos(bearing)
        val s = sin(bearing)
        fun visible(x: Double, z: Double, half: Double): Boolean {
            val dx = (x - centerX) / unitsPerPx
            val dz = (z - centerZ) / unitsPerPx
            return view.isVisible((dx * c + dz * s).toFloat(), (dx * s - dz * c).toFloat(), (half / unitsPerPx).toFloat(), limit)
        }

        fun place(key: Key, bitmap: Bitmap, size: Double) {
            val scale = (size / PATCH / unitsPerPx).toFloat()
            val left = anchorX + ((key.x * size - centerX) / unitsPerPx).toFloat()
            val top = anchorY + ((key.z * size - centerZ) / unitsPerPx).toFloat()
            target.set(left - scale, top - scale, left + (PATCH + 1) * scale, top + (PATCH + 1) * scale)
            canvas.drawBitmap(bitmap, null, target, paint)
        }

        paint.colorFilter = if (night) nightFilter else null
        val ready = ArrayList<Key>()
        val missing = ArrayList<Pair<Key, Double>>()
        for (x in floor((centerX - reach) / side).toInt()..floor((centerX + reach) / side).toInt()) {
            for (z in floor((centerZ - reach) / side).toInt()..floor((centerZ + reach) / side).toInt()) {
                val middleX = (x + 0.5) * side
                val middleZ = (z + 0.5) * side
                // Kicsit nagyobb körben készítjük elő, hogy mire odaérünk, meglegyen.
                if (!visible(middleX, middleZ, side * 1.1)) continue
                val key = Key(level, x, z)
                if (key in patches) ready.add(key) else missing.add(key to hypot(middleX - centerX, middleZ - centerZ))
            }
        }
        if (missing.isNotEmpty()) {
            // Amíg készülnek, a más nagyításhoz már meglévő darabok töltik ki a helyüket.
            for (other in listOf(level + 2, level + 1, level - 1)) {
                val size = PATCH * base * 2.0.pow(other)
                for (key in patches.keys.filter { it.level == other }) {
                    if (visible((key.x + 0.5) * size, (key.z + 0.5) * size, size * 0.71)) place(key, patches.getValue(key), size)
                }
            }
        }
        for (key in ready) place(key, patches.getValue(key), side)
        wanted = missing.sortedBy { it.second }.map { it.first }
        renderNext(base)
    }

    private fun renderNext(base: Double) {
        val from = source ?: return
        for (key in wanted) {
            if (rendering.size >= WORKERS) return
            if (key in patches || !rendering.add(key)) continue
            scope.launch {
                val bitmap = withContext(Dispatchers.Default) { render(from, key, base) }
                if (source !== from) return@launch // közben kicserélődött a térkép
                rendering.remove(key)
                patches[key] = bitmap
                while (patches.size > MAX_PATCHES) patches.remove(patches.keys.first())
                version++
                renderNext(base)
            }
        }
    }

    private fun render(from: Source, key: Key, base: Double): Bitmap {
        val resolution = base * 2.0.pow(key.level)
        val side = PATCH * resolution
        val left = key.x * side - resolution
        val top = key.z * side - resolution
        val full = side + 2 * resolution
        val bitmap = Bitmap.createBitmap(PATCH + 2, PATCH + 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(GROUND)
        val cells = ArrayList<Triple<Int, Int, Cell>>()
        for (cx in detailCell(left)..detailCell(left + full)) {
            for (cz in detailCell(top)..detailCell(top + full)) cells.add(Triple(cx, cz, from.cell(cx, cz)))
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val scale = (1 / resolution).toFloat()
        fun each(block: (Cell) -> Unit) {
            for ((cx, cz, cell) in cells) {
                canvas.save()
                canvas.scale(scale, scale)
                canvas.translate((cx * DETAIL_CELL - left).toFloat(), (cz * DETAIL_CELL - top).toFloat())
                block(cell)
                canvas.restore()
            }
        }

        fun areas(layers: IntRange) {
            for (layer in layers) {
                fill.color = AREA_COLORS[layer % 4]
                each { cell -> cell.areas[layer]?.let { canvas.drawPath(it, fill) } }
            }
        }

        fun pieces(layer: Int) {
            fill.color = AREA_COLORS[0]
            each { cell -> cell.pieces[layer]?.let { canvas.drawPath(it, fill) } }
        }
        areas(0..11)
        if (resolution / base * CLOSEST_ZOOM <= BUILDINGS_UNTIL) {
            fill.color = BUILDING
            stroke.color = BUILDING_EDGE
            stroke.strokeWidth = (1.5 * resolution).toFloat()
            each {
                canvas.drawPath(it.buildings, fill)
                canvas.drawPath(it.buildings, stroke)
            }
        }
        pieces(0)
        areas(12..15)
        pieces(1)
        stroke.color = AREA_COLORS[0]
        each { cell ->
            for ((width, path) in cell.roads) {
                stroke.strokeWidth = width
                canvas.drawPath(path, stroke)
            }
        }
        stroke.color = -1
        stroke.strokeWidth = LANE_WIDTH
        each { canvas.drawPath(it.lanes, stroke) }
        // A videomemóriába már itt, a háttérben kerül át, nem az első megjelenítésekor.
        return bitmap.copy(Bitmap.Config.HARDWARE, false)?.also { bitmap.recycle() } ?: bitmap
    }
}
