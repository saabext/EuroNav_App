package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class DestinationTest {
    private val cities = listOf(City("Nürnberg", 0.0, 0.0, listOf("Nuremberg")), City("München", 9000.0, 0.0))

    @Test
    fun readsPlaces() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeBytes("ENPL")
            writeInt(1)
            writeInt(2)
            writeByte(1); writeInt(-15); writeInt(200)
            writeByte(5); writeInt(10); writeInt(0)
        }
        assertEquals(
            listOf(Place(PlaceKind.SERVICE, -1.5, 20.0), Place(PlaceKind.RECRUITMENT, 1.0, 0.0)),
            readPlaces(bytes.toByteArray().inputStream()),
        )
    }

    @Test
    fun nearestFirst() {
        val places = listOf(
            Place(PlaceKind.SERVICE, 9100.0, 0.0), Place(PlaceKind.SERVICE, 2000.0, 0.0), Place(PlaceKind.GARAGE, 10.0, 0.0),
        )
        assertEquals(
            listOf("Szerviz · Nürnberg közelében", "Szerviz · München"),
            choices(PlaceKind.SERVICE, places, null, cities, 0.0, 0.0).map { it.destination.name },
        )
        assertEquals(listOf("Nürnberg"), choices(PlaceKind.CITY, places, null, cities, 0.0, 0.0, "nurem").map { it.destination.name })
    }

    @Test
    fun screenPointBackToGround() {
        val view = Perspective(1080f, 2200f)
        for ((right, forward) in listOf(0f to 0f, 300f to 900f, -200f to -300f)) {
            val (r, f) = view.groundAt(view.screenX(right, forward), view.screenY(forward))!!
            assertEquals(right, r, 0.5f)
            assertEquals(forward, f, 0.5f)
        }
        assertEquals(null, view.groundAt(500f, 100f))
    }

    @Test
    fun customTargetIsNotAJob() {
        val target = JobTarget(false, "", "", "", Destination("Szerviz · Nürnberg", 1.0, 2.0))
        assertEquals("Cél: Szerviz · Nürnberg", target.label)
        assertEquals("a célodhoz", target.spoken)
    }

    @Test
    fun readsLogos() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeBytes("ENLO")
            writeInt(1)
            writeInt(1)
            writeUTF("ika_bohag")
            writeInt(3); write(byteArrayOf(1, 2, 3))
        }
        val logos = readLogos(bytes.toByteArray().inputStream())
        assertEquals(listOf<Byte>(1, 2, 3), logos.getValue("ika_bohag").toList())
    }

    @Test
    fun namesTheTargetTakenFromTheGame() {
        val companies = listOf(Company("gnt", 100.0, 0.0, intArrayOf(1)))
        val pickup = gpsDestination(GpsTarget(120.0, 10.0, "gnt"), companies, cities)
        assertEquals("Felvétel · Nürnberg", JobTarget(false, "", "", "", pickup).label)
        assertEquals("a felvétel helyére", JobTarget(false, "", "", "", pickup).spoken)
        // Van elfogadott fuvar, de a játékban közben máshová állították a célt.
        val other = gpsDestination(GpsTarget(8990.0, 0.0, "gnt"), companies, cities)
        assertEquals("Cél: A játékban beállított cél · München", JobTarget(false, "", "", "", other).label)
        assertEquals("a célodhoz", JobTarget(false, "", "", "", other).spoken)
    }
}
