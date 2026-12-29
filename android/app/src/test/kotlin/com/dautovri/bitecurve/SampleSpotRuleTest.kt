package com.dautovri.bitecurve

import com.dautovri.bitecurve.billing.Entitlements
import com.dautovri.bitecurve.data.SampleSpotRule
import com.dautovri.bitecurve.data.SampleSpotRule.Outcome
import com.dautovri.bitecurve.data.SampleSpotRule.Saved
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.data.Store
import com.dautovri.bitecurve.data.StoreData
import com.dautovri.bitecurve.data.Trip
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The welcome sample never uses up a free spot. The same cases as SampleSpotRuleTests.swift. */
class SampleSpotRuleTest {
    @get:Rule val folder = TemporaryFolder()

    private val limit = Entitlements.freeSpotLimit
    private val sample = Saved("sample", isSample = true)

    private fun own(count: Int) = List(count) { Saved("own$it", isSample = false) }

    private fun adding(spots: List<Saved>, unlimited: Boolean = false, freeLimit: Int = limit) =
        SampleSpotRule.addingOwnSpot(spots, unlimited, freeLimit)

    @Test fun theFirstOwnSpotReplacesTheSampleWithoutPlans() {
        assertEquals(Outcome.Add(listOf("sample")), adding(listOf(sample)))
        // Also with a free limit of one: the sample alone never brings the plans.
        assertEquals(Outcome.Add(listOf("sample")), adding(listOf(sample), freeLimit = 1))
    }

    @Test fun theSampleUsesNoFreeSpot() {
        assertEquals(2, SampleSpotRule.ownCount(listOf(sample) + own(2)))
        assertEquals(Outcome.Add(listOf("sample")), adding(listOf(sample) + own(limit - 1)))
    }

    @Test fun ownSpotsMeetTheLimitAsBefore() {
        assertEquals(Outcome.Add(), adding(own(1)))
        assertEquals(Outcome.Add(), adding(own(limit - 1)))
        assertEquals(Outcome.LimitReached, adding(own(limit)))
        assertEquals(Outcome.LimitReached, adding(listOf(sample) + own(limit)))
        // One own spot with a free limit of one: the plans, sample or not.
        assertEquals(Outcome.LimitReached, adding(own(1), freeLimit = 1))
        assertEquals(Outcome.LimitReached, adding(listOf(sample) + own(1), freeLimit = 1))
    }

    @Test fun whenUnlimitedTheOwnSpotIsAddedNextToTheSample() {
        assertEquals(Outcome.Add(), adding(listOf(sample), unlimited = true))
        assertEquals(Outcome.Add(), adding(listOf(sample) + own(limit + 2), unlimited = true))
    }

    @Test fun aSampleFishedAtIsThePersonsOwn() {
        val fished = Saved("sample", isSample = true, hasTrips = true)
        assertFalse(fished.isGuest)
        assertEquals(Outcome.Add(), adding(listOf(fished)))
        assertEquals(Outcome.LimitReached, adding(listOf(fished) + own(limit - 1)))
    }

    @Test fun theSampleIsSavedOnlyWhileAFreeSpotIsLeft() {
        assertTrue(SampleSpotRule.savesSample(emptyList(), false, limit))
        assertTrue(SampleSpotRule.savesSample(own(limit - 1), false, limit))
        assertFalse(SampleSpotRule.savesSample(own(limit), false, limit))
        assertTrue(SampleSpotRule.savesSample(own(limit), true, limit))
    }

    // Updating from a version that did not flag the sample.

    private val known = listOf(
        SampleSpotRule.KnownSample("Lake Minnetonka", 44.933, -93.563), SampleSpotRule.KnownSample("Botany Bay", -34.0, 151.2),
        SampleSpotRule.KnownSample("Loch Lomond", 56.08, -4.58), SampleSpotRule.KnownSample("Lake Constance", 47.62, 9.38),
    )

    private fun spot(id: String, name: String, latitude: Double, longitude: Double) = SampleSpotRule.Unflagged(id, name, latitude, longitude)

    @Test fun anUnflaggedSampleIsKnownByNameAndPlace() {
        val spots = listOf(spot("a", "Lake Constance", 47.62, 9.38), spot("b", "Müggelsee", 52.43, 13.65))
        assertEquals(listOf("a"), SampleSpotRule.unflaggedSamples(spots, null, known))
        for (water in known) {
            assertEquals(listOf("x"), SampleSpotRule.unflaggedSamples(listOf(spot("x", water.name, water.latitude, water.longitude)), null, known))
        }
    }

    @Test fun aRenamedSampleOrAPinNearbyIsThePersonsOwn() {
        val spots = listOf(spot("a", "Bodensee, Hafen", 47.62, 9.38), spot("b", "Lake Constance", 47.6213, 9.3794))
        assertEquals(emptyList<String>(), SampleSpotRule.unflaggedSamples(spots, null, known))
    }

    @Test fun theRememberedIdWinsOverTheName() {
        assertEquals(listOf("a"), SampleSpotRule.unflaggedSamples(listOf(spot("a", "My lake", 47.62, 9.38)), "a", known))
    }

    /** The upgrader's trap: only the old, unflagged sample saved. Once flagged, the own spot replaces it. */
    @Test fun anUpgraderWithOnlyTheSampleGetsTheirSpot() {
        val ids = SampleSpotRule.unflaggedSamples(listOf(spot("old", "Loch Lomond", 56.08, -4.58)), null, known)
        val saved = listOf(Saved("old", isSample = "old" in ids))
        assertEquals(Outcome.Add(listOf("old")), adding(saved, freeLimit = 1))
        assertEquals(Outcome.Add(listOf("old")), adding(saved + own(limit - 1)))
    }

    // The store.

    /** A store written before the flag: it opens, and nothing in it is a sample. */
    @Test fun aStoreWithoutTheFlagStillOpens() {
        val old = """{"spots":[{"id":"s","name":"Bay","latitude":52.5,"longitude":13.4,"waterRaw":"warmFreshwater","speciesRaw":"general","createdAt":1.0}],"trips":[]}"""
        val data = Json { ignoreUnknownKeys = true }.decodeFromString<StoreData>(old)
        assertEquals("Bay", data.spots.single().name)
        assertFalse(data.spots.single().isSample)
        val file = folder.newFile("store.json").apply { writeText(old) }
        assertEquals(listOf(Saved("s", isSample = false)), Store(file).data.value.sampleStates())
    }

    @Test fun theFlagIsWrittenAndReadBack() {
        val file = folder.newFolder().resolve("store.json")
        Store(file).addSpot(Spot(id = "s", name = "Lake Constance", latitude = 47.62, longitude = 9.38, isSample = true))
        val again = Store(file).data.value
        assertTrue(again.spots.single().isSample)
        assertTrue(again.isGuestSample(again.spots.single()))
    }

    @Test fun theOwnSpotTakesTheSamplesPlaceInOneWrite() {
        val store = Store(folder.newFolder().resolve("store.json"))
        store.addSpot(Spot(id = "sample", name = "Lake Constance", latitude = 47.62, longitude = 9.38, isSample = true))
        val adding = adding(store.data.value.sampleStates()) as Outcome.Add
        store.addSpot(Spot(id = "own", name = "Müggelsee", latitude = 52.43, longitude = 13.65), adding.replacing)
        assertEquals(listOf("own"), store.data.value.spots.map { it.id })
        // With a trip there the sample is the person's own: it stays and counts.
        store.addSpot(Spot(id = "sample2", name = "Loch Lomond", latitude = 56.08, longitude = -4.58, isSample = true))
        store.addTrip(Trip(spotId = "sample2"))
        assertFalse(store.data.value.isGuestSample(store.data.value.spots.last()))
        assertEquals(Outcome.Add(), adding(store.data.value.sampleStates()))
        assertEquals(2, SampleSpotRule.ownCount(store.data.value.sampleStates()))
    }
}
