package com.dautovri.bitecurve

import com.dautovri.bitecurve.core.FactorSlice
import com.dautovri.bitecurve.core.Geohash
import com.dautovri.bitecurve.data.ForecastService
import com.dautovri.bitecurve.data.SharingSettings
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.data.Store
import com.dautovri.bitecurve.data.Trip
import com.dautovri.bitecurve.data.TripFitRecord
import com.dautovri.bitecurve.data.TripSharing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** The worker is stood in for by a function or an interceptor: nothing leaves the machine. */
class TripSharingTest {
    @get:Rule val folder = TemporaryFolder()

    private class Settings(enabled: Boolean) : SharingSettings {
        override val sharingEnabled = MutableStateFlow(enabled)
        override fun setSharingEnabled(value: Boolean) { sharingEnabled.value = value }
        override var sharingAngler: String? = null
    }

    private class Worker(var status: Int? = 204) {
        val sent = mutableListOf<Pair<String, String>>()
        var gate: CompletableDeferred<Unit>? = null
        suspend fun post(path: String, body: String): Int? {
            sent.add(path to body)
            gate?.await()
            return status
        }
    }

    private val fit = TripFitRecord(
        water = "coldFreshwater", species = "northernPike", waterTempC = 12.5, waterSource = "modelled",
        hasBank = false, hasTideStation = false, slices = listOf(FactorSlice(1.0, 2, listOf(0.1, 0.2, 0.0, 0.0, 0.3, 0.0))),
        model = "prior-1",
    )
    private val spot = Spot(id = "s", name = "Secret Bay", latitude = 52.5163, longitude = 13.3777, timeZoneId = "Europe/Berlin")
    private val start = 1_780_000_000.0

    private fun trip(id: String, fit: TripFitRecord? = this.fit, spotId: String? = "s", endedAt: Double? = start + 3600) =
        Trip(id = id, spotId = spotId, startedAt = start, endedAt = endedAt, catchCount = 2, catchTimes = listOf(start + 60, start + 100), notes = "my note", fitRecord = fit)

    private fun store(vararg trips: Trip) = Store(folder.newFile().apply { delete() }).apply {
        addSpot(spot)
        trips.forEach(::addTrip)
    }

    private fun keys(body: String) = Json.parseToJsonElement(body).jsonObject.keys

    @Test fun exactlyTheFieldsTheIosAppSends() {
        val payload = TripSharing.payload(fit, "0123456789abcdef", spot.latitude, spot.longitude, 5, listOf(start + 60, start + 100))!!
        val body = TripSharing.encode(payload)
        assertEquals(
            setOf("v", "angler", "gh", "month", "water", "species", "waterTempC", "waterSource", "hasBank", "hasTideStation", "burst", "slices", "model"),
            keys(body),
        )
        assertEquals(Geohash.encode(spot.latitude, spot.longitude, 5), payload.gh)
        assertEquals(5, payload.gh.length)
        assertTrue(payload.burst)
        for (secret in listOf("52.5", "13.3", "Secret", "my note", "1780000")) assertFalse(secret, body.contains(secret))
        // Answered, and without water: the optional fields come and go.
        val other = TripSharing.encode(TripSharing.payload(fit.copy(waterSource = null, planned = false, model = null), "0123456789abcdef", 0.0, 0.0, 5, listOf(start, start + 600))!!)
        assertTrue("planned" in keys(other))
        assertFalse("waterTempC" in keys(other))
        assertFalse("waterSource" in keys(other))
        assertTrue(other.contains("\"model\":\"prior-1\""))
        assertTrue(other.contains("\"burst\":false"))
        assertTrue(other.contains("\"v\":2"))
    }

    @Test fun unusableTripsAreNotSent() {
        fun of(slices: List<FactorSlice>) = TripSharing.payload(fit.copy(slices = slices), "a", 0.0, 0.0, 1, emptyList())
        val z = List(6) { 0.0 }
        assertNull(of(emptyList()))
        assertNull(of(listOf(FactorSlice(0.2, 0, z))))
        assertNull(of(List(25) { FactorSlice(0.5, 0, z) }))
        assertNotNull(of(listOf(FactorSlice(0.25, 0, z))))
    }

    @Test fun nothingLeavesWhileSharingIsOff() = runBlocking {
        val worker = Worker()
        val settings = Settings(false)
        TripSharing(store(trip("a")), settings, worker::post).sendPending()
        assertTrue(worker.sent.isEmpty())
        assertNull(settings.sharingAngler)
    }

    @Test fun noIdIsMadeWhenNothingCanBeSent() = runBlocking {
        val worker = Worker()
        val settings = Settings(true)
        TripSharing(store(trip("a", fit = fit.copy(slices = emptyList()))), settings, worker::post).sendPending()
        assertTrue(worker.sent.isEmpty())
        assertNull(settings.sharingAngler)
    }

    @Test fun sentTripsAreMarkedAndNotSentAgain() = runBlocking {
        val worker = Worker()
        val settings = Settings(true)
        val store = store(trip("a"), trip("noRecord", fit = null), trip("noSpot", spotId = null), trip("running", endedAt = null))
        val sharing = TripSharing(store, settings, worker::post)
        sharing.sendPending()
        sharing.sendPending()
        assertEquals(1, worker.sent.size)
        assertEquals("trip", worker.sent[0].first)
        assertTrue(settings.sharingAngler!!.matches(Regex("[0-9a-f]{16}")))
        assertEquals(1, TripSharing.sharedCount(store.data.value.trips))
    }

    @Test fun refusedTripsAreDroppedAndNotCounted() = runBlocking {
        val worker = Worker(400)
        val store = store(trip("a"), trip("b"))
        val sharing = TripSharing(store, Settings(true), worker::post)
        sharing.sendPending()
        sharing.sendPending()
        assertEquals(2, worker.sent.size)
        assertEquals(0, TripSharing.sharedCount(store.data.value.trips))
    }

    @Test fun busyOrUnreachableMeansLater() = runBlocking {
        for (status in listOf(429, 502, 503, 500, null)) {
            val worker = Worker(status)
            val store = store(trip("a"), trip("b"))
            val sharing = TripSharing(store, Settings(true), worker::post)
            sharing.sendPending()
            assertEquals("$status stops the round", 1, worker.sent.size)
            assertNull(store.data.value.trips.first().sharedAt)
            worker.status = 204
            sharing.sendPending()
            assertEquals(2, TripSharing.sharedCount(store.data.value.trips))
        }
    }

    @Test fun deletingForgetsTheIdAndSwitchesSharingOff() = runBlocking {
        val worker = Worker()
        val settings = Settings(true)
        val store = store(trip("a"))
        val sharing = TripSharing(store, settings, worker::post)
        sharing.sendPending()
        val id = settings.sharingAngler!!
        assertTrue(sharing.deleteShared())
        assertEquals("trip/delete" to "{\"angler\":\"$id\"}", worker.sent.last())
        assertNull(settings.sharingAngler)
        assertFalse(settings.sharingEnabled.value)
        assertNull(store.data.value.trips.single().sharedAt)
    }

    @Test fun aFailedDeletionChangesNothing() = runBlocking {
        val worker = Worker()
        val settings = Settings(true)
        val store = store(trip("a"))
        val sharing = TripSharing(store, settings, worker::post)
        sharing.sendPending()
        val id = settings.sharingAngler
        worker.status = 503
        assertFalse(sharing.deleteShared())
        assertEquals(id, settings.sharingAngler)
        assertTrue(settings.sharingEnabled.value)
        assertTrue(sharing.deleteFailed.value)
        assertEquals(1, TripSharing.sharedCount(store.data.value.trips))
    }

    @Test fun deletionWaitsForTheUploadInTheAir() = runBlocking {
        val worker = Worker().apply { gate = CompletableDeferred() }
        val settings = Settings(true)
        val sharing = TripSharing(store(trip("a"), trip("b")), settings, worker::post)
        val sending = async { sharing.sendPending() }
        yield()
        val deletion = async { sharing.deleteShared() }
        yield()
        assertEquals(listOf("trip"), worker.sent.map { it.first })
        worker.gate!!.complete(Unit)
        sending.await()
        assertTrue(deletion.await())
        // The second trip never went: sharing was already off.
        assertEquals(listOf("trip", "trip/delete"), worker.sent.map { it.first })
    }

    @Test fun anUploadAnsweredAfterTheSwitchWentOffIsStillRemembered() = runBlocking {
        val worker = Worker().apply { gate = CompletableDeferred() }
        val settings = Settings(true)
        val store = store(trip("a"), trip("b"))
        val sending = async { TripSharing(store, settings, worker::post).sendPending() }
        yield()
        settings.setSharingEnabled(false)
        worker.gate!!.complete(Unit)
        sending.await()
        assertEquals(1, worker.sent.size)
        assertEquals(1, TripSharing.sharedCount(store.data.value.trips))
    }

    @Test fun aTripEndedDuringARoundGoesRightAfterIt() = runBlocking {
        val worker = Worker().apply { gate = CompletableDeferred() }
        val store = store(trip("a"))
        val sharing = TripSharing(store, Settings(true), worker::post)
        val sending = async { sharing.sendPending() }
        yield()
        store.addTrip(trip("late"))
        sharing.sendPending()
        worker.gate!!.complete(Unit)
        sending.await()
        assertEquals(2, worker.sent.size)
        assertEquals(2, TripSharing.sharedCount(store.data.value.trips))
    }

    @Test fun theServicePostsJsonAndReportsTheStatus() = runBlocking {
        var seen = ""
        var answer: Int? = 204
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            seen = "${request.method} ${request.url.encodedPath} ${request.body!!.contentType()} $body"
            val code = answer ?: throw IOException("no signal")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x").body("".toResponseBody()).build()
        }).build()
        val service = ForecastService(folder.newFolder(), { "http://worker.invalid" }, client)
        assertEquals(204, service.post("trip/delete", "{}"))
        assertEquals("POST /trip/delete application/json {}", seen)
        answer = null
        assertNull(service.post("trip", "{}"))
    }
}
