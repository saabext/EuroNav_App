package android.util

open class LruCache<K : Any, V : Any>(private val maxSize: Int) {
    private val entries = LinkedHashMap<K, V>()
    private var size = 0

    protected open fun sizeOf(key: K, value: V): Int = 1

    fun get(key: K): V? {
        val value = entries.remove(key) ?: return null
        entries[key] = value
        return value
    }

    fun put(key: K, value: V): V? {
        val old = entries.remove(key)
        if (old != null) size -= sizeOf(key, old)
        entries[key] = value
        size += sizeOf(key, value)
        while (size > maxSize && entries.isNotEmpty()) {
            val eldest = entries.entries.first()
            size -= sizeOf(eldest.key, eldest.value)
            entries.remove(eldest.key)
        }
        return old
    }

    fun evictAll() {
        entries.clear()
        size = 0
    }
}
