package com.dautovri.bitecurve.data

import kotlinx.serialization.Serializable
import java.time.ZoneId

/**
 * Port of App/Shared/WidgetSnapshot.swift: what the home-screen widget shows, written by the
 * app each time forecasts are scored. The widget does no scoring or networking of its own: it
 * shows what the app last worked out, day by day. Times are seconds since 1970.
 */
@Serializable
data class WidgetSnapshot(val updated: Double, val spots: List<Spot>) {
    @Serializable
    data class Day(
        /** Midnight at the spot. */
        val date: Double,
        val index: Double? = null,
        val start: Double? = null,
        val end: Double? = null,
    )

    @Serializable
    data class Spot(val id: String, val name: String, val timeZoneId: String, val days: List<Day>) {
        val zone: ZoneId get() = runCatching { ZoneId.of(timeZoneId) }.getOrDefault(ZoneId.systemDefault())
    }

    /**
     * One spot's outlook for a moment: today's window while it is still ahead or running,
     * otherwise the next day that has one.
     */
    data class Pick(
        val spot: Spot, val day: Day, val index: Double, val start: Double, val end: Double,
        /** True when the window is on a later day than the moment asked about. */
        val isLater: Boolean,
    )

    fun pick(spot: Spot, now: Double): Pick? {
        val today = startOfDay(now, spot.zone)
        for (day in spot.days.sortedBy { it.date }) {
            if (day.date < today) continue
            val index = day.index ?: continue
            val start = day.start ?: continue
            val end = day.end ?: continue
            if (end > now) return Pick(spot, day, index, start, end, day.date > today)
        }
        return null
    }

    /** Every spot's pick: today's windows before later days, then by index. */
    fun picks(now: Double): List<Pick> =
        spots.mapNotNull { pick(it, now) }.sortedWith(compareBy<Pick> { it.isLater }.thenByDescending { it.index })

    /** The next moment a widget has to be redrawn: a window's end (the pick moves on) or a spot's midnight. */
    fun nextRedraw(now: Double): Double? =
        spots.flatMap { spot -> spot.days.flatMap { listOfNotNull(it.date, it.end?.plus(1)) } }.filter { it > now }.minOrNull()

    companion object {
        /** How far a Pro snapshot reaches; free users get today and tomorrow, as in the app. */
        const val proDays = 7

        fun days(isPro: Boolean, freeDays: Int): Int = if (isPro) proDays else freeDays

        fun of(inputs: List<SpotSummaryInput>, outlooks: Map<String, List<DayOutlook>>, now: Double) = WidgetSnapshot(
            now,
            inputs.map { input ->
                Spot(input.id, input.name, input.zone.id, (outlooks[input.id] ?: emptyList()).map {
                    Day(it.date, it.index, it.window?.start, it.window?.end)
                })
            },
        )
    }
}
