package com.dautovri.bitecurve.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dautovri.bitecurve.BiteCurveApp
import com.dautovri.bitecurve.billing.Entitlements
import com.dautovri.bitecurve.data.DayOutlooks
import com.dautovri.bitecurve.data.WidgetSnapshot
import com.dautovri.bitecurve.data.nowSeconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Port of App/BiteWindow/Services/WidgetSnapshotWriter.swift: writes what the widget shows from
 * the saved forecasts and redraws it. Called whenever forecasts are refreshed, the app comes
 * forward or leaves, Pro changes or the list of spots changes.
 */
class Widgets(private val app: BiteCurveApp, private val file: File) {
    /** What to draw, and for which moment. */
    data class State(val snapshot: WidgetSnapshot?, val now: Double)

    private val json = Json { ignoreUnknownKeys = true }
    private val current = MutableStateFlow(State(read(), nowSeconds()))
    /** Observed by a running widget, so it redraws with the newest snapshot. */
    val state: StateFlow<State> = current

    /** One update at a time, so an older snapshot never lands last. */
    private val updating = Mutex()

    private fun read(): WidgetSnapshot? = runCatching { json.decodeFromString<WidgetSnapshot>(file.readText()) }.getOrNull()

    suspend fun update() {
        try {
            withContext(Dispatchers.Default) { updating.withLock { run() } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("BiteCurve", "widget update failed", e)
        }
    }

    private suspend fun run() {
        val now = nowSeconds()
        val inputs = DayOutlooks.inputs(app.store.data.value.spots.sortedBy { it.createdAt }, app.forecasts)
        // Free users see today and tomorrow, as in the app.
        val days = WidgetSnapshot.days(app.entitlements.isPro.value, Entitlements.freeDays)
        val snapshot = WidgetSnapshot.of(inputs, DayOutlooks.compute(inputs, days, now), now)
        if (current.value.snapshot?.spots != snapshot.spots) {
            runCatching {
                val temp = File(file.parentFile, file.name + ".tmp")
                temp.writeText(json.encodeToString(WidgetSnapshot.serializer(), snapshot))
                if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
            }.onFailure { Log.w("BiteCurve", "widget snapshot could not be saved", it) }
        }
        current.value = State(snapshot, now)
        // Asked of Android: Glance learns of a widget just added a moment later than this.
        val placed = AppWidgetManager.getInstance(app)?.getAppWidgetIds(ComponentName(app, BiteForecastWidgetReceiver::class.java))
        if (placed == null || placed.isEmpty()) return
        BiteForecastWidget().updateAll(app)
        snapshot.nextRedraw(now)?.let { scheduleRedraw(app, it, now) }
    }

    /**
     * Android decides when it runs, usually close to the time asked for. One request per moment:
     * asking again changes nothing, and a leftover one only redraws once more.
     */
    private fun scheduleRedraw(context: Context, at: Double, now: Double) {
        val request = OneTimeWorkRequestBuilder<WidgetRedrawWorker>()
            .setInitialDelay((at - now).toLong() + 1, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("widget-redraw-${at.toLong()}", ExistingWorkPolicy.KEEP, request)
    }
}

/** Moves the widget on when a window ends or a day begins; no network of its own. */
class WidgetRedrawWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as BiteCurveApp).widgets.update()
        return Result.success()
    }
}
