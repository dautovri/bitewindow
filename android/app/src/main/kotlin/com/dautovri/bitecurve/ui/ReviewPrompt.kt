package com.dautovri.bitecurve.ui

import android.app.Activity
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.dautovri.bitecurve.BiteCurveApp
import com.dautovri.bitecurve.BuildConfig
import com.dautovri.bitecurve.core.CatchModel
import com.dautovri.bitecurve.data.Trip
import com.dautovri.bitecurve.data.nowSeconds
import com.google.android.play.core.ktx.launchReview
import com.google.android.play.core.ktx.requestReview
import com.google.android.play.core.review.ReviewManagerFactory
import kotlinx.coroutines.CancellationException

/**
 * When to ask for a Google Play rating, as iOS does (TripRecorder.swift): after a finished trip
 * with fish, from the second finished trip on, at most once per app version and once in 90
 * days. Never during a trip and never for a trip logged from a notification (only the Log
 * tab's button asks).
 */
object ReviewPrompt {
    fun isDue(ended: Trip, trips: List<Trip>, version: String, lastVersion: String?, lastAt: Double, now: Double): Boolean {
        if (ended.isActive || ended.catchCount < 1 || ended.hours !in 0.25..CatchModel.maxTripHours) return false
        if (trips.any { it.isActive } || trips.count { it.hours <= CatchModel.maxTripHours } < 2) return false
        return lastVersion != version && now - lastAt >= 90 * 86_400
    }

    /** Not over another app, or from a screen that has been replaced. */
    private fun inFront(activity: Activity): Boolean = !activity.isFinishing && !activity.isDestroyed &&
        (activity as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) != false

    /** Asks Google Play for its rating sheet when the trip earns it. Play decides whether it shows. */
    suspend fun askIfDue(app: BiteCurveApp, activity: Activity, tripId: String) {
        if (!inFront(activity)) return
        val trips = app.store.data.value.trips
        val ended = trips.firstOrNull { it.id == tripId } ?: return
        val now = nowSeconds()
        if (!isDue(ended, trips, BuildConfig.VERSION_NAME, app.prefs.reviewLastVersion, app.prefs.reviewLastPromptAt, now)) return
        try {
            val manager = ReviewManagerFactory.create(app)
            val info = manager.requestReview()
            // Asking Play takes a moment; the screen may be gone by now.
            if (!inFront(activity)) return
            // Stamped before the sheet, so it is not asked again soon whatever Play shows. Not
            // earlier: without signal nothing was asked, and the next trip may try again.
            app.prefs.recordReviewPrompt(BuildConfig.VERSION_NAME, now)
            manager.launchReview(activity, info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No Play Store, or Play could not answer.
            Log.i("BiteCurve", "review request failed: ${e.message}")
        }
    }
}
