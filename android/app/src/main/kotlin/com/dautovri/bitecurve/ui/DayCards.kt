package com.dautovri.bitecurve.ui

import android.icu.text.MeasureFormat
import android.icu.util.LocaleData
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.ArrowCircleDown
import androidx.compose.material.icons.filled.ArrowCircleUp
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ModeNight
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.SouthEast
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.core.Astro
import com.dautovri.bitecurve.core.HourConditions
import com.dautovri.bitecurve.core.ScorePoint
import com.dautovri.bitecurve.core.Terms
import com.dautovri.bitecurve.core.TideStation
import java.util.Locale
import kotlin.math.roundToInt

// MARK: Units

private fun measurementSystem(): LocaleData.MeasurementSystem = LocaleData.getMeasurementSystem(ULocale.forLocale(Locale.getDefault()))

/** Miles per hour in the US and UK, as on iOS; km/h elsewhere. */
private fun usesMph(): Boolean = measurementSystem().let { it == LocaleData.MeasurementSystem.US || it == LocaleData.MeasurementSystem.UK }

/** "mph" or "km/h": the short unit with the number taken out (display names are the long words). */
private fun windUnitSymbol(): String =
    MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT)
        .format(android.icu.util.Measure(1, if (usesMph()) MeasureUnit.MILE_PER_HOUR else MeasureUnit.KILOMETER_PER_HOUR))
        .replace(Regex("[\\p{Nd}\\s\\u00A0\\u202F]"), "").ifEmpty { if (usesMph()) "mph" else "km/h" }

/** The wind number only; the unit stands once in the card's heading. */
private fun windNumber(kmh: Double): String = number(if (usesMph()) kmh / 1.609344 else kmh, 0)

/** Gusts worth showing: at least 8 km/h above the mean wind. */
internal fun gustKmh(hour: HourConditions): Double? = hour.gustKmh?.takeIf { it >= hour.windSpeedKmh + 8 }

/** Chance of rain or snow, shown from 20 %, in steps of 10. */
internal fun precipShown(hour: HourConditions): Double? = hour.precipChance?.takeIf { it >= 0.2 }?.let { (it * 10).roundToInt() / 10.0 }

/** Just the degrees, no unit letter, as in a weather app's hourly row. */
private fun shortTemperature(celsius: Double): String = number(toDisplayTemperature(celsius).roundToInt().toDouble() + 0.0, 0) + "°"

/** Feet where people measure in feet. */
private fun tideHeight(metres: Double): String {
    val us = measurementSystem() == LocaleData.MeasurementSystem.US
    // `measure`, not `NumberFormatter`: that one needs Android 11 and crashed on Android 10.
    return measure(if (us) metres * 3.28084 else metres, if (us) MeasureUnit.FOOT else MeasureUnit.METER, 1)
}

// MARK: Hour by hour

/**
 * The day's weather hour by hour: sky, chance of rain, temperature, wind and gusts, with the bite
 * index of each hour for Pro. Everything comes from the forecast already downloaded for the score.
 *
 * @param points the day's score points; null hides the index row (free plan).
 * @param now set on today: the row starts at the current hour and past hours fade.
 */
@Composable
fun HourlyCard(hours: List<HourConditions>, points: List<ScorePoint>?, latitude: Double, longitude: Double, zone: java.time.ZoneId, now: Double?) {
    val colors = Theme.colors
    val hasGusts = hours.any { gustKmh(it) != null }
    val hasPrecip = hours.any { precipShown(it) != null }
    val unit = windUnitSymbol()
    val state = rememberLazyListState()
    LaunchedEffect(hours.firstOrNull()?.time, now != null) {
        val current = now?.let { n -> hours.indexOfLast { it.time <= n } } ?: -1
        if (current > 0) state.scrollToItem(current)
    }
    BiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.day_hour_by_hour), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, color = colors.secondaryText,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(Icons.Filled.Air, null, Modifier.size(14.dp), tint = colors.secondaryText)
                    Text(unit, style = MaterialTheme.typography.labelMedium, color = colors.secondaryText)
                }
                if (hasGusts) {
                    Text(
                        stringResource(R.string.day_gusts), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = colors.secondaryText,
                        modifier = Modifier.background(colors.well, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                items(hours.distinctBy { it.time }, key = { it.time }) { hour ->
                    HourColumn(hour, points, latitude, longitude, zone, now, hasGusts, hasPrecip, unit)
                }
            }
        }
    }
}

/** Whether the sun is down, from its height: right in polar night and where it sets after midnight too. */
internal fun isNight(time: Double, latitude: Double, longitude: Double): Boolean =
    Astro.altitude(Astro.Body.SUN, time, latitude, longitude) < -0.833

private fun skyIcon(hour: HourConditions, night: Boolean): ImageVector {
    val chance = hour.precipChance
    if (chance != null && chance >= 0.5) return if (hour.precipIsSnow == true) Icons.Filled.AcUnit else Icons.Filled.WaterDrop
    return when {
        hour.cloudCover < 0.25 -> if (night) Icons.Filled.ModeNight else Icons.Filled.WbSunny
        hour.cloudCover < 0.7 -> if (night) Icons.Filled.NightsStay else Icons.Filled.WbCloudy
        else -> Icons.Filled.Cloud
    }
}

@Composable
private fun HourColumn(
    hour: HourConditions, points: List<ScorePoint>?, latitude: Double, longitude: Double, zone: java.time.ZoneId, now: Double?,
    hasGusts: Boolean, hasPrecip: Boolean, unit: String,
) {
    val context = LocalContext.current
    val colors = Theme.colors
    val past = now != null && hour.time + 3600 <= now
    val score = points?.filter { it.time >= hour.time && it.time < hour.time + 3600 }?.takeIf { it.isNotEmpty() }?.let { list -> list.sumOf { it.index } / list.size }
    val gust = gustKmh(hour)?.let(::windNumber)
    val precip = precipShown(hour)?.let(::percent)
    val wind = windNumber(hour.windSpeedKmh)
    val temp = shortTemperature(hour.airTempC)
    val gustText = gust?.let { stringResource(R.string.day_gusts_x, it, unit) }
    val precipText = precip?.let { stringResource(R.string.day_chance_precip_x, it) }
    val description = listOfNotNull(score?.let { localDigits("${it.roundToInt()}") }, temp, "$wind $unit", gustText, precipText).joinToString(", ")
    val time = clock(context, hour.time, zone)
    Column(
        Modifier.widthIn(min = 46.dp).padding(vertical = 6.dp).alpha(if (past) 0.45f else 1f)
            .clearAndSetSemantics { contentDescription = time; stateDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(hourLabel(context, hour.time, zone), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = colors.secondaryText, maxLines = 1)
        if (points != null) {
            val strong = (score ?: 0.0).roundToInt() >= 50
            Box(
                Modifier.size(width = 34.dp, height = 24.dp).background(if (strong) colors.bite(score) else colors.well, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    score?.let { localDigits("${it.roundToInt()}") } ?: "–", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                    color = if (strong) colors.onSolid else colors.primaryText,
                )
            }
        }
        // The middle of the hour stands for it.
        Icon(skyIcon(hour, remember(hour.time) { isNight(hour.time + 1800, latitude, longitude) }), null, Modifier.size(20.dp), tint = colors.secondaryText)
        if (hasPrecip) {
            Text(precip ?: " ", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = colors.tide, maxLines = 1)
        }
        Text(temp, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText, maxLines = 1)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Points where the wind blows to; a bearing is the same in every language.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                val from = hour.windFromDeg
                Icon(
                    if (from == null) Icons.Filled.Air else Icons.Filled.Navigation, null,
                    Modifier.size(12.dp).rotate(from?.let { (it + 180).toFloat() } ?: 0f), tint = colors.secondaryText,
                )
            }
            Text(wind, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = colors.primaryText, maxLines = 1)
            if (hasGusts) {
                Text(
                    gust ?: " ", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = colors.secondaryText, maxLines = 1,
                    modifier = Modifier.background(if (gust == null) Color.Transparent else colors.well, CircleShape).padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}

// MARK: Solunar

/**
 * The solunar periods of a day as anglers know them: a major period of two hours around the moon
 * passing overhead or underfoot, a minor period of one hour around moonrise and moonset. The same
 * moon events the score uses, shown as clock times.
 */
class SolunarDay(dayStart: Double, dayEnd: Double, latitude: Double, longitude: Double) {
    enum class Kind { OVERHEAD, UNDERFOOT, MOONRISE, MOONSET }

    class Period(val kind: Kind, val centre: Double) {
        val isMajor: Boolean get() = kind == Kind.OVERHEAD || kind == Kind.UNDERFOOT
        val start: Double get() = centre - if (isMajor) 3600 else 1800
        val end: Double get() = centre + if (isMajor) 3600 else 1800
    }

    val periods: List<Period>
    val phaseAngle: Double
    val illumination: Double

    init {
        // An hour either side, so a period that crosses midnight still shows on this day.
        val moon = Astro.events(Astro.Body.MOON, dayStart - 3600, dayEnd + 3600, latitude, longitude)
        periods = (moon.upperTransits.map { Period(Kind.OVERHEAD, it) } + moon.lowerTransits.map { Period(Kind.UNDERFOOT, it) } +
            moon.rises.map { Period(Kind.MOONRISE, it) } + moon.sets.map { Period(Kind.MOONSET, it) })
            .filter { it.end > dayStart && it.start < dayEnd }
            .sortedBy { it.centre }
        val noon = dayStart + (dayEnd - dayStart) / 2
        phaseAngle = Astro.moonPhaseAngle(noon)
        illumination = Astro.moonIllumination(noon)
    }

    val phaseName: Int get() {
        val names = listOf(
            R.string.day_new_moon, R.string.day_waxing_crescent, R.string.day_first_quarter, R.string.day_waxing_gibbous,
            R.string.day_full_moon, R.string.day_waning_gibbous, R.string.day_last_quarter, R.string.day_waning_crescent,
        )
        return names[(((phaseAngle + 22.5) % 360) / 45).toInt().coerceIn(0, 7)]
    }
}

@Composable
fun SolunarCard(solunar: SolunarDay, zone: java.time.ZoneId, now: Double?, southern: Boolean = false) {
    val colors = Theme.colors
    BiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.day_solunar_times), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, color = colors.secondaryText,
                )
                MoonIcon(solunar.phaseAngle, 16.dp, southern)
                Text(
                    stringResource(solunar.phaseName) + " · " + percent(solunar.illumination),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = colors.secondaryText,
                )
            }
            if (solunar.periods.isEmpty()) {
                Text(stringResource(R.string.day_no_moon_events), style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (period in solunar.periods) SolunarRow(period, zone, now)
                }
            }
            Text(stringResource(R.string.day_solunar_explainer), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
        }
    }
}

@Composable
private fun SolunarRow(period: SolunarDay.Period, zone: java.time.ZoneId, now: Double?) {
    val context = LocalContext.current
    val colors = Theme.colors
    val running = now != null && now >= period.start && now <= period.end
    val (name, icon) = when (period.kind) {
        SolunarDay.Kind.OVERHEAD -> R.string.day_moon_overhead to Icons.Filled.VerticalAlignTop
        SolunarDay.Kind.UNDERFOOT -> R.string.day_moon_underfoot to Icons.Filled.VerticalAlignBottom
        SolunarDay.Kind.MOONRISE -> R.string.day_moonrise to Icons.Filled.WbTwilight
        SolunarDay.Kind.MOONSET -> R.string.day_moonset to Icons.Filled.WbTwilight
    }
    Row(
        Modifier.fillMaxWidth()
            .background(if (period.isMajor) colors.accent.copy(alpha = 0.10f) else colors.well.copy(alpha = 0.6f), RoundedCornerShape(Theme.wellRadius))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            icon, null, Modifier.size(22.dp).rotate(if (period.kind == SolunarDay.Kind.MOONSET) 180f else 0f),
            tint = if (period.isMajor) colors.accent else colors.secondaryText,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(if (period.isMajor) R.string.day_major else R.string.day_minor),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText,
                )
                if (running) {
                    Text(
                        stringResource(R.string.day_now).uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                        color = colors.onSolid, modifier = Modifier.background(colors.accent, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(stringResource(name), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
        }
        Text(
            unbrokenTimeRange(clock(context, period.start, zone), clock(context, period.end, zone)),
            style = MaterialTheme.typography.bodyMedium, fontWeight = if (period.isMajor) FontWeight.Bold else FontWeight.Medium,
            color = colors.primaryText, maxLines = 1,
        )
    }
}

// MARK: Tide

/**
 * Tides at a saltwater spot: what the water does now, the day's curve (Pro), its high and low
 * waters with time and height, and whether the flow is strong or weak this week.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TideCard(station: TideStation, dayStart: Double, dayEnd: Double, zone: java.time.ZoneId, now: Double?, showsCurve: Boolean, onUnlock: () -> Unit) {
    val context = LocalContext.current
    val colors = Theme.colors
    val extremes = remember(station, dayStart) { station.extremes(dayStart, dayEnd) }
    BiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.tides), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, color = colors.secondaryText,
                )
                // Spring tides at new and full moon, neap tides at the quarters.
                val spring = Terms.springTide(Astro.moonPhaseAngle(dayStart + (dayEnd - dayStart) / 2))
                val strength = if (spring > 0.5) R.string.day_spring_tides to Icons.Filled.Height
                else if (spring < -0.5) R.string.day_neap_tides to Icons.Filled.DragHandle else null
                if (strength != null) {
                    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(strength.second, null, Modifier.size(14.dp), tint = colors.secondaryText)
                        Text(stringResource(strength.first), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = colors.secondaryText)
                    }
                }
            }

            if (now != null) {
                val rising = station.rate(now) > 0
                // The next turn may be after midnight.
                val next = remember(station, (now / 600).toLong()) { station.extremes(now, now + 14 * 3600).firstOrNull() }
                Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(if (rising) Icons.Filled.NorthEast else Icons.Filled.SouthEast, null, Modifier.size(36.dp).background(colors.tide.copy(alpha = 0.16f), CircleShape).padding(6.dp), tint = colors.tide)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(if (rising) R.string.day_rising else R.string.day_falling), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.primaryText)
                        if (next != null) {
                            Text(
                                stringResource(if (next.isHigh) R.string.day_high_water_at else R.string.day_low_water_at, clock(context, next.time, zone), tideHeight(next.height)),
                                style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText,
                            )
                        }
                    }
                }
            }

            if (showsCurve) {
                val samples = remember(station, dayStart) { station.curve(dayStart, dayEnd) }
                val label = stringResource(R.string.day_tide_curve_a11y)
                TideChart(samples, zone, Modifier.height(120.dp).semantics { contentDescription = label })
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(Theme.wellRadius)).background(colors.well).clickable(onClick = onUnlock),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Filled.Lock, null, Modifier.size(14.dp), tint = colors.primaryText)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.day_unlock_tide_curve), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
                }
            }

            if (extremes.isNotEmpty()) {
                // Two per row on narrow screens, all four in a row where there is room.
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 4) {
                    for (extreme in extremes) {
                        Row(
                            Modifier.weight(1f).widthIn(min = 130.dp).background(colors.well.copy(alpha = 0.6f), RoundedCornerShape(Theme.wellRadius))
                                .padding(horizontal = 10.dp, vertical = 8.dp).semantics(mergeDescendants = true) {},
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(if (extreme.isHigh) Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp), tint = colors.tide)
                            Column {
                                Text(clock(context, extreme.time, zone), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = colors.primaryText)
                                Text(
                                    stringResource(if (extreme.isHigh) R.string.day_high else R.string.day_low) + " · " + tideHeight(extreme.height),
                                    style = MaterialTheme.typography.bodySmall, color = colors.secondaryText,
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.tide_station), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.primaryText)
                    Text(station.name, style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
                }
                Text(stringResource(R.string.tide_predictions_from_noaa_harmonic_constants_no), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
            }
        }
    }
}

// MARK: Helps and hurts

/** The same line `FactorBreakdown` draws between neutral and a push. */
private const val FACTOR_FLOOR = 0.02

/**
 * The window's factors in words: what pushes the index up and what pulls it down, strongest
 * first, three at most each. The bars with the sizes are in `FactorBreakdown`.
 */
@Composable
fun HelpsHurts(factors: List<Factor>) {
    val helps = factors.filter { it.value > FACTOR_FLOOR }.sortedByDescending { it.value }.take(3)
    val hurts = factors.filter { it.value < -FACTOR_FLOOR }.sortedBy { it.value }.take(3)
    if (helps.isEmpty() && hurts.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (helps.isNotEmpty()) HelpsHurtsLine(stringResource(R.string.day_helps), Icons.Filled.ArrowCircleUp, Theme.colors.positive, helps)
        if (hurts.isNotEmpty()) HelpsHurtsLine(stringResource(R.string.day_hurts), Icons.Filled.ArrowCircleDown, Theme.colors.secondaryText, hurts)
    }
}

@Composable
private fun HelpsHurtsLine(title: String, icon: ImageVector, tint: Color, items: List<Factor>) {
    val colors = Theme.colors
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(18.dp), tint = tint)
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = colors.secondaryText)
            Text(
                items.joinToString(" · ") { f -> f.reading?.let { "${f.name} ($it)" } ?: f.name },
                style = MaterialTheme.typography.bodyMedium, color = colors.primaryText,
            )
        }
    }
}
