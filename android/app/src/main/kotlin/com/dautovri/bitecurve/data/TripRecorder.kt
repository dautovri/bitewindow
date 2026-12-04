package com.dautovri.bitecurve.data

import com.dautovri.bitecurve.BiteCurveApp
import com.dautovri.bitecurve.core.CatchModel
import com.dautovri.bitecurve.core.Forecaster
import com.dautovri.bitecurve.core.ScorePoint
import com.dautovri.bitecurve.core.Scorecard
import com.dautovri.bitecurve.core.SpotContext
import com.dautovri.bitecurve.core.Weights
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Port of App/BiteWindow/Services/TripRecorder.swift: ends trips and stores what the forecast
 * said about them. One place for the Log tab's button and anything else that finishes a trip.
 */
object TripRecorder {
    /**
     * Ends the trip at `finish` and stores what the model expected for it, so the trip can train
     * the personal catch rate later; with timed fish, also the forecast-check record and the
     * on-device fit record. Runs in the app's own scope: leaving the screen must not lose it.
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
        if (finish - start > CatchModel.maxTripHours * 3600) return done()
        val service = app.forecasts
        val base = spot?.context(service)
        val water = spot?.waterReading(service)
        return app.scope.launch {
            var context = base
            if (base != null && base.water.isSalt) context = base.copy(tide = service.tideStation(base.latitude, base.longitude))
            val points = service.tripPoints(context, start, finish)
            app.store.updateTrip(tripId) { scored(it, context, water, points, start, finish, keepsForecastRecords) }
        }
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
