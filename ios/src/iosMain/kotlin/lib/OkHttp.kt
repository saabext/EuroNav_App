/** Az OkHttp-ból használt hívások az iPhone saját hálózati rétegén (NSURLSession). */
package okhttp3

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.AtomicInt
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLCache
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLRequestReturnCacheDataDontLoad
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionWebSocketCloseCode
import platform.Foundation.NSURLSessionWebSocketDelegateProtocol
import platform.Foundation.NSURLSessionWebSocketMessage
import platform.Foundation.NSURLSessionWebSocketTask
import platform.Foundation.dataTaskWithRequest
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSObject
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time
import platform.posix.memcpy

class Cache(val directory: File, val size: Long)

class CacheControl private constructor() {
    companion object {
        val FORCE_CACHE = CacheControl()
    }
}

class Request private constructor(internal val url: NSURL, internal val cachedOnly: Boolean) {
    class Builder {
        private var url: NSURL? = null
        private var cachedOnly = false

        fun url(text: String): Builder = apply {
            url = NSURL.URLWithString(text)?.takeIf { it.host != null } ?: throw IllegalArgumentException("Hibás cím: $text")
        }

        fun cacheControl(control: CacheControl): Builder = apply { cachedOnly = control === CacheControl.FORCE_CACHE }
        fun build(): Request = Request(url ?: throw IllegalStateException("Nincs cím"), cachedOnly)
    }
}

class ResponseBody internal constructor(private val data: ByteArray) {
    fun bytes(): ByteArray = data
    fun byteStream(): InputStream = ByteArrayInputStream(data)
}

class Response internal constructor(val code: Int, val body: ResponseBody?) : AutoCloseable {
    val isSuccessful: Boolean get() = code in 200..299
    override fun close() = Unit
}

interface Call {
    fun execute(): Response
}

interface WebSocket {
    fun cancel()
    fun close(code: Int, reason: String?): Boolean
}

abstract class WebSocketListener {
    open fun onOpen(webSocket: WebSocket, response: Response) = Unit
    open fun onMessage(webSocket: WebSocket, text: String) = Unit
    open fun onClosing(webSocket: WebSocket, code: Int, reason: String) = Unit
    open fun onClosed(webSocket: WebSocket, code: Int, reason: String) = Unit
    open fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = Unit
}

private fun NSData.toByteArray(): ByteArray {
    val result = ByteArray(length.toInt())
    if (result.isNotEmpty()) result.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return result
}

class OkHttpClient private constructor(private val builder: Builder) {
    class Builder {
        internal var connectMillis = 10_000L
        internal var readMillis = 10_000L
        internal var pingMillis = 0L
        internal var cache: Cache? = null

        fun connectTimeout(amount: Long, unit: TimeUnit): Builder = apply { connectMillis = unit.toMillis(amount) }
        fun readTimeout(amount: Long, unit: TimeUnit): Builder = apply { readMillis = unit.toMillis(amount) }
        fun pingInterval(amount: Long, unit: TimeUnit): Builder = apply { pingMillis = unit.toMillis(amount) }
        fun cache(value: Cache?): Builder = apply { cache = value }
        fun build(): OkHttpClient = OkHttpClient(this)
    }

    private val configuration: NSURLSessionConfiguration
        get() = NSURLSessionConfiguration.defaultSessionConfiguration.apply {
            val cache = builder.cache
            URLCache = cache?.let { NSURLCache(0u, it.size.convert(), it.directory.path) }
            if (cache == null) requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
            // Ennyi ideig várunk, ha semmilyen adat nem jön.
            timeoutIntervalForRequest = maxOf(builder.connectMillis, builder.readMillis) / 1000.0
            waitsForConnectivity = false
            allowsCellularAccess = false // a híd csak a helyi hálón érhető el
            HTTPMaximumConnectionsPerHost = 8
        }

    private val session = NSURLSession.sessionWithConfiguration(configuration)

    fun newCall(request: Request): Call = object : Call {
        override fun execute(): Response {
            val done = dispatch_semaphore_create(0)
            var response: Response? = null
            var problem: NSError? = null
            val native = NSMutableURLRequest(request.url)
            if (request.cachedOnly) native.setCachePolicy(NSURLRequestReturnCacheDataDontLoad)
            session.dataTaskWithRequest(native) { data, answer, error ->
                val http = answer as? NSHTTPURLResponse
                if (error == null && http != null) {
                    response = Response(http.statusCode.toInt(), ResponseBody(data?.toByteArray() ?: ByteArray(0)))
                } else {
                    problem = error
                }
                dispatch_semaphore_signal(done)
            }.resume()
            dispatch_semaphore_wait(done, DISPATCH_TIME_FOREVER)
            return response ?: throw IOException(problem?.localizedDescription ?: "Nincs válasz")
        }
    }

    fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket =
        NativeWebSocket(request.url, builder.connectMillis, builder.pingMillis, listener, configuration).also { it.start() }
}

private class NativeWebSocket(
    private val url: NSURL,
    connectMillis: Long,
    private val pingMillis: Long,
    private val listener: WebSocketListener,
    configuration: NSURLSessionConfiguration,
) : WebSocket {
    /** A rendszer értesítései; külön objektum, mert Kotlin- és Objective-C-ős nem keverhető. */
    private val events = object : NSObject(), NSURLSessionWebSocketDelegateProtocol {
        override fun URLSession(session: NSURLSession, webSocketTask: NSURLSessionWebSocketTask, didOpenWithProtocol: String?) = opened()

        override fun URLSession(
            session: NSURLSession,
            webSocketTask: NSURLSessionWebSocketTask,
            didCloseWithCode: NSURLSessionWebSocketCloseCode,
            reason: NSData?,
        ) = closing(didCloseWithCode.toInt())

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) = fail(didCompleteWithError)
    }

    private val session = NSURLSession.sessionWithConfiguration(
        configuration.apply { timeoutIntervalForRequest = connectMillis / 1000.0 },
        events,
        null,
    )
    private var task: NSURLSessionWebSocketTask? = null

    /** 1, ha már vége: utána egyetlen esemény sem mehet ki. */
    private val ended = AtomicInt(0)

    fun start() {
        task = session.webSocketTaskWithURL(url).also {
            it.maximumMessageSize = 1024 * 1024
            it.resume()
        }
    }

    private fun end(): Boolean {
        if (!ended.compareAndSet(0, 1)) return false
        session.invalidateAndCancel()
        return true
    }

    private fun fail(error: NSError?) {
        if (end()) listener.onFailure(this, IOException(error?.localizedDescription ?: "Megszakadt"), null)
    }

    private fun receive() {
        task?.receiveMessageWithCompletionHandler { message: NSURLSessionWebSocketMessage?, error: NSError? ->
            if (ended.value != 0) return@receiveMessageWithCompletionHandler
            if (error != null || message == null) {
                fail(error)
                return@receiveMessageWithCompletionHandler
            }
            message.string?.let { listener.onMessage(this, it) }
            receive()
        }
    }

    private fun ping() {
        if (pingMillis <= 0) return
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, pingMillis * 1_000_000), dispatch_get_global_queue(0, 0u)) {
            if (ended.value == 0) {
                task?.sendPingWithPongReceiveHandler { error -> if (error != null) fail(error) }
                ping()
            }
        }
    }

    private fun opened() {
        if (ended.value != 0) return
        listener.onOpen(this, Response(101, null))
        receive()
        ping()
    }

    private fun closing(code: Int) {
        if (ended.value == 0) listener.onClosing(this, code, "")
    }

    override fun cancel() {
        end()
    }

    override fun close(code: Int, reason: String?): Boolean = end()
}
