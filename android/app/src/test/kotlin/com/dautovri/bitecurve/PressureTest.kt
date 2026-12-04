package com.dautovri.bitecurve

import com.dautovri.bitecurve.core.HourConditions
import com.dautovri.bitecurve.data.PressureBurst
import com.dautovri.bitecurve.data.PressureLog
import com.dautovri.bitecurve.data.StationReading
import com.dautovri.bitecurve.data.livePressureSeries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PressureTest {
    @get:Rule val folder = TemporaryFolder()

    private val start = 1_780_000_000.0

    @Test fun tenReadingsMakeAMeanAndOneIsKeptEveryTenMinutes() {
        val burst = PressureBurst()
        fun ten(from: Double) = (0 until 10).map { burst.ingest(1000.0 + it, from + it) }
        val first = ten(0.0)
        assertTrue(first.dropLast(1).all { it == null })
        assertEquals(1004.5, first.last()!!.hPa, 1e-9)
        assertTrue(first.last()!!.store)
        assertEquals(false, ten(10.0).last()!!.store)
        assertEquals(true, ten(620.0).last()!!.store)
    }

    @Test fun fastSensorsAreThinnedAndAPauseStartsOver() {
        val burst = PressureBurst()
        // Five a second for five seconds: only one a second counts.
        assertTrue((0 until 25).all { burst.ingest(1000.0, it * 0.2) == null })
        burst.reset()
        assertTrue((0 until 9).all { burst.ingest(900.0, 100.0 + it) == null })
        assertEquals(900.0, burst.ingest(900.0, 109.0)!!.hPa, 1e-9)
    }

    @Test fun readingsAreKeptForThreeDays() {
        var now = start
        val file = folder.newFile().apply { delete() }
        val log = PressureLog(file) { now }
        log.add(StationReading(now - 73 * 3600, 990.0))
        log.add(StationReading(now - 3600, 1001.0))
        assertEquals(listOf(1001.0), log.samples.value.map { it.hPa })
        assertEquals(log.samples.value, PressureLog(file) { now }.samples.value)
        now += 72 * 3600
        assertTrue(PressureLog(file) { now }.samples.value.isEmpty())
        log.prune()
        assertTrue(log.samples.value.isEmpty())
    }

    private val hours = (-5..5).map { HourConditions(start + it * 3600, 1012.0, 0.5, 8.0, 200.0, 16.0) }
    private fun readings(from: Double) = (0..6).map { StationReading(from + it * 600 + 60, 975.0 - it * 0.2) }

    @Test fun phoneReadingsStandInOnlyDuringATrip() {
        val readings = readings(start)
        val series = livePressureSeries(hours, readings, start)
        assertNotNull(series)
        // The station offset is taken out: the level stays the forecast's, the fall is the phone's.
        assertEquals(1012.0, series!!.value(start + 3 * 600 + 60)!!, 0.01)
        assertTrue(series.value(start + 60)!! > series.value(start + 3660)!!)
        assertNull(livePressureSeries(hours, readings, null))
        // Readings from before the trip do not count.
        assertNull(livePressureSeries(hours, readings, start + 3600))
        assertNull(livePressureSeries(hours, readings.take(2), start))
        assertNull(livePressureSeries(emptyList(), readings, start))
    }
}
