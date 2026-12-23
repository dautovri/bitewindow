package com.dautovri.bitecurve.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

/** The Pro trial, offered once to someone who came through the welcome screen. */
object TrialOffer {
    fun applies(flagged: Boolean, spots: Int, isPro: Boolean): Boolean = flagged && spots == 1 && !isPro

    /** Past the first spot the moment has gone: deleting one later must not bring the offer back. */
    fun lapsed(spots: Int): Boolean = spots > 1
}

/**
 * After the first spot has had time to show its forecast, and once the app and the forecast
 * list are in front again (`listInFront`: nothing pushed or opened over it), calls `offer`.
 */
@Composable
fun TrialOfferEffect(spots: Int, listInFront: Boolean, offer: () -> Unit) {
    val app = app()
    val front by rememberUpdatedState(listInFront)
    val show by rememberUpdatedState(offer)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(spots) {
        fun applies() = TrialOffer.applies(app.prefs.offerTrialAfterFirstSpot, spots, app.entitlements.isPro.value)
        if (TrialOffer.lapsed(spots)) app.prefs.offerTrialAfterFirstSpot = false
        if (!applies()) return@LaunchedEffect
        delay(8000)
        // Without plans from Play (offline, no Play Store) there is nothing to offer: next time then.
        if (app.entitlements.catalog()?.plans.isNullOrEmpty()) return@LaunchedEffect
        combine(snapshotFlow { front }, lifecycle.currentStateFlow) { list, state -> list && state.isAtLeast(Lifecycle.State.RESUMED) }.first { it }
        // Bought meanwhile: never to Pro.
        if (!applies()) return@LaunchedEffect
        app.prefs.offerTrialAfterFirstSpot = false
        show()
    }
}
