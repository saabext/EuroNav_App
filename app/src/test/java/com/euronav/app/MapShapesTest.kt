package com.euronav.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class MapShapesTest {
    private fun shapes(): MapShapes {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeBytes("ENMP")
            writeInt(1)
            // Egy telephely, amely két négyzetbe is átnyúlik (x: 390–410 m), fordított körüljárással.
            writeInt(1)
            writeByte(9); writeShort(4); writeInt(3900); writeInt(100)
            for ((dx, dz) in listOf(0 to 200, 200 to 0, 0 to -200)) { writeShort(dx); writeShort(dz) }
            // Egy csomóponti útdarab.
            writeInt(1)
            writeByte(1); writeInt(1000); writeInt(1000); writeShort(0); writeShort(-200); writeShort(90); writeShort(45)
            // Egy út.
            writeInt(1)
            writeShort(180); writeShort(2); writeInt(-100); writeInt(50); writeShort(50); writeShort(0)
            writeInt(1)
            writeUTF("Road/e4"); writeInt(2); write(byteArrayOf(7, 8))
            writeInt(1)
            writeShort(0); writeInt(-55); writeInt(20)
        }
        return MapShapes.read(bytes.toByteArray().inputStream())
    }

    private fun area(p: FloatArray): Float {
        var sum = 0f
        for (i in p.indices step 2) sum += p[i] * p[(i + 3) % p.size] - p[(i + 2) % p.size] * p[i + 1]
        return sum / 2
    }

    @Test
    fun areaIsInBothCellsWithTheSameWinding() {
        val s = shapes()
        for ((cx, left) in listOf(0 to 390f, 1 to -10f)) {
            var found = 0
            s.forEachArea(cx, 0) { layer, p ->
                found++
                assertEquals(9, layer)
                assertEquals(400f, area(p), 0.01f)
                assertEquals(left, p.filterIndexed { i, _ -> i % 2 == 0 }.min(), 0.01f)
            }
            assertEquals(1, found)
        }
        s.forEachArea(3, 3) { _, _ -> throw AssertionError() }
    }

    @Test
    fun piecesHaveRoundedEnds() {
        val parts = ArrayList<FloatArray>()
        shapes().forEachPiece(0, 0, 10f) { over, _, p -> assertTrue(over); parts.add(p) }
        assertEquals(3, parts.size)
        assertTrue(parts.all { area(it) > 0 })
        assertEquals((9f + 4.5f) / 2 * 20, area(parts[0]), 0.01f)
    }

    @Test
    fun roadsAndIcons() {
        val s = shapes()
        val widths = ArrayList<Float>()
        s.forEachRoad(-1, 0) { width, p ->
            widths.add(width)
            assertArrayEquals(floatArrayOf(390f, 5f, 395f, 5f), p, 0.01f)
        }
        // A széle átér a szomszéd négyzetekbe is.
        s.forEachRoad(0, 0) { width, _ -> widths.add(width) }
        assertEquals(listOf(18f, 18f), widths)
        assertEquals(-5.5, s.icons.single().x, 0.001)
        assertEquals(listOf<Byte>(7, 8), s.images[s.icons.single().image].toList())
    }
}
