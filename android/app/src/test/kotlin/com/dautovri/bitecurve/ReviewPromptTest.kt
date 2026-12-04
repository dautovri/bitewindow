package com.dautovri.bitecurve

import com.dautovri.bitecurve.data.Trip
import com.dautovri.bitecurve.ui.ReviewPrompt
import com.dautovri.bitecurve.ui.StoreLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPromptTest {
    private val now = 1_780_000_000.0
    private val earlier = Trip(startedAt = now - 90_000, endedAt = now - 86_400, catchCount = 0)
    private val ended = Trip(startedAt = now - 7200, endedAt = now, catchCount = 2)

    private fun due(trip: Trip = ended, trips: List<Trip> = listOf(earlier, trip), lastVersion: String? = null, lastAt: Double = 0.0) =
        ReviewPrompt.isDue(trip, trips, "1.2.0", lastVersion, lastAt, now)

    @Test fun asksAfterASecondTripWithFish() {
        assertTrue(due())
        assertFalse("the first trip", due(trips = listOf(ended)))
        assertFalse("no fish", due(ended.copy(catchCount = 0)))
        assertFalse("too short", due(ended.copy(startedAt = now - 600)))
        assertFalse("forgotten running", due(ended.copy(startedAt = now - 30 * 3600)))
        assertFalse("another trip runs", due(trips = listOf(earlier, ended, Trip(startedAt = now))))
        assertFalse("an over-long trip does not count", due(trips = listOf(earlier.copy(startedAt = now - 400_000), ended)))
    }

    @Test fun onceAVersionAndOnceInNinetyDays() {
        assertFalse(due(lastVersion = "1.2.0"))
        assertFalse(due(lastVersion = "1.1.0", lastAt = now - 89 * 86_400))
        assertTrue(due(lastVersion = "1.1.0", lastAt = now - 90 * 86_400))
    }

    @Test fun feedbackCarriesTheVersionsOnly() {
        assertEquals("\n\n\u2014\nBiteCurve 1.2.0 (2)\nAndroid 15", StoreLinks.feedbackBody("1.2.0", 2, "15"))
    }
}
