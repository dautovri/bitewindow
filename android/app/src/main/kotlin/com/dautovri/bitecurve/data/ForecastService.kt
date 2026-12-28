package com.dautovri.bitecurve.data

import android.util.Log
import com.dautovri.bitecurve.core.Forecaster
import com.dautovri.bitecurve.core.Geohash
import com.dautovri.bitecurve.core.HourConditions
import com.dautovri.bitecurve.core.ScorePoint
import com.dautovri.bitecurve.core.SpotContext
import com.dautovri.bitecurve.core.TideStation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class Forecast(
    val hours: List<HourConditions>,
    val source: Source,
    /** When the worker got the data from the weather service, seconds since 1970. Null when nothing is saved. */
    val fetchedAt: Double? = null,
    /** Why the live forecast is not shown; null when it is, or when nothing was asked yet. */
    val failure: Failure? = null,
) {
    /** LIVE: just downloaded. CACHED: a saved copy, on disk or the worker's. NONE: no weather at all. */
    enum class Source { LIVE, CACHED, NONE }

    /** UNREACHABLE: no answer (no signal, timeout). UNAVAILABLE: the worker answered with an error (429/503 budget, bad data). */
    enum class Failure { UNREACHABLE, UNAVAILABLE }
}

/** Estimated water temperature from the worker (`/water`): "sst" at sea, "air" inland. */
@Serializable
data class WaterEstimate(val tempC: Double, val source: String)

/**
 * Requests already on their way, by key. The refresh, a spot card and the detail screen often
 * ask for the same place at the same moment; they all wait for one request. The work runs in
 * its own scope: it finishes, and saves its answer, even when every screen that asked is gone,
 * and a cancelled first caller does not take the others down with it.
 */
private class Flights<T>(private val scope: CoroutineScope) {
    private val running = HashMap<String, Deferred<T>>()

    suspend fun run(key: String, work: suspend () -> T): T {
        var started: Deferred<T>? = null
        val task = synchronized(running) { running[key] ?: scope.async { work() }.also { running[key] = it; started = it } }
        // Outside the lock: called at once when the work has already finished.
        started?.let { new -> new.invokeOnCompletion { synchronized(running) { if (running[key] === new) running.remove(key) } } }
        return task.await()
    }
}

/**
 * Port of App/BiteWindow/Services/ForecastService.swift: hourly weather from the cache worker
 * (backend/), keyed by geohash-5, with the last answer kept on disk for use without signal.
 * With no network and nothing saved the forecast is empty and the score rests on sun, moon
 * and tide alone; nothing here ever invents weather.
 */
class ForecastService(
    private val dir: File,
    private val baseUrl: () -> String,
    /** Short timeouts: with one bar of signal the saved forecast should show within seconds. */
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build(),
    /** Milliseconds since 1970; tests move it. */
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val forecastFlights = Flights<Forecast>(scope)
    private val tideFlights = Flights<TideStation?>(scope)
    private val waterFlights = Flights<WaterEstimate?>(scope)

    /**
     * When each place's forecast last came in live, so a second ask within two minutes is
     * answered from disk instead of the network.
     */
    private val lastLive = ConcurrentHashMap<String, Long>()

    @Serializable
    private class Payload(
        val gh: String = "",
        /** When the worker got this forecast from WeatherKit (missing in very old saved files). */
        val fetchedAt: String? = null,
        val hours: List<Hour> = emptyList(),
    ) {
        @Serializable
        class Hour(
            val t: String, val p: Double, val c: Double, val ws: Double, val wd: Double? = null, val ta: Double,
            /** Gust km/h, chance of precipitation 0...1, and "snow" when it is not rain (worker since 1.4). */
            val g: Double? = null, val pc: Double? = null, val pt: String? = null,
        )
    }

    @Serializable
    private class TidePayload(val gh: String = "", val station: TideStation? = null)

    @Serializable
    private class WaterPayload(val tempC: Double? = null, val source: String? = null)

    /** Time of the last successful `prefetch`; screens reload when it changes. */
    private val prefetched = MutableStateFlow(0.0)
    val lastPrefetch: StateFlow<Double> = prefetched

    init {
        dir.mkdirs()
        prefetched.value = File(dir, "last-prefetch").takeIf { it.exists() }?.readText()?.toDoubleOrNull() ?: 0.0
        scope.launch { removeExpired() }
    }

    /** The map saves weather for every area looked at. After two weeks none of its hours are left to show. */
    private fun removeExpired() {
        val limit = System.currentTimeMillis() - 14 * 86_400_000L
        dir.listFiles { file -> (file.name.startsWith("forecast-") || file.name.startsWith("water-")) && file.lastModified() < limit }?.forEach { it.delete() }
    }

    private fun forecastFile(gh: String) = File(dir, "forecast-$gh.json")
    private fun tideFile(gh: String) = File(dir, "tide-$gh.json")
    private fun waterFile(gh: String, isSalt: Boolean) = File(dir, "water-${if (isSalt) "salt" else "fresh"}-$gh.json")

    /** Best effort: a full disk costs the saved copy, not the answer. */
    private fun write(file: File, text: String) {
        runCatching {
            val temp = File(dir, file.name + ".tmp")
            temp.writeText(text)
            if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
        }.onFailure { Log.i("BiteCurve", "Saving ${file.name} failed: ${it.message}") }
    }

    /** `isStale`: the worker's last good copy, sent while its weather budget is spent. */
    private class Answer(val code: Int, val body: String, val isStale: Boolean)

    /** One GET; the worker's answer, or null when it could not be reached. */
    private suspend fun get(path: String, query: Map<String, String>): Answer? = withContext(Dispatchers.IO) {
        val url = "${baseUrl().trimEnd('/')}/$path".toHttpUrlOrNull()?.newBuilder()
            ?.apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }?.build() ?: return@withContext null
        try {
            // `x-accept-stale` lets the worker answer with its last good copy (`x-cache: stale`)
            // when its daily WeatherKit budget is spent, instead of a 503.
            val request = Request.Builder().url(url).header("x-accept-stale", "1").build()
            client.newCall(request).execute().use { Answer(it.code, it.body.string(), it.header("x-cache") == "stale") }
        } catch (e: Exception) {
            Log.i("BiteCurve", "GET /$path failed: ${e.message}")
            null
        }
    }

    /** One POST of a JSON body; the worker's status, or null when it could not be reached. */
    suspend fun post(path: String, body: String): Int? = withContext(Dispatchers.IO) {
        val url = "${baseUrl().trimEnd('/')}/$path".toHttpUrlOrNull() ?: return@withContext null
        try {
            // As bytes, so the header is exactly `application/json`.
            val request = Request.Builder().url(url).post(body.toByteArray().toRequestBody("application/json".toMediaType())).build()
            client.newCall(request).execute().use { it.code }
        } catch (e: Exception) {
            Log.i("BiteCurve", "POST /$path failed: ${e.message}")
            null
        }
    }

    /** The hours of a worker answer, and when the worker fetched them (seconds since 1970). */
    private fun decode(text: String): Pair<List<HourConditions>, Double?>? {
        val payload = runCatching { json.decodeFromString<Payload>(text) }.getOrNull() ?: return null
        val hours = payload.hours.mapNotNull { h ->
            val time = seconds(h.t) ?: return@mapNotNull null
            HourConditions(
                time, h.p, h.c, h.ws, h.wd, h.ta,
                gustKmh = h.g?.takeIf { it.isFinite() && it >= 0 },
                precipChance = h.pc?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0),
                precipIsSnow = h.pc?.let { h.pt == "snow" },
            )
        }
        // A time in the future would make a saved copy look fresher than it is.
        return hours to payload.fetchedAt?.let(::seconds)?.let { minOf(it, clock() / 1000.0) }
    }

    private fun seconds(iso: String): Double? = runCatching { Instant.parse(iso).toEpochMilli() / 1000.0 }.getOrNull()

    /**
     * `forMap`: only to colour the map. The worker answers these from a smaller share of its daily
     * budget and with a forecast up to three hours old.
     */
    suspend fun forecast(latitude: Double, longitude: Double, forMap: Boolean = false): Forecast {
        val gh = Geohash.encode(latitude, longitude, 5)
        val recent = lastLive[gh]?.let { clock() - it < LIVE_REUSE_MS } ?: false
        if (recent) {
            saved(latitude, longitude)?.let { return Forecast(it.hours, Forecast.Source.LIVE, it.fetchedAt) }
        }
        return forecastFlights.run(if (forMap) "map-$gh" else gh) {
            downloadForecast(gh, latitude, longitude, forMap).also { if (!forMap && it.source == Forecast.Source.LIVE) lastLive[gh] = clock() }
        }
    }

    /** Runs in the flights' scope (on the IO dispatcher). */
    private suspend fun downloadForecast(gh: String, latitude: Double, longitude: Double, forMap: Boolean): Forecast {
        val answer = get("wx", mapOf("gh" to gh) + mapQuery(forMap))
        if (answer != null && answer.code == 200) {
            val decoded = decode(answer.body)
            if (decoded != null && decoded.first.isNotEmpty()) {
                val (hours, fetchedAt) = decoded
                if (answer.isStale) {
                    // The worker's last good copy while its budget is spent: shown as saved data
                    // with its own time, and kept only when it is newer than the copy on disk.
                    val copy = cached(latitude, longitude)
                    if (copy != null && (copy.fetchedAt ?: 0.0) >= (fetchedAt ?: 0.0)) {
                        return Forecast(copy.hours, Forecast.Source.CACHED, copy.fetchedAt, Forecast.Failure.UNAVAILABLE)
                    }
                    write(forecastFile(gh), answer.body)
                    return Forecast(hours, Forecast.Source.CACHED, fetchedAt, Forecast.Failure.UNAVAILABLE)
                }
                // For the map the worker's answer can be older than the copy a spot saved here.
                val copy = if (forMap) cached(latitude, longitude) else null
                if (copy != null && (copy.fetchedAt ?: 0.0) > (fetchedAt ?: Double.MAX_VALUE)) return Forecast(copy.hours, Forecast.Source.LIVE, copy.fetchedAt)
                write(forecastFile(gh), answer.body)
                return Forecast(hours, Forecast.Source.LIVE, fetchedAt ?: (clock() / 1000.0))
            }
        }
        if (answer != null) Log.i("BiteCurve", "GET /wx answered ${answer.code}; using the saved forecast")
        // 429/503 (`{error:"budget"}`) and any other error answer: the worker is up but has no weather for us.
        val failure = if (answer == null) Forecast.Failure.UNREACHABLE else Forecast.Failure.UNAVAILABLE
        return cached(latitude, longitude)?.let { Forecast(it.hours, it.source, it.fetchedAt, failure) }
            ?: Forecast(emptyList(), Forecast.Source.NONE, failure = failure)
    }

    private fun mapQuery(forMap: Boolean) = if (forMap) mapOf("for" to "map") else emptyMap()

    /** `cached`, read off the calling thread (screens call this from the main thread). */
    suspend fun saved(latitude: Double, longitude: Double): Forecast? = withContext(Dispatchers.IO) { cached(latitude, longitude) }

    /** The forecast saved on disk for this location, without touching the network. */
    fun cached(latitude: Double, longitude: Double): Forecast? {
        val file = forecastFile(Geohash.encode(latitude, longitude, 5))
        val (hours, fetchedAt) = runCatching { decode(file.readText()) }.getOrNull() ?: return null
        if (hours.isEmpty()) return null
        // The worker's own time when the file has it: a copy saved from the worker's cache can
        // be up to an hour older than the moment it was saved here.
        return Forecast(hours, Forecast.Source.CACHED, fetchedAt ?: (file.lastModified() / 1000.0))
    }

    class Place(val latitude: Double, val longitude: Double, val isSalt: Boolean)

    /**
     * Downloads and saves the forecast (and tide constants and the water estimate) for every
     * place, so they are there when the signal is gone. Returns how many forecasts were saved.
     */
    suspend fun prefetch(places: List<Place>): Int {
        var saved = 0
        for (place in places) {
            if (forecast(place.latitude, place.longitude).source == Forecast.Source.LIVE) saved += 1
            if (place.isSalt) tideStation(place.latitude, place.longitude)
            waterEstimate(place.latitude, place.longitude, place.isSalt)
        }
        if (saved > 0) {
            val now = clock() / 1000.0
            withContext(Dispatchers.IO) { write(File(dir, "last-prefetch"), now.toString()) }
            prefetched.value = now
        }
        return saved
    }

    /** The bite curve over a finished trip from the real forecast. Empty without a spot. */
    suspend fun tripPoints(context: SpotContext?, from: Double, to: Double): List<ScorePoint> {
        if (context == null) return emptyList()
        val forecast = forecast(context.latitude, context.longitude)
        // One step past the end, so the curve brackets the whole trip however short it was.
        return withContext(Dispatchers.Default) { Forecaster.curve(context, forecast.hours, from, to + 900) }
    }

    // Water temperature

    private val waterMemo = HashMap<String, Pair<WaterEstimate?, Long>>()

    /**
     * The estimate saved on disk, without touching the network. Water changes by tenths of a
     * degree a day, so a copy up to ten days old is still better than none (offline trips).
     */
    fun cachedWaterEstimate(latitude: Double, longitude: Double, isSalt: Boolean): WaterEstimate? {
        val file = waterFile(Geohash.encode(latitude, longitude, 5), isSalt)
        val now = System.currentTimeMillis()
        // Asked on every redraw of a spot: the disk is read at most once a minute per spot.
        synchronized(waterMemo) {
            waterMemo[file.name]?.let { (estimate, at) -> if (now - at < 60_000) return estimate }
        }
        val estimate = if (file.exists() && now - file.lastModified() < 10 * 86_400_000L) {
            runCatching { json.decodeFromString<WaterEstimate>(file.readText()) }.getOrNull()
        } else null
        synchronized(waterMemo) { waterMemo[file.name] = estimate to now }
        return estimate
    }

    /**
     * Downloads the estimate when the saved one is older than 12 hours. Returns the best
     * available answer; null with no network and nothing saved, or no estimate.
     */
    suspend fun waterEstimate(latitude: Double, longitude: Double, isSalt: Boolean, forMap: Boolean = false): WaterEstimate? {
        val gh = Geohash.encode(latitude, longitude, 5)
        val file = waterFile(gh, isSalt)
        val cached = cachedWaterEstimate(latitude, longitude, isSalt)
        if (cached != null && System.currentTimeMillis() - file.lastModified() < 12 * 3_600_000L) return cached
        return waterFlights.run(file.name + if (forMap) "map" else "") { downloadWaterEstimate(gh, isSalt, file, cached, forMap) }
    }

    private suspend fun downloadWaterEstimate(gh: String, isSalt: Boolean, file: File, cached: WaterEstimate?, forMap: Boolean): WaterEstimate? {
        val answer = get("water", mapOf("gh" to gh, "kind" to if (isSalt) "salt" else "fresh") + mapQuery(forMap)) ?: return cached
        if (answer.code != 200) return cached
        val payload = runCatching { json.decodeFromString<WaterPayload>(answer.body) }.getOrNull() ?: return cached
        val temp = payload.tempC ?: return cached
        val source = payload.source?.takeIf { it == "sst" || it == "air" } ?: return cached
        if (temp < -3 || temp > 40) return cached
        val estimate = WaterEstimate(temp, source)
        // The worker's last good copy while its budget is spent: kept in memory only (the 60 s
        // memo that `cachedWaterEstimate` reads), never on disk, so it cannot restart the saved
        // estimate's age and stay on as if it were new.
        if (!answer.isStale) write(file, json.encodeToString(WaterEstimate.serializer(), estimate))
        synchronized(waterMemo) { waterMemo[file.name] = estimate to System.currentTimeMillis() }
        return estimate
    }

    /** The saved tide station, however old, without touching the network. */
    suspend fun cachedTideStation(latitude: Double, longitude: Double): TideStation? = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString<TidePayload>(tideFile(Geohash.encode(latitude, longitude, 5)).readText()) }.getOrNull()?.station
    }

    /** True when the worker has answered for this place before (a station, or "no station"). */
    suspend fun tideAnswerSaved(latitude: Double, longitude: Double): Boolean = withContext(Dispatchers.IO) {
        val file = tideFile(Geohash.encode(latitude, longitude, 5))
        runCatching { json.decodeFromString<TidePayload>(file.readText()) }.isSuccess
    }

    /**
     * Harmonic constants for the nearest NOAA station, or null when there is none in range, or
     * no network and nothing cached. A saved answer is re-checked after 30 days (1 day for
     * "no station"); a stale copy is still used when the refresh fails.
     */
    suspend fun tideStation(latitude: Double, longitude: Double): TideStation? {
        val gh = Geohash.encode(latitude, longitude, 5)
        val file = tideFile(gh)
        val cached = withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString<TidePayload>(file.readText()) }.getOrNull()
        }
        if (cached != null) {
            val maxAge = if (cached.station == null) 86_400_000L else 30 * 86_400_000L
            if (System.currentTimeMillis() - file.lastModified() < maxAge) return cached.station
        }
        return tideFlights.run(gh) { downloadTide(gh, file, cached?.station) }
    }

    private suspend fun downloadTide(gh: String, file: File, cached: TideStation?): TideStation? {
        val answer = get("tide", mapOf("gh" to gh)) ?: return cached
        if (answer.code != 200) return cached
        val payload = runCatching { json.decodeFromString<TidePayload>(answer.body) }.getOrNull() ?: return cached
        write(file, answer.body)
        return payload.station
    }

    private companion object {
        const val LIVE_REUSE_MS = 120_000L
    }
}
