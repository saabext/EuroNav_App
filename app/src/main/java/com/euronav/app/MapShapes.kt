package com.euronav.app

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Egy tábla (útszám, határ, kompkikötő…) a térképen; [image] a [MapShapes.images] sorszáma. */
class MapIcon(val image: Int, val x: Double, val z: Double)

/**
 * A `map.bin`: a térkép alakzatai, amelyekből a térképképek is készültek. Ezekből a közeli nézet
 * bármekkora nagyításnál éles marad. A koordináták 0,1 méterben, világhelyzetben vannak.
 */
class MapShapes private constructor(
    /** Terület rétege: 0–15, rajzolási sorrendben; a 4-gyel osztott maradék a szín. */
    private val layers: ByteArray,
    private val lines: Lines,
    /** Csomóponti útdarabonként: x, z, x2, z2, szélesség az elején és a végén. */
    private val pieces: IntArray,
    private val pieceOver: ByteArray,
    private val roads: Lines,
    private val roadWidths: IntArray,
    val images: List<ByteArray>,
    val icons: List<MapIcon>,
) {
    /** Pontsorok egymás után: az i. a first[i] until first[i + 1] pontokból áll. */
    private class Lines(val first: IntArray, val points: IntArray)

    private val areaCells = HashMap<Long, IntList>()
    private val pieceCells = HashMap<Long, IntList>()
    private val roadCells = HashMap<Long, IntList>()

    init {
        for (i in layers.indices) register(areaCells, lines, i, 0)
        for (i in roadWidths.indices) register(roadCells, roads, i, roadWidths[i] / 2)
        for (i in pieceOver.indices) {
            val p = 6 * i
            val margin = maxOf(pieces[p + 4], pieces[p + 5]) / 2
            register(
                pieceCells, i,
                minOf(pieces[p], pieces[p + 2]) - margin, minOf(pieces[p + 1], pieces[p + 3]) - margin,
                maxOf(pieces[p], pieces[p + 2]) + margin, maxOf(pieces[p + 1], pieces[p + 3]) + margin,
            )
        }
    }

    private fun register(cells: HashMap<Long, IntList>, lines: Lines, i: Int, margin: Int) {
        var x0 = Int.MAX_VALUE
        var z0 = Int.MAX_VALUE
        var x1 = Int.MIN_VALUE
        var z1 = Int.MIN_VALUE
        for (p in lines.first[i] until lines.first[i + 1]) {
            x0 = minOf(x0, lines.points[2 * p])
            x1 = maxOf(x1, lines.points[2 * p])
            z0 = minOf(z0, lines.points[2 * p + 1])
            z1 = maxOf(z1, lines.points[2 * p + 1])
        }
        register(cells, i, x0 - margin, z0 - margin, x1 + margin, z1 + margin)
    }

    private fun register(cells: HashMap<Long, IntList>, i: Int, x0: Int, z0: Int, x1: Int, z1: Int) {
        for (cx in detailCell(x0 / 10.0)..detailCell(x1 / 10.0)) {
            for (cz in detailCell(z0 / 10.0)..detailCell(z1 / 10.0)) cells.getOrPut(detailKey(cx, cz)) { IntList() }.add(i)
        }
    }

    private fun local(lines: Lines, i: Int, cx: Int, cz: Int): FloatArray {
        val from = lines.first[i]
        return FloatArray(2 * (lines.first[i + 1] - from)) { n ->
            val cell = if (n % 2 == 0) cx else cz
            (lines.points[2 * from + n] / 10.0 - cell * DETAIL_CELL).toFloat()
        }
    }

    /** A négyzetet érintő területek: réteg és sarkok a négyzet bal felső sarkához képest, egységes körüljárással. */
    fun forEachArea(cx: Int, cz: Int, block: (Int, FloatArray) -> Unit) {
        val list = areaCells[detailKey(cx, cz)] ?: return
        for (n in 0 until list.size) block(layers[list[n]].toInt(), clockwise(local(lines, list[n], cx, cz)))
    }

    /** Utak: szélesség (méter) és pontok. */
    fun forEachRoad(cx: Int, cz: Int, block: (Float, FloatArray) -> Unit) {
        val list = roadCells[detailKey(cx, cz)] ?: return
        for (n in 0 until list.size) block(roadWidths[list[n]] / 10f, local(roads, list[n], cx, cz))
    }

    /**
     * Csomóponti útdarabok sokszögei: trapézok és a két végükön lekerekítő körök, hogy a törésekben ne
     * maradjon hézag. Az első érték: felső rétegben van-e, a második: eléri-e a [majorWidth] szélességet.
     */
    fun forEachPiece(cx: Int, cz: Int, majorWidth: Float, block: (Boolean, Boolean, FloatArray) -> Unit) {
        val list = pieceCells[detailKey(cx, cz)] ?: return
        for (n in 0 until list.size) {
            val p = 6 * list[n]
            val over = pieceOver[list[n]] != 0.toByte()
            val x = (pieces[p] / 10.0 - cx * DETAIL_CELL).toFloat()
            val z = (pieces[p + 1] / 10.0 - cz * DETAIL_CELL).toFloat()
            val x2 = (pieces[p + 2] / 10.0 - cx * DETAIL_CELL).toFloat()
            val z2 = (pieces[p + 3] / 10.0 - cz * DETAIL_CELL).toFloat()
            val a = pieces[p + 4] / 20f
            val b = pieces[p + 5] / 20f
            val length = hypot(x2 - x, z2 - z)
            if (length == 0f) continue
            val nx = -(z2 - z) / length
            val nz = (x2 - x) / length
            val body = floatArrayOf(
                x + nx * a, z + nz * a, x2 + nx * b, z2 + nz * b, x2 - nx * b, z2 - nz * b, x - nx * a, z - nz * a,
            )
            val major = 2 * maxOf(a, b) >= majorWidth
            block(over, major, clockwise(body))
            block(over, major, disc(x, z, a))
            block(over, major, disc(x2, z2, b))
        }
    }

    companion object {
        private const val DISC_CORNERS = 12

        private fun disc(x: Float, z: Float, radius: Float) = clockwise(
            FloatArray(2 * DISC_CORNERS) {
                val angle = 2 * PI * (it / 2) / DISC_CORNERS
                if (it % 2 == 0) x + radius * cos(angle).toFloat() else z + radius * sin(angle).toFloat()
            },
        )

        /** Azonos körüljárás kell, különben az egymást fedő alakzatok kioltanák egymást. */
        private fun clockwise(points: FloatArray): FloatArray {
            var area = 0f
            val size = points.size
            for (i in 0 until size step 2) {
                area += points[i] * points[(i + 3) % size] - points[(i + 2) % size] * points[i + 1]
            }
            if (area >= 0) return points
            return FloatArray(size) { points[size - 2 - (it / 2) * 2 + it % 2] }
        }

        fun read(stream: InputStream): MapShapes {
            val input = DataInputStream(stream)
            val magic = ByteArray(4).also { input.readFully(it) }
            require(String(magic) == "ENMP" && input.readInt() == 1) { "Nem alakzatfájl" }

            fun lines(count: Int, before: (Int) -> Unit): Lines {
                val first = IntArray(count + 1)
                val points = IntList()
                for (i in 0 until count) {
                    before(i)
                    val size = input.readUnsignedShort()
                    var x = input.readInt()
                    var z = input.readInt()
                    points.add(x)
                    points.add(z)
                    for (n in 1 until size) {
                        x += input.readShort()
                        z += input.readShort()
                        points.add(x)
                        points.add(z)
                    }
                    first[i + 1] = points.size / 2
                }
                return Lines(first, points.toArray())
            }

            val layers = ByteArray(input.readInt())
            val areas = lines(layers.size) { layers[it] = input.readByte() }
            val over = ByteArray(input.readInt())
            val pieces = IntArray(6 * over.size)
            for (i in over.indices) {
                over[i] = input.readByte()
                val x = input.readInt()
                val z = input.readInt()
                pieces[6 * i] = x
                pieces[6 * i + 1] = z
                pieces[6 * i + 2] = x + input.readShort()
                pieces[6 * i + 3] = z + input.readShort()
                pieces[6 * i + 4] = input.readUnsignedShort()
                pieces[6 * i + 5] = input.readUnsignedShort()
            }
            val widths = IntArray(input.readInt())
            val roads = lines(widths.size) { widths[it] = input.readUnsignedShort() }
            val images = List(input.readInt()) {
                input.readUTF()
                ByteArray(input.readInt()).also { input.readFully(it) }
            }
            val icons = List(input.readInt()) { MapIcon(input.readUnsignedShort(), input.readInt() / 10.0, input.readInt() / 10.0) }
            return MapShapes(layers, areas, pieces, over, roads, widths, images, icons)
        }
    }
}
