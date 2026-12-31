package com.euronav.app

/** Az aktuális Wi-Fi címei; a név olvasásához helymeghatározási engedély kellene, ezért azt nem használjuk. */
data class WifiLink(
    val address: String,
    val prefix: Int,
    /** Átjáró, névszerverek stb.: erről ismerjük meg ugyanazt a hálózatot. */
    val fingerprint: String,
)

enum class NetworkProblem { NO_WIFI, WRONG_NETWORK, NO_ANSWER }

private fun ipv4(text: String): Long? {
    val parts = text.split('.')
    if (parts.size != 4) return null
    return parts.fold(0L) { sum, part ->
        val value = part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        sum * 256 + value
    }
}

fun sameSubnet(a: String, b: String, prefix: Int): Boolean? {
    val first = ipv4(a) ?: return null
    val second = ipv4(b) ?: return null
    val shift = 32 - prefix.coerceIn(0, 32)
    return first shr shift == second shr shift
}

/**
 * Miért nem érhető el a híd?
 * @param known azoknak a hálózatoknak az ujjlenyomata, amelyeken a híd már elérhető volt
 */
fun diagnose(host: String, wifi: WifiLink?, known: Set<String>): NetworkProblem = when {
    wifi == null -> NetworkProblem.NO_WIFI
    wifi.fingerprint in known -> NetworkProblem.NO_ANSWER
    known.isNotEmpty() || sameSubnet(wifi.address, host, wifi.prefix) == false -> NetworkProblem.WRONG_NETWORK
    else -> NetworkProblem.NO_ANSWER
}
