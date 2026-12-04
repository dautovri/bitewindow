package com.dautovri.bitecurve

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.dautovri.bitecurve.data.PressureBurst
import com.dautovri.bitecurve.data.PressureLog
import com.dautovri.bitecurve.data.StationReading
import com.dautovri.bitecurve.data.nowSeconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Reads the phone barometer, in the foreground only (see `BiteCurveApp`): the counterpart of
 * the iOS `PressureSampler`. Needs no permission. Used from the main thread.
 */
class PressureSampler(context: Context, private val log: PressureLog) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_PRESSURE)
    private val burst = PressureBurst()
    private var running = false
    private val latest = MutableStateFlow<Double?>(null)

    /** The last ten-reading mean of station pressure, hPa. */
    val latestHPa: StateFlow<Double?> = latest

    /** False on phones without a barometer: nothing about it is shown then. */
    val isAvailable: Boolean get() = sensor != null

    fun start() {
        val barometer = sensor ?: return
        if (running) return
        log.prune()
        running = manager?.registerListener(this, barometer, 1_000_000) == true
    }

    fun stop() {
        if (!running) return
        manager?.unregisterListener(this)
        running = false
        burst.reset()
    }

    override fun onSensorChanged(event: SensorEvent) {
        // Android reports hectopascals.
        val hPa = event.values.firstOrNull()?.toDouble() ?: return
        if (!(hPa > 0)) return
        // The event's own clock, so batched readings keep their spacing.
        val mean = burst.ingest(hPa, event.timestamp / 1e9) ?: return
        latest.value = mean.hPa
        if (mean.store) log.add(StationReading(nowSeconds(), mean.hPa))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
