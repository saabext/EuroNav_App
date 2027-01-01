package java.util.zip

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.free
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.posix.memset
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

class GZIPInputStream(private val source: InputStream, size: Int = 8192) : InputStream() {
    private val packed = ByteArray(size)
    private var at = 0
    private var filled = 0
    private var ended = false
    private var closed = false
    private val stream = nativeHeap.alloc<z_stream>()

    init {
        memset(stream.ptr, 0, sizeOf<z_stream>().convert())
        // 16 + 15: gzip fejléc, legnagyobb ablak.
        if (inflateInit2_(stream.ptr, 31, ZLIB_VERSION, sizeOf<z_stream>().toInt()) != Z_OK) throw IOException("zlib")
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (ended || length == 0) return if (ended) -1 else 0
        while (true) {
            if (at == filled) {
                filled = source.read(packed, 0, packed.size)
                at = 0
                if (filled <= 0) throw EOFException()
            }
            val produced = target.usePinned { out ->
                packed.usePinned { input ->
                    stream.next_in = input.addressOf(at).reinterpret()
                    stream.avail_in = (filled - at).convert()
                    stream.next_out = out.addressOf(offset).reinterpret()
                    stream.avail_out = length.convert()
                    val result = inflate(stream.ptr, Z_NO_FLUSH)
                    at = filled - stream.avail_in.toInt()
                    when (result) {
                        Z_STREAM_END -> ended = true
                        Z_OK, Z_BUF_ERROR -> Unit
                        else -> throw IOException("Sérült gzip ($result)")
                    }
                    length - stream.avail_out.toInt()
                }
            }
            if (produced > 0) return produced
            if (ended) return -1
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        ended = true
        inflateEnd(stream.ptr)
        nativeHeap.free(stream)
        source.close()
    }
}
