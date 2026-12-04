package com.dautovri.bitecurve.data

import android.util.Log
import com.dautovri.bitecurve.core.Barometry
import com.dautovri.bitecurve.core.HourConditions
import com.dautovri.bitecurve.core.PressureSample
import com.dautovri.bitecurve.core.Terms
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Raw station pressure from the phone barometer, time in seconds since 1970. Stays on the device. */
@Serializable
data class StationReading(val time: Double, val hPa: Double)

/**
 * The phone barometer readings of the last three days (`Barometry.sampleRetention`), in their
 * own file: it lives outside Android backup, so they never leave the device.
 */
class PressureLog(private val file: File, private val now: () -> Double = ::nowSeconds) {
    private val serializer = ListSerializer(StationReading.serializer())
    private val state = MutableStateFlow(emptyList<StationReading>())
    val samples: StateFlow<List<StationReading>> = state

    init {
        val saved = runCatching { Json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())
        val kept = recent(saved)
        state.value = kept
        if (kept.size != saved.size) save(kept)
    }

    private fun recent(list: List<StationReading>): List<StationReading> {
        val cutoff = now() - Barometry.sampleRetention
        return list.filter { it.time >= cutoff }
    }

    @Synchronized
    fun add(reading: StationReading) {
        val next = recent(state.value + reading)
        state.value = next
        save(next)
    }

    /** Drops what is older than three days. */
    @Synchronized
    fun prune() {
        val next = recent(state.value)
        if (next.size == state.value.size) return
        state.value = next
        save(next)
    }

    private fun save(list: List<StationReading>) {
        runCatching {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(Json.encodeToString(serializer, list))
            if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
        }.onFailure { Log.i("BiteCurve", "Saving pressure readings failed: ${it.message}") }
    }
}

/**
 * The sampling rule of the iOS `PressureSampler`: the mean of ten readings a second apart, and
 * of those means at most one every ten minutes is kept.
 */
class PressureBurst {
    private val burst = ArrayList<Double>()
    private var lastReading: Double? = null
    private var lastStored: Double? = null

    class Mean(val hPa: Double, val store: Boolean)

    /** One sensor reading at `time` (seconds); a mean when it completed a burst of ten. */
    fun ingest(hPa: Double, time: Double): Mean? {
        // Sensors may deliver faster than asked.
        lastReading?.let { if (time >= it && time - it < minSpacing) return null }
        lastReading = time
        burst.add(hPa)
        if (burst.size < size) return null
        val mean = burst.average()
        burst.clear()
        val store = lastStored.let { it == null || time - it >= storeInterval }
        if (store) lastStored = time
        return Mean(mean, store)
    }

    /** Sampling stopped: readings from before a pause are not averaged with later ones. */
    fun reset() {
        burst.clear()
        lastReading = null
    }

    private companion object {
        const val size = 10
        const val minSpacing = 0.9
        const val storeInterval = 600.0
    }
}

/**
 * The pressure trace to score with while a trip that began at `tripStart` is running at a spot:
 * phone readings since then stand in for the forecast. That is the only time the phone is known
 * to be at the spot. Null without a running trip, or when the readings are unusable.
 */
fun livePressureSeries(hours: List<HourConditions>, readings: List<StationReading>, tripStart: Double?): Terms.PressureSeries? {
    if (tripStart == null) return null
    val device = readings.filter { it.time >= tripStart }.map { PressureSample(it.time, it.hPa) }
    val base = hours.map { PressureSample(it.time, it.pressureHPa) }
    val fused = Barometry.fuse(base, device)
    // `fuse` hands back the forecast untouched when the readings are unusable.
    val forecastTimes = base.mapTo(HashSet()) { it.time }
    return if (fused.any { it.time !in forecastTimes }) Terms.PressureSeries(fused) else null
}
