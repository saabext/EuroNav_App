package com.euronav.app

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.json.JSONObject

/** Pythonnal csomagolva: "EN", -5 (int), 1,5 (float), 65535 (ushort), "ő€" (hosszal). */
private const val GZIP = "1f8b08000000000002ff73f5fbffffff6ffb030c0cffff33b01e9df8a8690d00f7c0483213000000"

/** Az Android- és Java-pótlások saját próbái. */
class PlatformTest {
    @Test
    fun formazas() {
        assertEquals("08:05", "%02d:%02d".format(8, 5))
        assertEquals("1,234,567 €", "%,d €".format(Locale.ROOT, 1234567L))
        assertEquals("-12,000", "%,d".format(-12000))
        assertEquals("15.3 t", "%.1f t".format(Locale.ROOT, 15.25000001))
        assertEquals("0.0", "%.1f".format(-0.01))
        assertEquals("100%", "%d%%".format(100))
    }

    @Test
    fun gzip() {
        val packed = GZIP.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        DataInputStream(GZIPInputStream(ByteArrayInputStream(packed), 7)).use { input ->
            assertContentEquals("EN".encodeToByteArray(), ByteArray(2).also { input.readFully(it) })
            assertEquals(-5, input.readInt())
            assertEquals(1.5f, input.readFloat())
            assertEquals(65535, input.readUnsignedShort())
            assertEquals("ő€", input.readUTF())
        }
    }

    @Test
    fun sorrendtartoTerkep() {
        val map = object : LinkedHashMap<Int, String>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<Int, String>) = size > 2
        }
        map[1] = "a"
        map[2] = "b"
        assertEquals("a", map[1])
        map[3] = "c"
        assertEquals(listOf(1, 3), map.keys.toList())
    }

    @Test
    fun json() {
        val root = JSONObject("""{"a":1.5,"b":null,"c":{"d":"x"},"e":19200,"f":true}""")
        assertEquals(1.5, root.getDouble("a"))
        assertEquals(true, root.isNull("b"))
        assertEquals("y", root.optString("b", "y"))
        assertEquals("x", root.optJSONObject("c")?.optString("d"))
        assertEquals(19200L, root.optLong("e", 0))
        assertEquals(true, root.optBoolean("f"))
    }
}
