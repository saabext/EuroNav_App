package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkCheckTest {
    private val home = WifiLink("192.168.0.23", 24, "192.168.0.1")
    private val other = WifiLink("192.168.1.40", 24, "192.168.1.1")
    private val twin = WifiLink("192.168.0.77", 24, "192.168.0.254")
    private val pc = "192.168.0.10"

    @Test
    fun recognisesWrongNetwork() {
        assertEquals(NetworkProblem.NO_WIFI, diagnose(pc, null, emptySet()))
        assertEquals(NetworkProblem.WRONG_NETWORK, diagnose(pc, other, emptySet()))
        assertEquals(NetworkProblem.NO_ANSWER, diagnose(pc, home, emptySet()))
        // Azonos címtartományú másik router: a korábban bevált hálózat alapján derül ki.
        assertEquals(NetworkProblem.WRONG_NETWORK, diagnose(pc, twin, setOf(home.fingerprint)))
        // Bevált hálózaton a híd áll, akkor is, ha a PC másik tartományban van.
        assertEquals(NetworkProblem.NO_ANSWER, diagnose(pc, other, setOf(other.fingerprint)))
        assertEquals(NetworkProblem.NO_ANSWER, diagnose("jatek-pc", home, emptySet()))
    }
}
