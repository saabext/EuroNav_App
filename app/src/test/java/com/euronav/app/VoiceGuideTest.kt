package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceGuideTest {
    private fun route(vararg m: Maneuver) = Route(floatArrayOf(0f, 0f, 9000f, 0f), booleanArrayOf(false), 9000.0, m.toList())

    /** Végighajt az útvonalon; mit mond és hol. */
    private fun drive(r: Route, kmh: Double, from: Double = 0.0, to: Double = 9000.0, guide: VoiceGuide = VoiceGuide()): List<Pair<Int, String>> {
        val said = ArrayList<Pair<Int, String>>()
        var at = from
        while (at < to) {
            guide.update(r, guidance(r.maneuvers, at), kmh, "a lerakodás helyére")?.let { said.add(at.toInt() to it.text) }
            at += kmh / 3.6 / 20
        }
        return said
    }

    private fun lanes(vararg good: Boolean) = good.map { Lane(listOf(Action.STRAIGHT), it) }

    @Test
    fun saysEachTurnTwice() {
        val r = route(Maneuver(Action.EXIT_RIGHT, 2000.0, lanes = lanes(false, true, true)), Maneuver(Action.ARRIVE, 5000.0))
        val fast = drive(r, 90.0)
        assertEquals(
            listOf(
                "600 méter múlva hajts le jobbra. Sorolj a két jobb oldali sáv egyikébe.",
                "Most hajts le jobbra.",
                "600 méter múlva megérkezel a lerakodás helyére.",
            ),
            fast.map { it.second },
        )
        assertEquals(1400.0, fast[0].first.toDouble(), 3.0)
        assertEquals(1860.0, fast[1].first.toDouble(), 3.0)
        assertEquals("250 méter múlva hajts le jobbra. Sorolj a két jobb oldali sáv egyikébe.", drive(r, 30.0)[0].second)
    }

    @Test
    fun closeTurnsAreJoined() {
        val r = route(Maneuver(Action.LEFT, 1000.0), Maneuver(Action.RIGHT, 1050.0), Maneuver(Action.ARRIVE, 5000.0))
        assertEquals(
            listOf(
                "350 méter múlva fordulj balra, utána fordulj jobbra.",
                "Most fordulj balra, utána fordulj jobbra.",
                "Most fordulj jobbra.",
            ),
            drive(r, 50.0, to = 1500.0).map { it.second },
        )
    }

    @Test
    fun replanningDoesNotRepeat() {
        val guide = VoiceGuide()
        val said = drive(route(Maneuver(Action.LEFT, 1000.0)), 90.0, 0.0, 600.0, guide)
        assertEquals(1, said.size)
        // Új útvonal ugyanazzal a kanyarral, a távolság az új kezdőponttól számít.
        assertEquals(listOf("Most fordulj balra."), drive(route(Maneuver(Action.LEFT, 400.0)), 90.0, 0.0, 500.0, guide).map { it.second })
        // Másik kanyar az új útvonalon: ezt elmondja.
        val other = VoiceGuide()
        drive(route(Maneuver(Action.LEFT, 1000.0)), 90.0, 0.0, 600.0, other)
        assertEquals("400 méter múlva fordulj jobbra.", drive(route(Maneuver(Action.RIGHT, 400.0)), 90.0, 0.0, 500.0, other)[0].second)
    }

    @Test
    fun sameTurnTwiceInARowIsTwoTurns() {
        val r = route(Maneuver(Action.RIGHT, 1000.0), Maneuver(Action.RIGHT, 1400.0))
        assertEquals(4, drive(r, 50.0).size)
    }

    @Test
    fun roundabouts() {
        val r = route(Maneuver(Action.ROUNDABOUT, 1000.0, exitNumber = 5))
        assertEquals(
            listOf("350 méter múlva a körforgalomban az ötödik kijáraton hajts ki.", "Körforgalom, ötödik kijárat."),
            drive(r, 50.0).map { it.second },
        )
    }

    @Test
    fun laneWording() {
        assertEquals("Sorolj a bal szélső sávba", laneText(lanes(true, false, false)))
        assertEquals("Sorolj a jobb szélső sávba", laneText(lanes(false, true)))
        assertEquals("Sorolj a középső sávba", laneText(lanes(false, true, false)))
        assertEquals("Sorolj balról a harmadik sávba", laneText(lanes(false, false, true, false)))
        assertEquals("Sorolj a két bal oldali sáv egyikébe", laneText(lanes(true, true, false)))
        assertEquals("Sorolj a középső sávok egyikébe", laneText(lanes(false, true, true, false)))
        assertEquals(null, laneText(lanes(true, false, true)))
        assertEquals(null, laneText(lanes(true, true)))
    }

    @Test
    fun warnings() {
        assertEquals("Sebességmérő kamera van előtted.", cameraText(Telemetry(speedKmh = 80.0, speedLimitKmh = 80.0)))
        assertEquals(
            "Sebességmérő kamera van előtted. Lassíts! A korlátozás 80.",
            cameraText(Telemetry(speedKmh = 90.0, speedLimitKmh = 80.0)),
        )
        assertEquals("Még 1 óra 48 perc vezetési időd van. Pihenőt keresek az útvonalon.", restText(RestNeed.PLAN, 108.0))
        assertEquals("Még 2 óra vezetési időd van. A fuvar előbb kész lesz.", restText(RestNeed.WARN, 119.8))
        assertEquals("Lejárt a vezetési időd, pihenned kell.", restText(RestNeed.WARN, 0.0))
        assertEquals(null, restText(RestNeed.NONE, 0.0))
    }
}
