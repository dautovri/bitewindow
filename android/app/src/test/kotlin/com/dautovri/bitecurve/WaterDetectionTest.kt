package com.dautovri.bitecurve

import com.dautovri.bitecurve.core.WaterType
import com.dautovri.bitecurve.data.SpotWater
import com.dautovri.bitecurve.data.WaterDetection
import com.dautovri.bitecurve.data.WaterDetection.Area
import com.dautovri.bitecurve.data.WaterDetection.Label
import com.dautovri.bitecurve.data.WaterDetection.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterDetectionTest {
    private fun square(from: Double, to: Double) = listOf(Point(from, from), Point(to, from), Point(to, to), Point(from, to), Point(from, from))
    private val lake = listOf(square(0.0, 10.0), square(4.0, 6.0))
    private val at = Point(2.0, 2.0)

    @Test fun islandsAreOutsideTheWater() {
        assertTrue(WaterDetection.contains(lake, at))
        assertFalse(WaterDetection.contains(lake, Point(5.0, 5.0)))
        assertFalse(WaterDetection.contains(lake, Point(11.0, 2.0)))
    }

    @Test fun aLakeIsFreshAndTakesTheNearestNameWrittenOnIt() {
        val labels = listOf(
            Label("Elsewhere", listOf(Point(11.0, 2.0))),
            Label("Far bay", listOf(Point(9.0, 9.0))),
            Label("Long Lake", listOf(Point(3.0, 2.0))),
        )
        assertEquals(SpotWater("Long Lake", WaterType.WARM_FRESHWATER), WaterDetection.detect(at, 12.0, listOf(Area("lake", lake)), labels, emptyList(), true))
    }

    @Test fun theSeaIsSaltAtAnyZoom() {
        assertEquals(SpotWater(null, WaterType.INSHORE_SALT), WaterDetection.detect(at, 3.0, listOf(Area("ocean", lake)), emptyList(), emptyList(), true))
        // A dock is water, but not certainly either kind.
        assertEquals(SpotWater(), WaterDetection.detect(at, 14.0, listOf(Area("dock", lake)), emptyList(), emptyList(), true))
    }

    @Test fun aRiverDrawnAsALineIsFreshWithItsName() {
        assertEquals(SpotWater("Spree", WaterType.WARM_FRESHWATER), WaterDetection.detect(at, 12.0, emptyList(), emptyList(), listOf(null, "Spree"), true))
    }

    @Test fun landIsOnlyClaimedWhenTheMapCanShowIt() {
        fun land(zoom: Double, drawn: Boolean, areas: List<Area> = emptyList()) = WaterDetection.detect(at, zoom, areas, emptyList(), emptyList(), drawn).looksLikeLand
        assertTrue(land(11.0, true))
        assertTrue(land(14.0, true, listOf(Area("swimming_pool", lake))))
        assertFalse("zoomed out", land(9.0, true))
        assertFalse("no tiles", land(14.0, false))
    }
}
