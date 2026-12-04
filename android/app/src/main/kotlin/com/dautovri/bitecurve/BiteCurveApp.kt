package com.dautovri.bitecurve

import android.app.Application
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.dautovri.bitecurve.alerts.BiteAlerts
import com.dautovri.bitecurve.billing.Entitlements
import com.dautovri.bitecurve.data.ForecastService
import com.dautovri.bitecurve.data.Prefs
import com.dautovri.bitecurve.data.Store
import com.dautovri.bitecurve.data.TripSharing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.dautovri.bitecurve.data.PressureLog
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

class BiteCurveApp : Application() {
    lateinit var store: Store
    lateinit var forecasts: ForecastService
    lateinit var prefs: Prefs
    lateinit var entitlements: Entitlements
    lateinit var sharing: TripSharing
    lateinit var pressureLog: PressureLog
    lateinit var pressureSampler: PressureSampler

    /** Work that must outlive the screen that started it (downloads, ending a trip). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Debug builds only: another host for the worker, set by the launch extra `BCAPIBase`
     * (failure drills). Lives for this process only.
     */
    @Volatile var apiBaseOverride: String? = null

    override fun onCreate() {
        super.onCreate()
        store = Store.open(this)
        prefs = Prefs(this)
        forecasts = ForecastService(File(filesDir, "forecasts"), baseUrl = { apiBaseOverride ?: BuildConfig.API_BASE })
        entitlements = Entitlements(this, scope)
        sharing = TripSharing(store, prefs) { path, body -> forecasts.post(path, body) }
        // Outside Android backup: barometer readings stay on this device.
        pressureLog = PressureLog(File(noBackupFilesDir, "pressure.json"))
        pressureSampler = PressureSampler(this, pressureLog)
        sampleWhileInFront()
        BiteAlerts.createChannel(this)
        // Pro bought, restored or lapsed: the alerts cover a week or two days accordingly.
        scope.launch { entitlements.isPro.drop(1).collect { BiteAlerts.reschedule(this@BiteCurveApp) } }
        scheduleBackgroundRefresh()
    }

    /** The barometer is read only while the app is open and the switch is on. */
    private fun sampleWhileInFront() {
        scope.launch {
            combine(prefs.livePressure, ProcessLifecycleOwner.get().lifecycle.currentStateFlow) { on, state ->
                on && state.isAtLeast(Lifecycle.State.STARTED)
            }.distinctUntilChanged().collect { if (it) pressureSampler.start() else pressureSampler.stop() }
        }
    }

    /** Places to keep available offline: every saved spot. */
    fun places(): List<ForecastService.Place> =
        store.data.value.spots.map { ForecastService.Place(it.latitude, it.longitude, it.isSalt) }

    /** Downloads forecasts for all spots; alerts follow the newest forecast the phone has. */
    suspend fun refresh(): Pair<Int, Int> {
        val all = places()
        val saved = forecasts.prefetch(all)
        BiteAlerts.reschedule(this)
        return saved to all.size
    }

    /**
     * Asks Android for a refresh about every six hours while there is a connection. Android
     * decides when it runs; opening the app with signal is the reliable path.
     */
    private fun scheduleBackgroundRefresh() {
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("refresh", ExistingPeriodicWorkPolicy.KEEP, request)
    }
}
