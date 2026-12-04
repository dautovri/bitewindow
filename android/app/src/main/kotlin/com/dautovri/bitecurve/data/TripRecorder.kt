package com.dautovri.bitecurve.data

import com.dautovri.bitecurve.BiteCurveApp
import com.dautovri.bitecurve.alerts.BiteAlerts
import com.dautovri.bitecurve.core.CatchModel
import com.dautovri.bitecurve.core.Forecaster
import com.dautovri.bitecurve.core.ScorePoint
import com.dautovri.bitecurve.core.Scorecard
import com.dautovri.bitecurve.core.SpotContext
import com.dautovri.bitecurve.core.Weights
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The finished trip `TripRecorder.logWindow` would add; null when it must not add one. */
fun StoreData.windowTrip(spotId: String, start: Double, end: Double, catches: Int): Trip? {
    if (end <= start) return null
    val spot = spots.firstOrNull { it.id == spotId } ?: return null
    val overlaps = tripsAt(spot).any { it.startedAt < end && (it.endedAt ?: Double.MAX_VALUE) > start }
    if (overlaps || activeTripAt(spot) != null) return null
    return Trip(
        spotId = spotId, startedAt = start, endedAt = end, catchCount = catches.coerceIn(0, 500),
        expectedCatch = CatchModel.expectedCatch(emptyList(), start, end),
    )
}

/**
 * Port of App/BiteWindow/Services/TripRecorder.swift: ends trips and stores what the forecast
 * said about them. One place for the Log tab's button and anything else that finishes a trip.
 */
object TripRecorder {
    /**
     * Ends the trip at `finish` and stores what the model expected for it, so the trip can train
     * the personal catch rate later; with timed fish, also the forecast-check record and the
     * fit record (sent only under opt-in sharing, see `TripSharing`). Runs in the app's own scope: leaving the screen must not lose it.
     * `keepsForecastRecords = false` stores only the expected catch: for trips whose hours are
     * assumed (logged from a notification), which must not feed the forecast check or a refit.
     * The returned job is done when everything is stored.
     */
    fun end(app: BiteCurveApp, tripId: String, finish: Double = nowSeconds(), keepsForecastRecords: Boolean = true): Job {
        val data = app.store.data.value
        val trip = data.trips.firstOrNull { it.id == tripId } ?: return done()
        val spot = data.spots.firstOrNull { it.id == trip.spotId }
        val start = trip.startedAt
        // Neutral estimate first, so the trip counts even if the app quits now.
        app.store.updateTrip(tripId) { it.copy(expectedCatch = CatchModel.expectedCatch(emptyList(), start, finish), endedAt = finish) }
        // Forgotten for over a day: nothing to score, but the spot is free for alerts again.
        if (finish - start > CatchModel.maxTripHours * 3600) {
            return if (keepsForecastRecords) app.scope.launch { BiteAlerts.reschedule(app) } else done()
        }
        val service = app.forecasts
        val base = spot?.context(service)
        val water = spot?.waterReading(service)
        return app.scope.launch {
            var context = base
            if (base != null && base.water.isSalt) context = base.copy(tide = service.tideStation(base.latitude, base.longitude))
            val points = service.tripPoints(context, start, finish)
            app.store.updateTrip(tripId) { scored(it, context, water, points, start, finish, keepsForecastRecords) }
            // Shared trips go out afterwards when sharing is on.
            app.sharing.sendPending()
            if (keepsForecastRecords) BiteAlerts.reschedule(app)
        }
    }

    /**
     * Logs a finished trip over a bite window from the "How did it go?" notification. Does
     * nothing (null) when the spot is gone or a trip there already covers part of the window.
     * The hours are assumed and the fish untimed, so the trip feeds the personal catch rate
     * only. The trip is saved as finished before this returns; the job adds the expected catch.
     */
    fun logWindow(app: BiteCurveApp, spotId: String, start: Double, end: Double, catches: Int): Job? {
        var logged: Trip? = null
        // Checked and added in one step: two taps cannot log the window twice.
        app.store.update { data ->
            logged = data.windowTrip(spotId, start, end, catches)
            logged?.let { data.copy(trips = data.trips + it) } ?: data
        }
        val trip = logged ?: return null
        return end(app, trip.id, finish = end, keepsForecastRecords = false)
    }

    private fun done(): Job = Job().apply { complete() }

    /** The ended trip with what the forecast curve `points` says about it. Pure. */
    fun scored(
        trip: Trip, context: SpotContext?, water: WaterReading?, points: List<ScorePoint>,
        start: Double, finish: Double, keepsForecastRecords: Boolean = true,
    ): Trip {
        val expected = trip.copy(expectedCatch = CatchModel.expectedCatch(points, start, finish))
        if (!keepsForecastRecords) return expected
        val times = trip.completeCatchTimes ?: return expected
        val record = Scorecard.record(points, start, finish, times) ?: return expected
        // Kept on the phone: the only form in which this trip could ever tune the weights.
        val fit = context?.let { c ->
            Scorecard.slices(points, Weights.prior(c.water, c.species), start, finish, times)?.let { slices ->
                TripFitRecord(
                    water = c.water.raw, species = c.species.raw, waterTempC = water?.tempC, waterSource = water?.source?.wireName,
                    hasBank = c.bankBearingDeg != null, hasTideStation = c.tide != null, slices = slices,
                    model = Forecaster.modelID, planned = trip.planned,
                )
            }
        }
        return expected.copy(bandHours = record.hours, bandCatches = record.catches, forecastIndex = record.meanIndex, fitRecord = fit)
    }
}
