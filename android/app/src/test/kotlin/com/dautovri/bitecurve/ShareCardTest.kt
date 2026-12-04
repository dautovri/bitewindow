package com.dautovri.bitecurve

import com.dautovri.bitecurve.core.BiteWindow
import com.dautovri.bitecurve.ui.ShareCard
import com.dautovri.bitecurve.ui.ShareLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ShareCardTest {
    @Test fun bothLinksLeadToThePlayListing() {
        val listing = "play.google.com/store/apps/details?id=com.dautovri.bitecurve"
        assertEquals(listing, ShareLinks.printed)
        assertTrue(ShareLinks.message.startsWith("https://$listing&referrer="))
    }

    @Test fun aTripPictureNeverCarriesAName() {
        val zone = ZoneId.of("UTC")
        assertEquals("BiteCurve.png", ShareCard.Trip(0.0, zone, 60.0, 2, 3.0).fileName)
        assertEquals("BiteCurve Lake Fork.png", ShareCard.Forecast("Lake Fork", 0.0, BiteWindow(0.0, 7200.0, 60.0), zone).fileName)
    }

    @Test fun spotNamesCannotLeaveTheShareFolder() {
        assertEquals("BiteCurve .. .. etc.png", ShareLinks.fileName("../../etc"))
        assertEquals("BiteCurve.png", ShareLinks.fileName("  /  "))
        assertTrue(ShareLinks.fileName("a".repeat(500)).length < 80)
    }
}
