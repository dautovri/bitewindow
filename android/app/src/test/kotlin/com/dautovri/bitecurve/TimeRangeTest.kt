package com.dautovri.bitecurve

import com.dautovri.bitecurve.ui.unbrokenTimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TimeRangeTest {
    @Test fun theRangeHasNoPlaceToBreak() {
        val range = unbrokenTimeRange("7:15 AM", "9:15 AM")
        assertFalse(' ' in range)
        assertEquals("7:15 AM –⁠ 9:15 AM", range)
    }

    @Test fun chineseTimesStayWhole() {
        assertEquals("下\u2060午\u20604:15\u00A0–\u2060\u00A0下\u2060午\u20606:15", unbrokenTimeRange("下午4:15", "下午6:15"))
    }
}
