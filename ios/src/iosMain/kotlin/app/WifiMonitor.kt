package com.euronav.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.AF_INET
import platform.posix.sockaddr
import platform.posix.sockaddr_in

/**
 * Figyeli, melyik Wi-Fin van az iPhone. A hálózat neve és az átjáró engedélyhez kötött, ezért a hálózatot a
 * címtartományáról ismerjük fel. Az app forgalmát a hálózati réteg amúgy is a Wi-Fin tartja.
 */
class WifiMonitor(@Suppress("UNUSED_PARAMETER") context: Context, private val onChange: (WifiLink?) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var current: WifiLink? = null
    private val check = object : Runnable {
        override fun run() {
            val latest = wifiLink()
            if (latest != current) {
                current = latest
                onChange(latest)
            }
            main.postDelayed(this, 2000)
        }
    }

    fun start() {
        main.removeCallbacks(check)
        main.post(check)
    }

    fun stop() {
        main.removeCallbacks(check)
        current = null
    }
}

/** A cím bájtjai a hálózati sorrendben. */
private fun address(from: sockaddr): List<Int> {
    val raw = from.reinterpret<sockaddr_in>().sin_addr.s_addr.toLong()
    return List(4) { ((raw shr (8 * it)) and 0xff).toInt() }
}

private fun wifiLink(): WifiLink? = memScoped {
    val list = alloc<CPointerVar<ifaddrs>>()
    if (getifaddrs(list.ptr) != 0) return null
    try {
        var at = list.value
        while (at != null) {
            val item = at.pointed
            val own = item.ifa_addr?.pointed
            val mask = item.ifa_netmask?.pointed
            val name = item.ifa_name?.toKString().orEmpty()
            // en0 a Wi-Fi; a szimulátorban a Mac hálózata.
            if (name == "en0" && own != null && mask != null && own.sa_family.toInt() == AF_INET) {
                val ip = address(own)
                val bits = address(mask)
                val prefix = bits.sumOf { it.countOneBits() }
                val network = ip.zip(bits) { a, b -> a and b }.joinToString(".")
                return WifiLink(ip.joinToString("."), prefix, "$network/$prefix")
            }
            at = item.ifa_next
        }
        null
    } finally {
        freeifaddrs(list.value)
    }
}
