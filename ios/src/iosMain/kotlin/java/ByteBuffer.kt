package java.nio

/** Nagyvégű (big-endian) olvasás egy tömbből. */
class ByteBuffer private constructor(private val data: ByteArray, private var at: Int, private val end: Int) {
    private fun next(count: Int): Int {
        if (at + count > end) throw IllegalStateException("A puffer végén túl")
        val start = at
        at += count
        return start
    }

    fun get(): Byte = data[next(1)]

    val short: Short
        get() {
            val i = next(2)
            return ((data[i].toInt() shl 8) or (data[i + 1].toInt() and 0xff)).toShort()
        }

    val int: Int
        get() {
            val i = next(4)
            return (data[i].toInt() shl 24) or ((data[i + 1].toInt() and 0xff) shl 16) or
                ((data[i + 2].toInt() and 0xff) shl 8) or (data[i + 3].toInt() and 0xff)
        }

    val float: Float get() = Float.fromBits(int)

    companion object {
        fun wrap(data: ByteArray): ByteBuffer = ByteBuffer(data, 0, data.size)
        fun wrap(data: ByteArray, offset: Int, length: Int): ByteBuffer = ByteBuffer(data, offset, offset + length)
    }
}
