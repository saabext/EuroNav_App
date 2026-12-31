package com.euronav.app

/** A beírt címből csak a gépnevet vagy IP-t tartja meg (ws://, port és útvonal nélkül). */
fun cleanHost(input: String): String {
    val host = input.trim()
        .substringAfter("://")
        .substringBefore('/')
        .substringBefore(':')
    return if (host.all { it.isLetterOrDigit() || it == '.' || it == '-' }) host else ""
}
