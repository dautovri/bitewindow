package com.dautovri.bitecurve

import com.dautovri.bitecurve.data.Forecast
import com.dautovri.bitecurve.data.ForecastService
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The worker is stood in for by an interceptor: nothing leaves the machine. */
class ForecastServiceTest {
    @get:Rule val folder = TemporaryFolder()

    private class Reply(val code: Int, val body: String, val cache: String? = null)

    private class Worker(var reply: (Request) -> Reply?) : Interceptor {
        val requests = CopyOnWriteArrayList<Request>()
        val arrived = CountDownLatch(1)
        var gate: CountDownLatch? = null

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            requests.add(request)
            arrived.countDown()
            gate?.await(5, TimeUnit.SECONDS)
            val answer = reply(request) ?: throw IOException("no signal")
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(answer.code).message("x")
                .apply { answer.cache?.let { header("x-cache", it) } }
                .body(answer.body.toResponseBody("application/json".toMediaType())).build()
        }
    }

    private var now = Instant.parse("2026-06-10T12:00:00Z").toEpochMilli()

    private fun service(worker: Worker, dir: File = folder.root) =
        ForecastService(dir, { "http://worker.invalid" }, OkHttpClient.Builder().addInterceptor(worker).build()) { now }

    private fun wx(fetchedAt: String, pressure: Int = 1010) =
        """{"gh":"u33db","fetchedAt":"$fetchedAt","hours":[{"t":"2026-06-10T12:00:00Z","p":$pressure,"c":0.5,"ws":10,"wd":200,"ta":15}]}"""

    private fun seconds(iso: String) = Instant.parse(iso).toEpochMilli() / 1000.0

    private val lat = 52.5
    private val lon = 13.4

    @Test fun asksForStaleCopiesAndDatesDataByTheWorker() = runBlocking {
        val worker = Worker { Reply(200, wx("2026-06-10T11:15:00.250Z")) }
        val service = service(worker)
        val live = service.forecast(lat, lon)
        assertEquals("1", worker.requests.single().header("x-accept-stale"))
        assertEquals(Forecast.Source.LIVE, live.source)
        assertEquals(seconds("2026-06-10T11:15:00.250Z"), live.fetchedAt!!, 0.001)
        assertEquals(live.fetchedAt!!, service.cached(lat, lon)!!.fetchedAt!!, 0.001)
    }

    @Test fun aTimeInTheFutureIsClampedToNow() = runBlocking {
        val live = service(Worker { Reply(200, wx("2026-06-11T00:00:00Z")) }).forecast(lat, lon)
        assertEquals(now / 1000.0, live.fetchedAt!!, 0.001)
    }

    @Test fun aStaleAnswerIsShownAsSavedWithItsOwnTime() = runBlocking {
        val service = service(Worker { Reply(200, wx("2026-06-09T08:00:00Z"), "stale") })
        val result = service.forecast(lat, lon)
        assertEquals(Forecast.Source.CACHED, result.source)
        assertEquals(Forecast.Failure.UNAVAILABLE, result.failure)
        assertEquals(seconds("2026-06-09T08:00:00Z"), result.fetchedAt!!, 0.001)
        assertEquals(result.fetchedAt!!, service.cached(lat, lon)!!.fetchedAt!!, 0.001)
    }

    @Test fun anOlderStaleAnswerDoesNotReplaceTheSavedCopy() = runBlocking {
        val worker = Worker { Reply(200, wx("2026-06-10T09:00:00Z", 1001)) }
        val service = service(worker)
        service.forecast(lat, lon)
        now += 121_000
        worker.reply = { Reply(200, wx("2026-06-09T09:00:00Z", 999), "stale") }
        val result = service.forecast(lat, lon)
        assertEquals(Forecast.Source.CACHED, result.source)
        assertEquals(1001.0, result.hours.single().pressureHPa, 0.0)
        assertEquals(seconds("2026-06-10T09:00:00Z"), service.cached(lat, lon)!!.fetchedAt!!, 0.001)
    }

    @Test fun aLiveAnswerIsReusedForTwoMinutes() = runBlocking {
        val worker = Worker { Reply(200, wx("2026-06-10T11:00:00Z")) }
        val service = service(worker)
        service.forecast(lat, lon)
        now += 119_000
        assertEquals(Forecast.Source.LIVE, service.forecast(lat, lon).source)
        assertEquals(1, worker.requests.size)
        now += 2_000
        service.forecast(lat, lon)
        assertEquals(2, worker.requests.size)
    }

    @Test fun aFailureIsNotReused() = runBlocking {
        val worker = Worker { Reply(503, """{"error":"budget"}""") }
        val service = service(worker)
        assertEquals(Forecast.Failure.UNAVAILABLE, service.forecast(lat, lon).failure)
        worker.reply = { null }
        assertEquals(Forecast.Failure.UNREACHABLE, service.forecast(lat, lon).failure)
        assertEquals(2, worker.requests.size)
    }

    @Test fun callersShareOneRequestAndACancelledFirstCallerStillSaves() = runBlocking {
        val worker = Worker { Reply(200, wx("2026-06-10T11:00:00Z")) }
        val gate = CountDownLatch(1)
        worker.gate = gate
        val service = service(worker)
        val owner = launch(Dispatchers.Default) { service.forecast(lat, lon) }
        assertTrue(worker.arrived.await(5, TimeUnit.SECONDS))
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { service.forecast(lat, lon) }
        withTimeout(2_000) { owner.cancelAndJoin() }
        gate.countDown()
        assertEquals(Forecast.Source.LIVE, withTimeout(5_000) { waiter.await() }.source)
        assertEquals(1, worker.requests.size)
        assertEquals(1, service.cached(lat, lon)!!.hours.size)
    }

    @Test fun anAbandonedLoadStillSavesTheAnswer() = runBlocking {
        val worker = Worker { Reply(200, wx("2026-06-10T11:00:00Z")) }
        val gate = CountDownLatch(1)
        worker.gate = gate
        val service = service(worker)
        val only = launch(Dispatchers.Default) { service.forecast(lat, lon) }
        assertTrue(worker.arrived.await(5, TimeUnit.SECONDS))
        withTimeout(2_000) { only.cancelAndJoin() }
        gate.countDown()
        withTimeout(5_000) { while (service.cached(lat, lon) == null) kotlinx.coroutines.delay(10) }
    }

    @Test fun aStaleWaterEstimateStaysInMemoryOnly() = runBlocking {
        val worker = Worker { Reply(200, """{"tempC":14.5,"source":"air"}""", "stale") }
        val service = service(worker)
        assertEquals(14.5, service.waterEstimate(lat, lon, false)!!.tempC, 0.0)
        assertEquals(14.5, service.cachedWaterEstimate(lat, lon, false)!!.tempC, 0.0)
        assertTrue(folder.root.list()!!.none { it.startsWith("water-") })
        // A new process has nothing saved.
        assertNull(service(worker).cachedWaterEstimate(lat, lon, false))
    }

    @Test fun aFreshWaterEstimateIsSaved() = runBlocking {
        val worker = Worker { Reply(200, """{"tempC":14.5,"source":"air"}""", "miss") }
        service(worker).waterEstimate(lat, lon, false)
        assertEquals(14.5, service(worker).cachedWaterEstimate(lat, lon, false)!!.tempC, 0.0)
    }

    /** The map saves every area looked at: old ones go at the next start, tide stations stay. */
    @Test fun expiredForecastsAreRemovedOnStart() {
        val folder = java.nio.file.Files.createTempDirectory("forecasts").toFile()
        fun file(name: String, days: Long) = java.io.File(folder, name).apply { writeText("{}"); setLastModified(System.currentTimeMillis() - days * 86_400_000L) }
        val old = listOf(file("forecast-aaaaa.json", 15), file("water-salt-aaaaa.json", 15))
        val kept = listOf(file("forecast-bbbbb.json", 9), file("tide-aaaaa.json", 40))
        ForecastService(folder, { "http://worker.invalid" })
        val end = System.currentTimeMillis() + 5000
        while (old.any { it.exists() } && System.currentTimeMillis() < end) Thread.sleep(20)
        org.junit.Assert.assertTrue(old.none { it.exists() })
        org.junit.Assert.assertTrue(kept.all { it.exists() })
        folder.deleteRecursively()
    }
}
