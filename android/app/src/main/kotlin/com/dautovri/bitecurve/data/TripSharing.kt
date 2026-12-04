package com.dautovri.bitecurve.data

import android.util.Log
import com.dautovri.bitecurve.core.CatchModel
import com.dautovri.bitecurve.core.FactorSlice
import com.dautovri.bitecurve.core.Geohash
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom
import java.time.Instant

/** What opt-in sharing keeps on the phone (see `Prefs`). */
interface SharingSettings {
    val sharingEnabled: StateFlow<Boolean>
    fun setSharingEnabled(value: Boolean)

    /** The random id trips are sent under; null until the first trip is sent. */
    var sharingAngler: String?
}

/**
 * Exactly what leaves the phone for one trip, the fields of the iOS `TripSharing.Payload`.
 * Fields without a value are left out.
 */
@Serializable
data class TripPayload(
    val v: Int = 2,
    val angler: String,
    val gh: String,
    val month: Int,
    val water: String,
    val species: String,
    val waterTempC: Double? = null,
    val waterSource: String? = null,
    val hasBank: Boolean,
    val hasTideStation: Boolean,
    val burst: Boolean,
    val slices: List<FactorSlice>,
    /** The scoring model the slices came from; records made without one used "prior-1". */
    val model: String,
    /** Whether the angler chose the time because of the forecast; left out when not answered. */
    val planned: Boolean? = null,
)

/**
 * Port of App/BiteWindow/Services/TripSharing.swift: opt-in sharing of finished trips, so the
 * factor weights can one day be fitted to real catches. Off unless the angler switches it on
 * in Settings.
 *
 * What leaves the phone for each trip: a random id made here, the area as a geohash-5 cell
 * (about 5 km), the month, water type, fish, the water temperature used and its source, and
 * hour by hour the fish caught and each factor's score. Never the spot's name or position,
 * the date or time, notes, or anything about the person.
 *
 * Call from the main thread (the app's scope): the one-at-a-time guards rely on it.
 */
class TripSharing(
    private val store: Store,
    private val settings: SharingSettings,
    /** POSTs `body` to the worker; the HTTP status, or null when it could not be reached. */
    private val post: suspend (path: String, body: String) -> Int?,
) {
    private var sending = false
    private var again = false
    private val deletion = MutableStateFlow(false)
    /** A deletion is on its way to the server. */
    val deleting: StateFlow<Boolean> = deletion
    private val failure = MutableStateFlow(false)
    /** The last deletion could not reach the server; cleared by `dismissFailure`. */
    val deleteFailed: StateFlow<Boolean> = failure

    fun dismissFailure() { failure.value = false }

    /** The random id trips are sent under; made on first use, replaced by `deleteShared`. */
    private fun angler(): String = settings.sharingAngler
        ?: "%016x".format(java.util.Locale.ROOT, SecureRandom().nextLong()).also { settings.sharingAngler = it }

    /**
     * Sends every finished trip that has a forecast record and has not been sent yet. Does
     * nothing while sharing is off. A trip that fails stays unsent and goes next time.
     */
    suspend fun sendPending() {
        if (!settings.sharingEnabled.value || deletion.value) return
        // A trip that ended while a round is under way goes in another round right after it.
        if (sending) { again = true; return }
        sending = true
        try {
            do { again = false } while (sendRound() && again)
        } finally {
            sending = false
        }
    }

    /** One pass over the log; false when it had to stop early. */
    private suspend fun sendRound(): Boolean {
        val data = store.data.value
        for (trip in data.trips) {
            if (trip.sharedAt != null || trip.isActive) continue
            val fit = trip.fitRecord ?: continue
            val spot = data.spots.firstOrNull { it.id == trip.spotId } ?: continue
            // Checked before every request: the switch may have gone off in the meantime.
            if (!settings.sharingEnabled.value) return false
            val month = Instant.ofEpochMilli((trip.startedAt * 1000).toLong()).atZone(spot.zone).monthValue
            val unsigned = payload(fit, "", spot.latitude, spot.longitude, month, trip.completeCatchTimes ?: emptyList()) ?: continue
            // The id is made only when something is about to leave: one that exists offers deletion.
            val payload = unsigned.copy(angler = angler())
            // The answer is stored even if the switch went off while it was on its way: the
            // server has the trip then, and it must stay deletable and not be sent twice.
            when (val status = post("trip", encode(payload))) {
                204 -> store.updateTrip(trip.id) { it.copy(sharedAt = nowSeconds()) }
                // Refused for good: do not send it again on every launch.
                400 -> store.updateTrip(trip.id) { it.copy(sharedAt = REFUSED) }
                // 429, 502, 503, no signal: later.
                else -> {
                    Log.i("BiteCurve", "trip not sent, status ${status ?: -1}")
                    return false
                }
            }
        }
        return true
    }

    /**
     * Asks the server to delete everything sent from this phone, then switches sharing off and
     * forgets the id. False when the server could not be reached; nothing changes then.
     */
    suspend fun deleteShared(): Boolean {
        if (deletion.value) return false
        deletion.value = true
        failure.value = false
        // Sharing goes off first and any upload in the air is waited out, so nothing can
        // arrive at the server after the delete under an id this phone has forgotten.
        val wasEnabled = settings.sharingEnabled.value
        var deleted = false
        try {
            settings.setSharingEnabled(false)
            var waits = 0
            while (sending && waits++ < 300) delay(100)
            val id = settings.sharingAngler
            if (id != null) {
                if (sending || post("trip/delete", buildJsonObject { put("angler", id) }.toString()) != 204) return false
            }
            settings.sharingAngler = null
            store.update { data -> data.copy(trips = data.trips.map { if (it.sharedAt != null) it.copy(sharedAt = null) else it }) }
            deleted = true
            return true
        } finally {
            if (!deleted) {
                settings.setSharingEnabled(wasEnabled)
                failure.value = true
            }
            deletion.value = false
        }
    }

    companion object {
        /** `sharedAt` of a trip the server refused: not sent again, and not counted as shared. */
        const val REFUSED = 0.0

        private val json = Json { encodeDefaults = true; explicitNulls = false }

        fun encode(payload: TripPayload): String = json.encodeToString(payload)

        /**
         * What would be sent for a trip, or null when it has nothing usable: shorter than a
         * quarter of an hour, longer than a day, or without hourly slices.
         */
        fun payload(
            fit: TripFitRecord, angler: String, latitude: Double, longitude: Double, month: Int, catchTimes: List<Double>,
        ): TripPayload? {
            val hours = fit.slices.sumOf { it.hours }
            if (fit.slices.isEmpty() || fit.slices.size > 24 || hours < 0.25 || hours > CatchModel.maxTripHours) return null
            // Several fish all logged within two minutes were probably entered at the end.
            val sorted = catchTimes.sorted()
            val burst = sorted.size >= 2 && sorted.last() - sorted.first() <= 120
            val hasWater = fit.waterTempC != null && fit.waterSource != null
            return TripPayload(
                angler = angler, gh = Geohash.encode(latitude, longitude, 5), month = month, water = fit.water, species = fit.species,
                waterTempC = if (hasWater) fit.waterTempC else null, waterSource = if (hasWater) fit.waterSource else null,
                hasBank = fit.hasBank, hasTideStation = fit.hasTideStation, burst = burst, slices = fit.slices,
                model = fit.model ?: "prior-1", planned = fit.planned,
            )
        }

        /** Trips the server holds from this phone. */
        fun sharedCount(trips: List<Trip>): Int = trips.count { (it.sharedAt ?: REFUSED) > REFUSED }
    }
}
