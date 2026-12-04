package com.dautovri.bitecurve

import com.dautovri.bitecurve.ui.AgoUnit
import com.dautovri.bitecurve.ui.ago
import org.junit.Assert.assertEquals
import org.junit.Test

class AgoTest {
    @Test fun theLargestFullUnitIsCounted() {
        assertEquals(0L to AgoUnit.MINUTES, ago(-5.0))
        assertEquals(59L to AgoUnit.MINUTES, ago(3599.0))
        assertEquals(1L to AgoUnit.HOURS, ago(3600.0))
        assertEquals(23L to AgoUnit.HOURS, ago(86_399.0))
        assertEquals(10L to AgoUnit.DAYS, ago(10.5 * 86_400))
    }
}
