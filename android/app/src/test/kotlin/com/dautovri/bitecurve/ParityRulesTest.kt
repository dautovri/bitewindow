package com.dautovri.bitecurve

import com.dautovri.bitecurve.core.HourConditions
import com.dautovri.bitecurve.data.Forecast
import com.dautovri.bitecurve.data.isPlannerCellLocked
import com.dautovri.bitecurve.data.startOfDay
import com.dautovri.bitecurve.ui.BiteBand
import com.dautovri.bitecurve.ui.statusForecast
import com.dautovri.bitecurve.ui.tideNoteRes
import com.dautovri.bitecurve.ui.weatherStatusRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Rules the Android app shares with iOS. */
class ParityRulesTest {
    @Test fun bandsGoByTheNumberShown() {
        assertEquals(BiteBand.STRONG, BiteBand.of(64.5))
        assertEquals(BiteBand.ABOVE, BiteBand.of(64.49))
        assertEquals(BiteBand.ABOVE, BiteBand.of(49.6))
        assertEquals(BiteBand.BELOW, BiteBand.of(49.4))
        assertEquals(BiteBand.BELOW, BiteBand.of(34.5))
        assertEquals(BiteBand.SLOW, BiteBand.of(34.4))
    }

    @Test fun freePlannerLocksByTheSpotsOwnDate() {
        val now = Instant.parse("2026-06-10T08:00:00Z").epochSecond.toDouble()
        val zone = ZoneId.of("Pacific/Honolulu") // still 9 June there
        fun day(offset: Long) = startOfDay(now, zone, offset)
        fun locked(column: Int, offset: Long, isPro: Boolean = false) = isPlannerCellLocked(column, day(offset), zone, isPro, 2, now)
        assertFalse(locked(0, 0))
        assertFalse(locked(0, 1))
        // The spot's day after tomorrow under the phone's tomorrow.
        assertTrue(locked(1, 2))
        assertTrue(locked(2, 1))
        assertFalse(locked(1, 2, isPro = true))
        assertFalse(isPlannerCellLocked(1, null, zone, false, 2, now))
        assertTrue(isPlannerCellLocked(2, null, zone, false, 2, now))
    }

    private fun forecast(failure: Forecast.Failure?, saved: Boolean = true) = Forecast(
        if (saved) listOf(HourConditions(0.0, 1010.0, 0.5, 10.0, null, 15.0)) else emptyList(),
        if (saved) Forecast.Source.CACHED else Forecast.Source.NONE, if (saved) 0.0 else null, failure,
    )

    @Test fun aSavedCopyThatReachesNoShownDayIsNoWeather() {
        val old = forecast(Forecast.Failure.UNREACHABLE)
        assertEquals(R.string.no_weather_data_sun_moon_and_tide_only, weatherStatusRes(statusForecast(old, weatherless = true)))
        assertEquals(R.string.offline_forecast_saved_x, weatherStatusRes(statusForecast(old, weatherless = false)))
    }

    @Test fun aBusyServiceSaysSo() {
        assertEquals(R.string.weather_service_busy_forecast_saved_x, weatherStatusRes(forecast(Forecast.Failure.UNAVAILABLE)))
        assertEquals(R.string.weather_service_busy_no_saved_forecast_sun_moon, weatherStatusRes(forecast(Forecast.Failure.UNAVAILABLE, saved = false)))
        assertEquals(R.string.offline_forecast_saved_x, weatherStatusRes(forecast(Forecast.Failure.UNREACHABLE)))
        assertEquals(R.string.no_weather_data_sun_moon_and_tide_only, weatherStatusRes(forecast(Forecast.Failure.UNREACHABLE, saved = false)))
        assertEquals(R.string.forecast_saved_x, weatherStatusRes(forecast(null)))
        assertNull(weatherStatusRes(Forecast(emptyList(), Forecast.Source.LIVE)))
    }

    @Test fun noaaIsNamedOnlyWithAStation() {
        val noaa = R.string.tide_predictions_from_noaa_harmonic_constants_no
        assertEquals(noaa, tideNoteRes(hasStation = true, loaded = true, answered = true))
        assertEquals(R.string.loading, tideNoteRes(hasStation = false, loaded = false, answered = false))
        assertEquals(R.string.no_tide_station_found_near_this_spot_the_score_e, tideNoteRes(hasStation = false, loaded = true, answered = true))
        assertEquals(R.string.no_tide_data_here_moon_estimate, tideNoteRes(hasStation = false, loaded = true, answered = false))
    }
}
