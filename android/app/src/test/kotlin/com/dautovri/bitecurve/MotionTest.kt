package com.dautovri.bitecurve

import com.dautovri.bitecurve.ui.Motion
import com.dautovri.bitecurve.ui.PlayedMotions
import com.dautovri.bitecurve.ui.changedRanges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    @Test
    fun removedAnimationsTurnMotionOff() {
        assertFalse(Motion.allowed(0f, debugOff = false))
        assertFalse(Motion.allowed(1f, debugOff = true))
        assertTrue(Motion.allowed(1f, debugOff = false))
        assertTrue(Motion.allowed(0.5f, debugOff = false))
    }

    @Test
    fun specIsASnapWhenOff() {
        assertTrue(Motion.spec<Float>(Motion.ENTER, on = false) is androidx.compose.animation.core.SnapSpec)
        assertTrue(Motion.spec<Float>(Motion.ENTER, on = true) is androidx.compose.animation.core.TweenSpec)
    }

    @Test
    fun durationsStayShort() {
        listOf(Motion.PRESS, Motion.SELECT, Motion.ROLL, Motion.ENTER, Motion.SWEEP).forEach { assertTrue(it in 150..400) }
    }

    @Test
    fun anEntranceIsRemembered() {
        assertFalse(PlayedMotions.hasPlayed("test:dial"))
        PlayedMotions.markPlayed("test:dial")
        assertTrue(PlayedMotions.hasPlayed("test:dial"))
        assertFalse(PlayedMotions.hasPlayed("test:curve"))
    }

    private fun changed(old: String, new: String): Pair<String, String> {
        val (a, b) = changedRanges(old, new)
        return old.slice(a) to new.slice(b)
    }

    @Test
    fun onlyTheChangedDigitsRoll() {
        assertEquals("3" to "4", changed("Fish caught: 3", "Fish caught: 4"))
        assertEquals("9" to "10", changed("Fish caught: 9", "Fish caught: 10"))
        assertEquals("10" to "9", changed("Fish caught: 10", "Fish caught: 9"))
        assertEquals("0" to "1", changed("Fish caught: 10", "Fish caught: 11"))
        // The number first, or in the middle.
        assertEquals("19" to "20", changed("19 balık", "20 balık"))
        assertEquals("1" to "2", changed("釣果 1匹", "釣果 2匹"))
    }

    @Test
    fun repeatedDigitsKeepRangesInsideBothLabels() {
        // Growing by a repeated digit leaves nothing on one side: the caller then just draws the new label.
        val (old, new) = changedRanges("x 1", "x 11")
        assertTrue(old.isEmpty())
        assertEquals("1", "x 11".slice(new))
    }
}
