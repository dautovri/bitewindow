package com.dautovri.bitecurve

import com.dautovri.bitecurve.ui.TrialOffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrialOfferTest {
    @Test fun onlyAfterTheFirstSpotAndNeverToPro() {
        assertTrue(TrialOffer.applies(flagged = true, spots = 1, isPro = false))
        assertFalse(TrialOffer.applies(flagged = false, spots = 1, isPro = false))
        assertFalse(TrialOffer.applies(flagged = true, spots = 0, isPro = false))
        assertFalse(TrialOffer.applies(flagged = true, spots = 2, isPro = false))
        assertFalse(TrialOffer.applies(flagged = true, spots = 1, isPro = true))
    }

    @Test fun aSecondSpotEndsTheOffer() {
        assertFalse(TrialOffer.lapsed(0))
        assertFalse(TrialOffer.lapsed(1))
        assertTrue(TrialOffer.lapsed(2))
    }
}
