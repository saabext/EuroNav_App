package com.euronav.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JobTargetTest {
    private val job = Telemetry(
        sourceCity = "München", sourceCompany = "EuroGoodies",
        destinationCity = "Berlin", destinationCompany = "Tree-ET", cargo = "Alma",
    )

    @Test
    fun goesToPickupUntilTrailerIsAttached() {
        val tracker = JobTracker()
        assertEquals("Felvétel: EuroGoodies · München", tracker.target(job)!!.label)
        assertEquals("Lerakodás: Tree-ET · Berlin", tracker.target(job.copy(trailerAttached = true))!!.label)
        // Útközbeni lekapcsolás nem küld vissza a felvételhez; új fuvar viszont igen.
        assertEquals("Berlin", tracker.target(job)!!.city)
        assertTrue(tracker.target(job.copy(sourceCity = "Berlin", destinationCity = "Praha"))!!.pickup)
        assertNull(tracker.target(Telemetry()))
    }

    @Test
    fun ownEmptyTrailerStillGoesToPickup() {
        val tracker = JobTracker()
        assertTrue(tracker.target(job.copy(trailerAttached = true, cargoLoaded = false))!!.pickup)
        assertEquals("Berlin", tracker.target(job.copy(trailerAttached = true, cargoLoaded = true))!!.city)
    }

    @Test
    fun companyIsFoundByIdOrName() {
        val none = IntArray(0)
        val companies = listOf(
            Company("tree_et", 100.0, 0.0, none), Company("tree_et", 9000.0, 0.0, none), Company("lkwlog", 50.0, 0.0, none),
        )
        val city = City("Berlin", 0.0, 0.0)
        fun find(name: String, id: String = "") = findCompany(companies, JobTarget(false, "Berlin", name, id), city)
        assertEquals(100.0, find("Tree-ET")!!.x, 0.0)
        assertEquals("lkwlog", find("LKW Log GmbH")!!.id)
        assertEquals("tree_et", find("IKEA", "tree_et")!!.id)
        assertNull(find("IKEA"))
    }
}
