package com.dautovri.bitecurve

import com.dautovri.bitecurve.ui.TileStyle
import com.dautovri.bitecurve.ui.tileStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class ScoreCueTest {
    @Test fun eachStepHasItsOwnOutlineByTheNumberShown() {
        assertEquals(listOf(TileStyle.SOLID, TileStyle.OUTLINED, TileStyle.DASHED, TileStyle.FLAT), listOf(64.5, 49.5, 34.5, 34.4).map(::tileStyle))
    }
}
