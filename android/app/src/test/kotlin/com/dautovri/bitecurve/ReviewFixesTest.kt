package com.dautovri.bitecurve

import com.dautovri.bitecurve.alerts.BiteAlerts
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.data.Store
import com.dautovri.bitecurve.ui.isNight
import com.dautovri.bitecurve.ui.nights
import com.dautovri.bitecurve.ui.parseNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class ReviewFixesTest {
    @get:Rule val folder = TemporaryFolder()

    private val spot = Spot(id = "s", name = "Bay", latitude = 52.5, longitude = 13.4, timeZoneId = "Europe/Berlin")

    @Test fun numbersInAnyScript() {
        assertEquals(12.5, parseNumber("12.5")!!, 0.0)
        assertEquals(12.5, parseNumber(" 12,5 ")!!, 0.0)
        assertEquals(12.5, parseNumber("١٢٫٥")!!, 0.0)
        assertEquals(12.5, parseNumber("१२.५")!!, 0.0)
        assertEquals(12.5, parseNumber("১২.৫")!!, 0.0)
        assertEquals(-1.0, parseNumber("\u200e−1")!!, 0.0)
        assertNull(parseNumber(""))
        assertNull(parseNumber("1.2.3"))
        assertNull(parseNumber("abc"))
    }

    /** No room or no access: the change stays in memory, is reported, and the next one is written again. */
    @Test fun aFailedWriteIsReportedAndLosesNothing() {
        val dir = folder.newFolder()
        val file = dir.resolve("gone/store.json")
        var failed = 0
        val store = Store(file) { failed += 1 }
        store.addSpot(spot)
        store.addSpot(spot.copy(id = "u"))
        assertEquals("said once, not per change", 1, failed)
        store.deleteSpot("u")
        assertEquals(listOf("s"), store.data.value.spots.map { it.id })
        file.parentFile!!.mkdirs()
        store.addSpot(spot.copy(id = "t"))
        assertEquals(1, failed)
        assertEquals(listOf("s", "t"), Store(file).data.value.spots.map { it.id })
    }

    @Test fun everyUnreadableStoreIsKept() {
        val file = folder.newFolder().resolve("store.json")
        for (text in listOf("{first", "{second")) {
            file.writeText(text)
            assertTrue(Store(file).data.value.spots.isEmpty())
        }
        val kept = file.parentFile!!.listFiles()!!.filter { it.name.startsWith("store.bad") }.map { it.readText() }
        assertEquals(setOf("{first", "{second"), kept.toSet())
    }

    @Test fun alertsAboutToGoOffSurviveARefresh() {
        val now = 1_780_000_000.0
        fun alert(id: String, at: Double, spot: String = "s") = BiteAlerts.Alert(id, at, "t", "b", spotId = spot)
        val pending = listOf(
            alert("soon.s.1", now + 120), alert("soon.s.2", now - 600), alert("eve.x", now + 60),
            alert("soon.s.3", now + 3600), alert("soon.s.4", now - 7200), alert("soon.gone.5", now + 60, "gone"), alert("eve.y", now + 60, "gone"),
            BiteAlerts.Alert("after.s.6", now + 60, "t", "b", BiteAlerts.Window("s", now - 9000, now - 840)),
        )
        assertEquals(listOf("soon.s.1", "soon.s.2", "eve.x"), BiteAlerts.keptDue(pending, setOf("s"), now).map { it.id })
    }

    private fun at(text: String) = Instant.parse(text).epochSecond.toDouble()

    @Test fun nightFollowsTheSun() {
        // Berlin in June: dark at midnight, light at noon, one evening and one morning in the day.
        assertTrue(isNight(at("2026-06-20T23:00:00Z"), 52.5, 13.4))
        assertFalse(isNight(at("2026-06-20T11:00:00Z"), 52.5, 13.4))
        assertEquals(2, nights(at("2026-06-19T22:00:00Z")..at("2026-06-20T22:00:00Z"), 52.5, 13.4).size)
        // Tromsø: no night in June, nothing but night in December.
        val june = at("2026-06-19T22:00:00Z"); val december = at("2026-12-20T23:00:00Z")
        assertTrue(nights(june..june + 86400, 69.65, 18.96).isEmpty())
        assertEquals(listOf(december..december + 86400), nights(december..december + 86400, 69.65, 18.96))
        // Oulu in June: the sun sets after midnight, so the evening is still light.
        assertFalse(isNight(at("2026-06-20T20:00:00Z"), 65.01, 25.47))
    }
}
