package com.dautovri.bitecurve.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The app's few switches, kept in SharedPreferences and observable from Compose. */
class Prefs(context: Context) : SharingSettings {
    private val store: SharedPreferences = context.getSharedPreferences("bitecurve", Context.MODE_PRIVATE)

    private val onboarded = MutableStateFlow(store.getBoolean("didOnboard", false))
    private val alerts = MutableStateFlow(store.getBoolean("biteAlertsEnabled", false))
    private val threshold = MutableStateFlow(store.getFloat("biteAlertThreshold", 65f).toDouble())

    /** Set once the welcome screen was answered (or was never needed). */
    val didOnboard: StateFlow<Boolean> = onboarded
    val alertsEnabled: StateFlow<Boolean> = alerts
    /** Alerts are given for windows at or above this index: 50 or 65. */
    val alertThreshold: StateFlow<Double> = threshold

    fun setDidOnboard(value: Boolean) {
        store.edit().putBoolean("didOnboard", value).apply()
        onboarded.value = value
    }

    fun setAlertsEnabled(value: Boolean) {
        store.edit().putBoolean("biteAlertsEnabled", value).apply()
        alerts.value = value
    }

    fun setAlertThreshold(value: Double) {
        store.edit().putFloat("biteAlertThreshold", value.toFloat()).apply()
        threshold.value = value
    }

    private val sharing = MutableStateFlow(store.getBoolean("tripSharingEnabled", false))

    /** "Share my catches": off until the angler switches it on. */
    override val sharingEnabled: StateFlow<Boolean> = sharing

    override fun setSharingEnabled(value: Boolean) {
        store.edit().putBoolean("tripSharingEnabled", value).apply()
        sharing.value = value
    }

    override var sharingAngler: String?
        get() = store.getString("tripSharingAngler", null)
        set(value) = store.edit().putString("tripSharingAngler", value).apply()

    private val pressure = MutableStateFlow(store.getBoolean("livePressure", false))

    /** "Live pressure from my phone": off until switched on. */
    val livePressure: StateFlow<Boolean> = pressure

    fun setLivePressure(value: Boolean) {
        store.edit().putBoolean("livePressure", value).apply()
        pressure.value = value
    }

    /** The alarms laid out for bite alerts, as JSON (see `BiteAlerts`). */
    var scheduledAlerts: String
        get() = store.getString("scheduledAlerts", null) ?: "[]"
        set(value) = store.edit().putString("scheduledAlerts", value).apply()

    /** The version and time of the last rating request (see `ReviewPrompt`). */
    val reviewLastVersion: String? get() = store.getString("reviewLastVersion", null)
    val reviewLastPromptAt: Double get() = store.getLong("reviewLastPromptAt", 0).toDouble()

    fun recordReviewPrompt(version: String, at: Double) =
        store.edit().putString("reviewLastVersion", version).putLong("reviewLastPromptAt", at.toLong()).apply()

    /** Set by the welcome screen: offer the Pro trial once, after the first spot has a forecast. */
    var offerTrialAfterFirstSpot: Boolean
        get() = store.getBoolean("offerTrialAfterFirstSpot", false)
        set(value) = store.edit().putBoolean("offerTrialAfterFirstSpot", value).apply()

    /** The card on the Forecast tab that offers bite alerts was answered, either way. */
    var alertsPromptAnswered: Boolean
        get() = store.getBoolean("alertsPromptAnswered", false)
        set(value) = store.edit().putBoolean("alertsPromptAnswered", value).apply()

    /** The Pro card in the trip log was put away. */
    var logProCardDismissed: Boolean
        get() = store.getBoolean("logProCardDismissed", false)
        set(value) = store.edit().putBoolean("logProCardDismissed", value).apply()

    /** Where the map was left: latitude, longitude, zoom; null before it was ever moved. */
    var mapCamera: List<Double>?
        get() = store.getString("mapCamera", null)?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 3 }
        set(value) = store.edit().putString("mapCamera", value?.joinToString(",")).apply()

    private val graphFolded = MutableStateFlow(store.getBoolean("mapGraphFolded", false))

    /** Only the days stay under the map, for more room. */
    val mapGraphFolded: StateFlow<Boolean> = graphFolded

    fun setMapGraphFolded(value: Boolean) {
        store.edit().putBoolean("mapGraphFolded", value).apply()
        graphFolded.value = value
    }

    /** Times the app was opened (this phone only); the Houby card waits for the 20th. */
    val launchCount: Int get() = store.getInt("launchCount", 0)

    fun recordLaunch() = store.edit().putInt("launchCount", launchCount + 1).apply()

    private val houbyDone = MutableStateFlow(store.getBoolean("houbyPromoDone", false))

    /** The one-time Houby card was tapped or dismissed, or the Settings card was tapped. */
    val houbyPromoDone: StateFlow<Boolean> = houbyDone

    fun setHoubyPromoDone() {
        store.edit().putBoolean("houbyPromoDone", true).apply()
        houbyDone.value = true
    }

    /** Request codes of the alarms laid out last time, so they can be cancelled. */
    var pendingAlertCount: Int
        get() = store.getInt("pendingAlertCount", 0)
        set(value) = store.edit().putInt("pendingAlertCount", value).apply()
}
