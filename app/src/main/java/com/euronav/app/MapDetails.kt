package com.euronav.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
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
const val BUILDINGS_UNTIL = 2.1

/** Egy elkészített darab mérete képpontban, körben egy képpont átfedéssel a szomszédokkal. */
private const val PATCH = 512
private const val MAX_PATCHES = 130
private const val WORKERS = 3
private const val MAX_CELLS = 220

/** Ennél szélesebb (méter) az út főút: más színű, mint a mellékutak. */
private const val MAJOR_WIDTH = 10.5f

/** Az utak szegélye képpontban. */
private const val EDGE_PIXELS = 2.5

/**
 * Éles közeli térkép alakzatokból. A háttérben darabokban (képként) készül el az éppen szükséges
 * nagyításokban, így képkockánként csak a kész darabokat kell a helyükre tenni.
 */
class MapDetails(context: Context, private val scope: CoroutineScope) {
    private class Cell(
        val buildings: Path,
        val areas: Array<Path?>,
        val pieces: Array<Path?>,
        val roads: Map<Float, Path>,
    )

    /** Amiből rajzolunk; ha bármelyik változik, minden darab újra készül. */
    private class Source(val shapes: MapShapes, val buildings: Buildings?) {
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
            val houses = Path()
            for (c in buildings?.inCell(cx, cz).orEmpty()) houses.polygon(c)
            val areas = arrayOfNulls<Path>(16)
            // Alsó réteg mellék- és főút, majd a felső réteg ugyanígy.
            val pieces = arrayOfNulls<Path>(4)
            val surfaces = HashMap<Float, Path>()
            shapes.forEachArea(cx, cz) { layer, corners ->
                (areas[layer] ?: Path().also { areas[layer] = it }).polygon(corners)
            }
            shapes.forEachPiece(cx, cz, MAJOR_WIDTH) { over, major, corners ->
                val layer = (if (over) 2 else 0) + (if (major) 1 else 0)
                (pieces[layer] ?: Path().also { pieces[layer] = it }).polygon(corners)
            }
            shapes.forEachRoad(cx, cz) { width, line ->
                val path = surfaces.getOrPut(width) { Path() }
                path.moveTo(line[0], line[1])
                for (i in 2 until line.size step 2) path.lineTo(line[i], line[i + 1])
            }
            // A befoglaló méretet előre kiszámoljuk: onnantól több szálról is rajzolható.
            val box = RectF()
            (areas.toList() + pieces + surfaces.values + houses).forEach { it?.computeBounds(box, true) }
            return Cell(houses, areas, pieces, surfaces)
        }

        private fun Path.polygon(corners: FloatArray) {
            moveTo(corners[0], corners[1])
            for (i in 2 until corners.size step 2) lineTo(corners[i], corners[i + 1])
            close()
        }
    }

    private data class Key(val level: Int, val x: Int, val z: Int, val night: Boolean)

    private val shapesFile = BridgeFile(context, "map.bin")
    private val buildingsFile = BridgeFile(context, "buildings.bin")
    private var shapes by mutableStateOf<MapShapes?>(null)
    var buildings by mutableStateOf<Buildings?>(null)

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
    private val target = RectF()

    /**
     * A térkép elforgatott rajzterében hívandó.
     * @param anchorX a nézet közepének (center) helye a vásznon
     */
    fun draw(
        canvas: Canvas,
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
        if (old == null || old.shapes !== surface || old.buildings !== houses) {
            source = Source(surface, houses)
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

        val ready = ArrayList<Key>()
        val missing = ArrayList<Pair<Key, Double>>()
        for (x in floor((centerX - reach) / side).toInt()..floor((centerX + reach) / side).toInt()) {
            for (z in floor((centerZ - reach) / side).toInt()..floor((centerZ + reach) / side).toInt()) {
                val middleX = (x + 0.5) * side
                val middleZ = (z + 0.5) * side
                // Kicsit nagyobb körben készítjük elő, hogy mire odaérünk, meglegyen.
                if (!visible(middleX, middleZ, side * 1.1)) continue
                val key = Key(level, x, z, night)
                if (key in patches) ready.add(key) else missing.add(key to hypot(middleX - centerX, middleZ - centerZ))
            }
        }
        if (missing.isNotEmpty()) {
            // Amíg készülnek, a más nagyításhoz már meglévő darabok töltik ki a helyüket.
            for (other in listOf(level + 2, level + 1, level - 1)) {
                val size = PATCH * base * 2.0.pow(other)
                for (key in patches.keys.filter { it.level == other && it.night == night }) {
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
        val colors = mapColors(key.night)
        canvas.drawColor(colors.land)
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

        val areaColors = intArrayOf(colors.yard, colors.sand, colors.block, colors.green)
        fun areas(layers: IntRange) {
            for (layer in layers) {
                fill.color = areaColors[layer % 4]
                each { cell -> cell.areas[layer]?.let { canvas.drawPath(it, fill) } }
            }
        }

        // Előbb minden út szegélye, utána a burkolatok, így a csomópontokban nem fut vonal az úton át.
        val edge = (EDGE_PIXELS * 2 * resolution).toFloat()
        fun edges(layer: Int) {
            stroke.color = colors.roadEdge
            stroke.strokeWidth = edge
            each { cell -> for (n in 0..1) cell.pieces[layer + n]?.let { canvas.drawPath(it, stroke) } }
        }

        fun pieces(layer: Int) {
            for (n in 0..1) {
                fill.color = if (n == 0) colors.minorRoad else colors.majorRoad
                each { cell -> cell.pieces[layer + n]?.let { canvas.drawPath(it, fill) } }
            }
        }

        fun roads(grow: Float, color: (Float) -> Int) {
            for (major in listOf(true, false)) each { cell ->
                for ((width, path) in cell.roads) {
                    if (width >= MAJOR_WIDTH != major) continue
                    stroke.color = color(width)
                    stroke.strokeWidth = width + grow
                    canvas.drawPath(path, stroke)
                }
            }
        }
        areas(0..11)
        if (resolution / base * CLOSEST_ZOOM <= BUILDINGS_UNTIL) {
            fill.color = colors.roof
            stroke.color = colors.houseLine
            stroke.strokeWidth = (1.5 * resolution).toFloat()
            each {
                canvas.drawPath(it.buildings, fill)
                canvas.drawPath(it.buildings, stroke)
            }
        }
        edges(0)
        roads(edge) { colors.roadEdge }
        pieces(0)
        roads(0f) { if (it >= MAJOR_WIDTH) colors.majorRoad else colors.minorRoad }
        areas(12..15)
        edges(2)
        pieces(2)
        // A videomemóriába már itt, a háttérben kerül át, nem az első megjelenítésekor.
        return bitmap.copy(Bitmap.Config.HARDWARE, false)?.also { bitmap.recycle() } ?: bitmap
    }
}
