package com.dautovri.bitecurve

import com.dautovri.bitecurve.core.Forecaster
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.core.SpotContext
import com.dautovri.bitecurve.core.WaterType
import com.dautovri.bitecurve.data.Store
import com.dautovri.bitecurve.data.StoreData
import com.dautovri.bitecurve.data.Trip
import com.dautovri.bitecurve.data.TripRecorder
import com.dautovri.bitecurve.data.windowTrip
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TripRecorderTest {
    @get:Rule val folder = TemporaryFolder()

    private val context = SpotContext(52.5, 13.4, WaterType.WARM_FRESHWATER, Species.NORTHERN_PIKE)
    private val start = 1_780_000_000.0
    private val finish = start + 2 * 3600
    private val hours = (-50..10).map {
        com.dautovri.bitecurve.core.HourConditions(start + it * 3600, 1012.0, 0.5, 8.0, 200.0, 16.0)
    }
    private val points = Forecaster.curve(context, hours, start, finish + 900)

    @Test fun theFitRecordNamesTheModelAndCarriesTheAnswer() {
        val trip = Trip(spotId = "a", startedAt = start, endedAt = finish, catchCount = 1, catchTimes = listOf(start + 600), planned = true)
        val scored = TripRecorder.scored(trip, context, null, points, start, finish)
        val fit = scored.fitRecord!!
        assertEquals(Forecaster.modelID, fit.model)
        assertEquals(true, fit.planned)
        assertNotNull(scored.forecastIndex)
        // Not answered stays not answered.
        assertNull(TripRecorder.scored(trip.copy(planned = null), context, null, points, start, finish).fitRecord!!.planned)
    }

    @Test fun assumedHoursFeedTheCatchRateOnly() {
        val trip = Trip(spotId = "a", startedAt = start, endedAt = finish)
        val scored = TripRecorder.scored(trip, context, null, points, start, finish, keepsForecastRecords = false)
        assertNotNull(scored.expectedCatch)
        assertNull(scored.fitRecord)
        assertNull(scored.bandHours)
        assertNull(scored.forecastIndex)
    }

    @Test fun aWindowIsLoggedOnceAndNeverOverAnotherTrip() {
        val spot = com.dautovri.bitecurve.data.Spot(id = "a", name = "A", latitude = 52.5, longitude = 13.4)
        val data = StoreData(spots = listOf(spot))
        val trip = data.windowTrip("a", start, finish, 900)!!
        assertEquals(finish, trip.endedAt!!, 0.0)
        assertEquals(500, trip.catchCount)
        assertNotNull(trip.expectedCatch)
        assertNull(trip.catchTimes)
        assertNull(data.copy(trips = listOf(trip)).windowTrip("a", start, finish, 1))
        // A running trip there, an unknown spot, an empty window.
        assertNull(data.copy(trips = listOf(Trip(spotId = "a", startedAt = finish + 10))).windowTrip("a", start, finish, 1))
        assertNull(data.windowTrip("b", start, finish, 1))
        assertNull(data.windowTrip("a", finish, start, 1))
        // A trip that ended before the window does not count.
        assertNotNull(data.copy(trips = listOf(Trip(spotId = "a", startedAt = start - 7200, endedAt = start))).windowTrip("a", start, finish, 0))
    }

    @Test fun savedDataFromTheLastReleaseStillLoads() {
        val old = """{"spots":[],"trips":[{"id":"t","spotId":null,"startedAt":1.0,"endedAt":2.0,"catchCount":1,"notes":"",
            "expectedCatch":0.5,"catchTimes":[1.5],"bandHours":null,"bandCatches":null,"forecastIndex":null,
            "fitRecord":{"v":1,"water":"warmFreshwater","species":"northernPike","waterTempC":null,"waterSource":null,
            "hasBank":false,"hasTideStation":false,"slices":[]},"sharedAt":null}]}"""
        val file = folder.newFile("store.json").apply { writeText(old) }
        val trip = Store(file).data.value.trips.single()
        assertNull(trip.planned)
        assertNull(trip.fitRecord!!.model)
        assertNull(trip.fitRecord!!.planned)
        // And the new fields survive a round trip.
        val json = Json { encodeDefaults = true }
        val next = StoreData(trips = listOf(trip.copy(planned = false)))
        assertEquals(next, json.decodeFromString(StoreData.serializer(), json.encodeToString(StoreData.serializer(), next)))
    }
}
