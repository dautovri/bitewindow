package com.dautovri.bitecurve.data

import kotlin.math.abs

/**
 * The welcome screen's sample water is saved as a spot so a first forecast shows at once. It is
 * a guest: it never uses up one of the free spots, and the first water a free user saves takes
 * its place. With Pro or the spots pack the own water is saved next to it.
 *
 * A sample the person has fished at (a trip in the Journal) is theirs: it counts like any other
 * spot, is never removed, and no longer says "Sample spot". Port of SampleSpotRule.swift.
 */
object SampleSpotRule {
    /** A saved spot, as far as this rule looks at it. */
    data class Saved(val id: String, val isSample: Boolean, val hasTrips: Boolean = false) {
        /** Still the untouched sample: labelled, not counted, replaced by the first own water. */
        val isGuest: Boolean get() = isSample && !hasTrips
    }

    sealed interface Outcome {
        /** Save the new spot and delete these (the sample, for a free user; nothing when unlimited). */
        data class Add(val replacing: List<String> = emptyList()) : Outcome

        /** The free spots are used: the plans are shown, as before. */
        data object LimitReached : Outcome
    }

    /** The spots that count toward the free limit: every one but the untouched sample. */
    fun ownCount(spots: List<Saved>): Int = spots.count { !it.isGuest }

    /** What saving a water of the person's own does. */
    fun addingOwnSpot(spots: List<Saved>, isUnlimited: Boolean, freeLimit: Int): Outcome = when {
        isUnlimited -> Outcome.Add()
        ownCount(spots) >= freeLimit -> Outcome.LimitReached
        else -> Outcome.Add(spots.filter { it.isGuest }.map { it.id })
    }

    /** Whether a welcome screen may save its sample: a full free list is not made longer by it. */
    fun savesSample(spots: List<Saved>, isUnlimited: Boolean, freeLimit: Int): Boolean =
        isUnlimited || ownCount(spots) < freeLimit

    /** A water a welcome screen has offered, in any version. */
    data class KnownSample(val name: String, val latitude: Double, val longitude: Double)

    /** A spot from a store written before spots were flagged. */
    data class Unflagged(val id: String, val name: String, val latitude: Double, val longitude: Double)

    /**
     * The spots a welcome screen's sample saved in a version that did not flag them: the one
     * with `rememberedId`, or one that still has a sample's exact name and coordinates. A pin
     * set by hand does not land on those coordinates, and a renamed sample is the person's own.
     *
     * Not called on Android yet: no Android version has saved a sample, so there is nothing to
     * find. It is here so the rule is the same on both platforms the day Android's welcome
     * screen gets its sample.
     */
    fun unflaggedSamples(spots: List<Unflagged>, rememberedId: String?, known: List<KnownSample>): List<String> =
        spots.filter { spot ->
            spot.id == rememberedId ||
                known.any { it.name == spot.name && abs(it.latitude - spot.latitude) < 1e-6 && abs(it.longitude - spot.longitude) < 1e-6 }
        }.map { it.id }
}
