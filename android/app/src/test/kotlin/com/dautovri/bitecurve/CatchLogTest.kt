package com.dautovri.bitecurve

import com.dautovri.bitecurve.data.CatchDetail
import com.dautovri.bitecurve.data.StoreData
import com.dautovri.bitecurve.data.Trip
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatchLogTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test fun oldTripsDecodeWithoutDetails() {
        val old = """{"spots":[],"trips":[{"id":"t1","spotId":"s1","startedAt":1000.0,"endedAt":4600.0,"catchCount":2,"notes":"","catchTimes":[1200.0,1300.0]}]}"""
        val data = json.decodeFromString<StoreData>(old)
        val trip = data.trips.single()
        assertNull(trip.catchDetails)
        assertEquals(emptyList<CatchDetail>(), trip.details)
        assertTrue(trip.canAddCatchDetail)
        assertEquals(1200.0, trip.nextDetailTime(), 0.0)
        assertEquals(mapOf("s1" to 2), data.catchTotalsBySpot())
    }

    @Test fun detailsRoundTripAndSparseDetailDecodes() {
        val sparse = json.decodeFromString<CatchDetail>("""{"id":"d1","time":5.0}""")
        assertEquals("", sparse.bait)
        assertNull(sparse.place)
        val trip = Trip(id = "t", endedAt = 10.0, startedAt = 0.0, catchCount = 1)
            .withCatchDetail(CatchDetail(id = "d", time = 5.0, species = "walleye", lengthCm = 40.0, latitude = 52.5, longitude = 13.4))
        val back = json.decodeFromString<Trip>(json.encodeToString(Trip.serializer(), trip))
        assertEquals(trip, back)
        assertEquals(listOf(52.5 to 13.4), back.catchPlaces())
    }

    @Test fun newDetailOnRunningTripCountsTheFish() {
        val running = Trip(startedAt = 0.0)
        val saved = running.withCatchDetail(CatchDetail(id = "a", time = 60.0))
        assertEquals(1, saved.catchCount)
        assertEquals(listOf(60.0), saved.catchTimes)
        // Editing it again does not count another fish.
        assertEquals(1, saved.withCatchDetail(CatchDetail(id = "a", time = 60.0, bait = "worm")).catchCount)
    }

    @Test fun finishedTripTakesNoMoreDetailsThanFish() {
        val done = Trip(startedAt = 0.0, endedAt = 100.0, catchCount = 1).withCatchDetail(CatchDetail(id = "a", time = 1.0))
        assertEquals(done, done.withCatchDetail(CatchDetail(id = "b", time = 2.0)))
    }

    @Test fun removingDetailsKeepsTheFish() {
        val t = Trip(startedAt = 0.0).withCatchDetail(CatchDetail(id = "a", time = 1.0)).withoutCatchDetail("a")
        assertEquals(1, t.catchCount)
        assertNull(t.catchDetails)
    }

    @Test fun takingBackAFishTrimsTheNewestDetail() {
        val t = Trip(startedAt = 0.0)
            .withCatchDetail(CatchDetail(id = "a", time = 1.0))
            .withCatchDetail(CatchDetail(id = "b", time = 2.0))
        val back = t.withoutLastCatch()
        assertEquals(1, back.catchCount)
        assertEquals(listOf("a"), back.details.map { it.id })
        assertNull(back.withoutLastCatch().catchDetails)
        // Fewer details than fish: nothing is trimmed.
        val more = Trip(startedAt = 0.0).withCatch(1.0).withCatch(2.0).withCatchDetail(CatchDetail(id = "c", time = 3.0)).withCatch(4.0)
        assertEquals(listOf("c"), more.withoutLastCatch().details.map { it.id })
    }
}
