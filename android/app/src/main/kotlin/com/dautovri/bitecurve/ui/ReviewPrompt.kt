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

    /** Asks Google Play for its rating sheet when the trip earns it. Play decides whether it shows. */
    suspend fun askIfDue(app: BiteCurveApp, activity: Activity, tripId: String) {
        // Not over another app, or from a screen that has been replaced.
        if (activity.isFinishing || activity.isDestroyed || (activity as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == false) return
        val trips = app.store.data.value.trips
        val ended = trips.firstOrNull { it.id == tripId } ?: return
        val now = nowSeconds()
        if (!isDue(ended, trips, BuildConfig.VERSION_NAME, app.prefs.reviewLastVersion, app.prefs.reviewLastPromptAt, now)) return
        // Stamped before asking, so it is not asked again soon whatever Play does.
        app.prefs.recordReviewPrompt(BuildConfig.VERSION_NAME, now)
        try {
            val manager = ReviewManagerFactory.create(app)
            manager.launchReview(activity, manager.requestReview())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No Play Store, or Play could not answer.
            Log.i("BiteCurve", "review request failed: ${e.message}")
        }
    }
}
