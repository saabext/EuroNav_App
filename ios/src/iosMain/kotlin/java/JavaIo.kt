package java.io

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.FILE
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.rename

open class IOException(message: String? = null) : Exception(message)
class EOFException : IOException("Váratlan fájlvég")
class FileNotFoundException(path: String) : IOException(path)

abstract class InputStream : AutoCloseable {
    /** A beolvasott bájtok száma; -1 a végén. */
    abstract fun read(target: ByteArray, offset: Int, length: Int): Int

    fun copyTo(out: OutputStream): Long {
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = read(chunk, 0, chunk.size)
            if (count < 0) return total
            out.write(chunk, 0, count)
            total += count
        }
    }

    override fun close() = Unit
}

abstract class OutputStream : AutoCloseable {
    abstract fun write(source: ByteArray, offset: Int, length: Int)
    fun write(source: ByteArray) = write(source, 0, source.size)
    override fun close() = Unit
}

class ByteArrayInputStream(private val data: ByteArray) : InputStream() {
    private var at = 0

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (at >= data.size) return -1
        val count = minOf(length, data.size - at)
        data.copyInto(target, offset, at, at + count)
        at += count
        return count
    }
}

class ByteArrayOutputStream : OutputStream() {
    private var data = ByteArray(256)
    private var size = 0

    override fun write(source: ByteArray, offset: Int, length: Int) {
        if (size + length > data.size) data = data.copyOf(maxOf(data.size * 2, size + length))
        source.copyInto(data, size, offset, offset + length)
        size += length
    }

    fun toByteArray(): ByteArray = data.copyOf(size)
}

class BufferedInputStream(private val source: InputStream, size: Int = 8192) : InputStream() {
    private val buffer = ByteArray(size)
    private var at = 0
    private var filled = 0

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (at == filled) {
            if (length >= buffer.size) return source.read(target, offset, length)
            filled = source.read(buffer, 0, buffer.size).coerceAtLeast(0)
            at = 0
            if (filled == 0) return -1
        }
        val count = minOf(length, filled - at)
        buffer.copyInto(target, offset, at, at + count)
        at += count
        return count
    }

    override fun close() = source.close()
}

class DataInputStream(source: InputStream) : InputStream() {
    private val from = if (source is BufferedInputStream) source else BufferedInputStream(source, 64 * 1024)
    private val small = ByteArray(4)

    override fun read(target: ByteArray, offset: Int, length: Int): Int = from.read(target, offset, length)

    fun readFully(target: ByteArray) = readFully(target, 0, target.size)

    fun readFully(target: ByteArray, offset: Int, length: Int) {
        var done = 0
        while (done < length) {
            val count = from.read(target, offset + done, length - done)
            if (count < 0) throw EOFException()
            done += count
        }
    }

    fun readUnsignedByte(): Int {
        readFully(small, 0, 1)
        return small[0].toInt() and 0xff
    }

    fun readByte(): Byte = readUnsignedByte().toByte()

    fun readUnsignedShort(): Int {
        readFully(small, 0, 2)
        return ((small[0].toInt() and 0xff) shl 8) or (small[1].toInt() and 0xff)
    }

    fun readShort(): Short = readUnsignedShort().toShort()

    fun readInt(): Int {
        readFully(small, 0, 4)
        return (small[0].toInt() shl 24) or ((small[1].toInt() and 0xff) shl 16) or
            ((small[2].toInt() and 0xff) shl 8) or (small[3].toInt() and 0xff)
    }

    fun readLong(): Long = (readInt().toLong() shl 32) or (readInt().toLong() and 0xffffffffL)
    fun readFloat(): Float = Float.fromBits(readInt())
    fun readDouble(): Double = Double.fromBits(readLong())
    fun readUTF(): String = ByteArray(readUnsignedShort()).also { readFully(it) }.decodeToString()
    override fun close() = from.close()
}

class DataOutputStream(private val to: OutputStream) : OutputStream() {
    override fun write(source: ByteArray, offset: Int, length: Int) = to.write(source, offset, length)
    fun writeByte(v: Int) = write(byteArrayOf(v.toByte()))

    fun writeShort(v: Int) {
        writeByte(v shr 8)
        writeByte(v)
    }

    fun writeInt(v: Int) {
        writeShort(v shr 16)
        writeShort(v)
    }

    fun writeFloat(v: Float) = writeInt(v.toRawBits())

    fun writeUTF(v: String) {
        val bytes = v.encodeToByteArray()
        writeShort(bytes.size)
        write(bytes)
    }

    fun writeBytes(v: String) = write(v.encodeToByteArray())
    override fun close() = to.close()
}

class File(val path: String) {
    constructor(parent: File, name: String) : this(parent.path + "/" + name)

    val name: String get() = path.substringAfterLast('/')

    fun inputStream(): InputStream = FileInput(open("rb"))
    fun outputStream(): OutputStream = FileOutput(open("wb"))

    /** Ugyanazon a köteten egy lépésben cseréli le a célfájlt. */
    fun renameTo(target: File): Boolean = rename(path, target.path) == 0

    private fun open(mode: String): CPointer<FILE> = fopen(path, mode) ?: throw FileNotFoundException(path)
}

private class FileInput(private var file: CPointer<FILE>?) : InputStream() {
    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val count = target.usePinned { fread(it.addressOf(offset), 1.convert(), length.convert(), file) }.toInt()
        return if (count == 0) -1 else count
    }

    override fun close() {
        file?.let { fclose(it) }
        file = null
    }
}

private class FileOutput(private var file: CPointer<FILE>?) : OutputStream() {
    override fun write(source: ByteArray, offset: Int, length: Int) {
        if (length == 0) return
        val count = source.usePinned { fwrite(it.addressOf(offset), 1.convert(), length.convert(), file) }.toInt()
        if (count != length) throw IOException("Nem írható a fájl")
    }

    override fun close() {
        val open = file ?: return
        file = null
        if (fclose(open) != 0) throw IOException("Nem írható a fájl")
    }
}
