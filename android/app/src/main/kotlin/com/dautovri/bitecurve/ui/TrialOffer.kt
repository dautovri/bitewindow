package com.dautovri.bitecurve.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** The Pro trial, offered once to someone who came through the welcome screen. */
object TrialOffer {
    fun applies(flagged: Boolean, spots: Int, isPro: Boolean): Boolean = flagged && spots == 1 && !isPro
}

/**
 * After the first spot has had time to show its forecast, and once the forecast list is in
 * front again (`listInFront`: nothing pushed or opened over it), calls `offer`.
 */
@Composable
fun TrialOfferEffect(spots: Int, listInFront: Boolean, offer: () -> Unit) {
    val app = app()
    val front by rememberUpdatedState(listInFront)
    val show by rememberUpdatedState(offer)
    LaunchedEffect(spots) {
        fun applies() = TrialOffer.applies(app.prefs.offerTrialAfterFirstSpot, spots, app.entitlements.isPro.value)
        if (!applies()) return@LaunchedEffect
        delay(8000)
        snapshotFlow { front }.first { it }
        // Bought meanwhile: never to Pro.
        if (!applies()) return@LaunchedEffect
        app.prefs.offerTrialAfterFirstSpot = false
        show()
    }
}
