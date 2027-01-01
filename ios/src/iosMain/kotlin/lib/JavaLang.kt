/**
 * Amit az Android-app a Java alapkönyvtárából import nélkül használ. Az azonos csomagban lévő név
 * megelőzi az alapértelmezetteket, ezért a közös forrásokhoz nem kell nyúlni.
 */
package com.euronav.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.newFixedThreadPoolContext
import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.timeIntervalSince1970
import platform.QuartzCore.CACurrentMediaTime

fun interface Runnable {
    fun run()
}

typealias Volatile = kotlin.concurrent.Volatile

internal object System {
    fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

    /** Ugyanaz az óra, amelyik a kijelző képkockáit is időzíti. */
    fun nanoTime(): Long = (CACurrentMediaTime() * 1e9).toLong()
}

internal object Math {
    const val PI = kotlin.math.PI

    fun toRadians(degrees: Double): Double = degrees * PI / 180
    fun toDegrees(radians: Double): Double = radians * 180 / PI
}

internal object Charsets {
    const val UTF_8 = "UTF-8"
}

internal fun String(bytes: ByteArray, @Suppress("UNUSED_PARAMETER") charset: String = Charsets.UTF_8): String = bytes.decodeToString()

internal fun java.io.InputStream.buffered(size: Int = 8192): java.io.BufferedInputStream = java.io.BufferedInputStream(this, size)

internal fun ByteArray.inputStream(): java.io.ByteArrayInputStream = java.io.ByteArrayInputStream(this)

internal class JavaClass(val simpleName: String)

internal val Any.javaClass: JavaClass get() = JavaClass((this::class as KClass<*>).simpleName ?: "ismeretlen")

private val lock = NSRecursiveLock()

@Suppress("UNUSED_PARAMETER")
internal fun <T> synchronized(owner: Any, block: () -> T): T {
    lock.lock()
    try {
        return block()
    } finally {
        lock.unlock()
    }
}

private val ioThreads = newFixedThreadPoolContext(16, "euronav-io")

internal val Dispatchers.IO: CoroutineDispatcher get() = ioThreads

/** A Java LinkedHashMap-ja: hozzáférés szerinti sorrenddel és a legrégebbi elem eldobásával. */
open class LinkedHashMap<K, V> private constructor(
    private val base: kotlin.collections.LinkedHashMap<K, V>,
    private val accessOrder: Boolean,
) : MutableMap<K, V> by base {
    constructor() : this(kotlin.collections.LinkedHashMap<K, V>(), false)

    @Suppress("UNUSED_PARAMETER")
    constructor(capacity: Int, load: Float, accessOrder: Boolean) : this(kotlin.collections.LinkedHashMap<K, V>(), accessOrder)

    protected open fun removeEldestEntry(eldest: Map.Entry<K, V>): Boolean = false

    override fun get(key: K): V? {
        if (!accessOrder || key !in base) return base[key]
        @Suppress("UNCHECKED_CAST")
        val value = base.remove(key) as V
        base[key] = value
        return value
    }

    override fun put(key: K, value: V): V? {
        val old = if (accessOrder) base.remove(key) else null
        val previous = base.put(key, value) ?: old
        val eldest = base.entries.first()
        if (removeEldestEntry(eldest)) base.remove(eldest.key)
        return previous
    }
}

internal fun <K, V : Any> MutableMap<K, V>.putIfAbsent(key: K, value: V): V? = this[key] ?: put(key, value)

internal fun String.format(vararg values: Any?): String = formatted(this, values)

@Suppress("UNUSED_PARAMETER")
internal fun String.format(locale: java.util.Locale, vararg values: Any?): String = formatted(this, values)

private val placeholder = Regex("%(%|([0,]*)(\\d*)(?:\\.(\\d+))?([dsf]))")

/** A formázás használt része: %d %s %f, nullás kitöltés, ezres tagolás (vesszővel), tizedesek. */
private fun formatted(pattern: String, values: Array<out Any?>): String {
    var next = 0
    return placeholder.replace(pattern) { match ->
        if (match.groupValues[1] == "%") return@replace "%"
        val (_, _, flags, width, decimals, kind) = match.groupValues
        val value = values[next++]
        var text = when (kind) {
            "s" -> value.toString()
            "d" -> (value as Number).toLong().toString()
            else -> fixed((value as Number).toDouble(), decimals.toIntOrNull() ?: 6)
        }
        if (',' in flags) {
            val digits = text.trimStart('-')
            text = text.removeSuffix(digits) + digits.reversed().chunked(3).joinToString(",").reversed()
        }
        val size = width.toIntOrNull() ?: 0
        if ('0' in flags && text.startsWith("-")) "-" + text.drop(1).padStart(size - 1, '0')
        else text.padStart(size, if ('0' in flags) '0' else ' ')
    }
}

private operator fun List<String>.component6(): String = this[5]

private fun fixed(value: Double, decimals: Int): String {
    if (value.isNaN() || value.isInfinite()) return value.toString()
    val scale = 10.0.pow(decimals)
    val scaled = round(abs(value) * scale).toLong()
    val digits = scaled.toString().padStart(decimals + 1, '0')
    val sign = if (value < 0 && scaled != 0L) "-" else ""
    return if (decimals == 0) sign + digits else sign + digits.dropLast(decimals) + "." + digits.takeLast(decimals)
}
