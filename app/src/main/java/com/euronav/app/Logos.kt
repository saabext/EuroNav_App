package com.euronav.app

import java.io.DataInputStream
import java.io.InputStream

/** A `logos.bin` tartalma: cégazonosító -> PNG, a számítógépre telepített cégcserélő modból. */
fun readLogos(stream: InputStream): Map<String, ByteArray> {
    val input = DataInputStream(stream)
    val magic = ByteArray(4).also { input.readFully(it) }
    require(String(magic) == "ENLO" && input.readInt() == 1) { "Nem logófájl" }
    return buildMap {
        repeat(input.readInt()) {
            val name = input.readUTF()
            put(name, ByteArray(input.readInt()).also { input.readFully(it) })
        }
    }
}
