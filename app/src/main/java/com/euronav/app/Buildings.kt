package com.euronav.app

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** A közeli nézet rajzait ekkora négyzetekben készítjük el és tartjuk meg. */
const val DETAIL_CELL = 400.0

fun detailCell(v: Double): Int = floor(v / DETAIL_CELL).toInt()

fun detailKey(cx: Int, cz: Int): Long = (cx.toLong() shl 32) or (cz.toLong() and 0xffffffffL)

/** Az épületek alaprajza (téglalapok) a `buildings.bin` fájlból. */
class Buildings private constructor(private val cells: Map<Long, List<FloatArray>>, private val tall: Map<Long, List<Float>>) {
    val size: Int get() = cells.values.sumOf { it.size }

    /** A négyzetben lévő épületek négy sarka (x0,z0,…x3,z3) a négyzet bal felső sarkához képest. */
    fun inCell(cx: Int, cz: Int): List<FloatArray> = cells[detailKey(cx, cz)].orEmpty()

    /** Ugyanezek magassága méterben, azonos sorrendben. */
    fun heights(cx: Int, cz: Int): List<Float> = tall[detailKey(cx, cz)].orEmpty()

    companion object {
        fun read(stream: InputStream): Buildings {
            val input = DataInputStream(stream)
            val magic = ByteArray(4).also { input.readFully(it) }
            require(String(magic) == "ENRB" && input.readInt() == 1) { "Nem épületfájl" }
            val cells = HashMap<Long, MutableList<FloatArray>>()
            val tall = HashMap<Long, MutableList<Float>>()
            repeat(input.readInt()) {
                val x = input.readInt() / 10.0
                val z = input.readInt() / 10.0
                val halfWidth = input.readUnsignedShort() / 20.0
                val halfDepth = input.readUnsignedShort() / 20.0
                val angle = input.readUnsignedShort() * 2 * PI / 65536
                val height = input.readUnsignedByte().toFloat()
                val cx = detailCell(x)
                val cz = detailCell(z)
                val c = cos(angle)
                val s = sin(angle)
                val corners = FloatArray(8)
                for (i in 0 until 4) {
                    val u = if (i == 0 || i == 3) -halfWidth else halfWidth
                    val v = if (i < 2) -halfDepth else halfDepth
                    corners[2 * i] = (x - cx * DETAIL_CELL + u * c - v * s).toFloat()
                    corners[2 * i + 1] = (z - cz * DETAIL_CELL + u * s + v * c).toFloat()
                }
                cells.getOrPut(detailKey(cx, cz)) { ArrayList() }.add(corners)
                tall.getOrPut(detailKey(cx, cz)) { ArrayList() }.add(height)
            }
            return Buildings(cells, tall)
        }
    }
}
