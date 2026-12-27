package com.dautovri.bitecurve

import com.dautovri.bitecurve.alerts.BiteAlerts
import com.dautovri.bitecurve.ui.CatchUnits
import com.dautovri.bitecurve.ui.localDigits
import com.dautovri.bitecurve.ui.parseNumber
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalDigitsTest {
    private val before = Locale.getDefault()

    @After fun restore() = Locale.setDefault(before)

    private fun on(tag: String) = Locale.setDefault(Locale.forLanguageTag(tag))

    @Test fun followsThePhonesDigits() {
        on("ar-EG"); assertEquals("٥٠+ ٠–١٠٠", localDigits("50+ 0–100"))
        on("bn-BD"); assertEquals("১০", localDigits("10"))
        on("mr-IN"); assertEquals("१०", localDigits("10"))
        on("ar-AE"); assertEquals("10", localDigits("10"))
        on("de-DE"); assertEquals("10", localDigits("10"))
    }

    @Test fun aSavedSizeReadsBackAsItWasShown() {
        for (tag in listOf("ar-EG", "bn-BD", "de-DE", "en-GB")) {
            on(tag); assertEquals(tag, 48.5, parseNumber(CatchUnits.field(48.5, 1.0))!!, 0.0)
        }
    }

    @Test fun aReplyInArabicDigitsCounts() {
        assertEquals(12, BiteAlerts.catchesFor(BiteAlerts.actionMoreFish, "١٢ سمكة"))
        assertEquals(2, BiteAlerts.catchesFor(BiteAlerts.actionMoreFish, "نعم"))
    }
}
