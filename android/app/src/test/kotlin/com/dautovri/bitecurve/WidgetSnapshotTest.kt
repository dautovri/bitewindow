package com.dautovri.bitecurve

import com.dautovri.bitecurve.core.BiteWindow
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.core.SpotContext
import com.dautovri.bitecurve.core.WaterType
import com.dautovri.bitecurve.data.DayOutlook
import com.dautovri.bitecurve.data.DayOutlooks
import com.dautovri.bitecurve.data.SpotSummaryInput
import com.dautovri.bitecurve.data.WidgetSnapshot
import com.dautovri.bitecurve.data.startOfDay
import com.dautovri.bitecurve.widget.rows
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class WidgetSnapshotTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val noon = Instant.parse("2026-06-10T10:00:00Z").epochSecond.toDouble()
    private val today = startOfDay(noon, zone)
    private val tomorrow = startOfDay(noon, zone, 1)

    private fun day(date: Double, index: Double, hour: Int) = WidgetSnapshot.Day(date, index, date + hour * 3600, date + (hour + 2) * 3600)
    private fun spot(name: String, vararg days: WidgetSnapshot.Day) = WidgetSnapshot.Spot(name, name, zone.id, days.toList())

    private val snapshot = WidgetSnapshot(
        noon,
        listOf(
            spot("low", day(today, 40.0, 16), day(tomorrow, 90.0, 5)),
            spot("over", day(today, 99.0, 5), day(tomorrow, 95.0, 5)),
            spot("high", day(today, 70.0, 18)),
            spot("none", WidgetSnapshot.Day(today)),
        ),
    )

    @Test fun todaysWindowsComeBeforeLaterDaysThenByIndex() {
        val picks = snapshot.picks(noon)
        assertEquals(listOf("high", "low", "over"), picks.map { it.spot.name })
        assertEquals(listOf(false, false, true), picks.map { it.isLater })
    }

    @Test fun aPickMovesOnWhenItsWindowEnds() {
        val after = today + 18 * 3600 + 1
        assertEquals(90.0, snapshot.pick(snapshot.spots[0], after)!!.index, 0.0)
        // Running windows still count.
        assertEquals(40.0, snapshot.pick(snapshot.spots[0], today + 17 * 3600)!!.index, 0.0)
        // Yesterday's data is not shown, and a spot out of days has nothing.
        assertNull(snapshot.pick(snapshot.spots[2], tomorrow + 60))
    }

    @Test fun redrawsAtWindowEndsAndMidnights() {
        // The next thing after noon: the end of the 16:00 to 18:00 window.
        assertEquals(today + 18 * 3600 + 1, snapshot.nextRedraw(noon)!!, 0.0)
        assertEquals(tomorrow, snapshot.nextRedraw(today + 23 * 3600)!!, 0.0)
        assertNull(snapshot.nextRedraw(tomorrow + 86_400))
    }

    @Test fun freeUsersGetTodayAndTomorrow() {
        assertEquals(2, WidgetSnapshot.days(isPro = false, freeDays = 2))
        assertEquals(7, WidgetSnapshot.days(isPro = true, freeDays = 2))
        val input = SpotSummaryInput("a", "A", SpotContext(52.5, 13.4, WaterType.WARM_FRESHWATER, Species.NORTHERN_PIKE), zone, emptyList())
        val made = WidgetSnapshot.of(listOf(input), mapOf("a" to DayOutlooks.compute(input.context, input.hours, zone, 2, noon)), noon)
        assertEquals(listOf(today, tomorrow), made.spots.single().days.map { it.date })
    }

    @Test fun itSurvivesTheFile() {
        val made = WidgetSnapshot.of(
            listOf(SpotSummaryInput("a", "A", SpotContext(52.5, 13.4, WaterType.WARM_FRESHWATER, Species.NORTHERN_PIKE), zone, emptyList())),
            mapOf("a" to listOf(DayOutlook(today, BiteWindow(today + 3600, today + 7200, 61.0)), DayOutlook(tomorrow, null))), noon,
        )
        assertEquals(made, Json.decodeFromString(WidgetSnapshot.serializer(), Json.encodeToString(WidgetSnapshot.serializer(), made)))
    }

    @Test fun upToThreeSpotsFit() {
        assertEquals(listOf(1, 2, 3, 3), listOf(110.dp, 130.dp, 170.dp, 400.dp).map(::rows))
    }
}
