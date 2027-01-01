package android.os

import com.euronav.app.Runnable
import platform.Foundation.NSRecursiveLock
import platform.QuartzCore.CACurrentMediaTime
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

class Bundle

object SystemClock {
    fun elapsedRealtime(): Long = (CACurrentMediaTime() * 1000).toLong()
}

class Looper private constructor() {
    companion object {
        private val main = Looper()
        fun getMainLooper(): Looper = main
    }
}

/** A fő szálon futtat; a még el nem indult feladatok visszavonhatók. */
class Handler(@Suppress("UNUSED_PARAMETER") looper: Looper) {
    private class Pending(val task: Runnable)

    private val lock = NSRecursiveLock()
    private val waiting = ArrayList<Pending>()

    private fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    fun post(task: Runnable): Boolean = postDelayed(task, 0)

    fun postDelayed(task: Runnable, millis: Long): Boolean {
        val pending = Pending(task)
        locked { waiting.add(pending) }
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, millis * 1_000_000), dispatch_get_main_queue()) {
            if (locked { waiting.remove(pending) }) task.run()
        }
        return true
    }

    fun removeCallbacks(task: Runnable) {
        locked { waiting.removeAll { it.task === task } }
    }

    fun removeCallbacksAndMessages(@Suppress("UNUSED_PARAMETER") token: Any?) = locked { waiting.clear() }
}
