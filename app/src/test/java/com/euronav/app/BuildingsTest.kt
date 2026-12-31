package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class BuildingsTest {
    @Test
    fun readsRotatedRectangle() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeBytes("ENRB")
            writeInt(1)
            writeInt(1)
            // Közép (-100, 450), 20 x 10 méter, negyed fordulat.
            writeInt(-1000); writeInt(4500)
            writeShort(200); writeShort(100); writeShort(16384); writeByte(8)
        }
        val buildings = Buildings.read(ByteArrayInputStream(bytes.toByteArray()))
        val corners = buildings.inCell(-1, 1).single()
        assertEquals(1, buildings.size)
        // A négyzet sarkához képest a közép (300, 50); elforgatva x irányban 10, z irányban 20 méteres.
        val xs = corners.filterIndexed { i, _ -> i % 2 == 0 }
        val zs = corners.filterIndexed { i, _ -> i % 2 == 1 }
        assertEquals(295f, xs.min(), 0.01f)
        assertEquals(305f, xs.max(), 0.01f)
        assertEquals(40f, zs.min(), 0.01f)
        assertEquals(60f, zs.max(), 0.01f)
    }

    @Test
    fun readsEverySignKind() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeBytes("ENRS")
            writeInt(2)
            writeInt(5)
            for (kind in 1..5) { writeByte(kind); writeInt(-kind * 10); writeInt(kind * 100_000); writeShort(if (kind == 5) 90 else -1) }
        }
        val signs = RoadSigns.read(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(SignKind.entries, signs.all.map { it.kind })
        assertEquals(listOf(null, null, null, null, Math.PI / 2), signs.all.map { it.heading })
        assertEquals(listOf(SignKind.PARKING), signs.near(0.0, 30_000.0, 100.0).map { it.kind })
    }
}
