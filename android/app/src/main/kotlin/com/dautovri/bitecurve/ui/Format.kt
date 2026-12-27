package com.dautovri.bitecurve.ui

import android.content.Context
import android.icu.text.MeasureFormat
import android.icu.text.DisplayContext
import android.icu.text.NumberFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.LocaleData
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import android.text.format.DateFormat
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.core.WaterType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.util.Locale
import kotlin.math.roundToInt

// Numbers, units and dates in the phone's own conventions (°F, mph and inHg in the US),
// the counterpart of the Foundation formatters the iOS app uses.

private fun locale(): Locale = Locale.getDefault()

private fun pattern(skeleton: String): DateTimeFormatter =
    // Java writes 0-9 in every language unless told otherwise.
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale(), skeleton), locale()).withDecimalStyle(DecimalStyle.of(locale()))

/**
 * The digits of a text in the phone's own script (Arabic, Bengali, Marathi), for whole numbers and
 * for translated texts that have a number written into them. Everything `number` formats has them already.
 */
fun localDigits(text: String): String {
    val zero = DecimalStyle.of(locale()).zeroDigit
    return if (zero == '0') text else text.map { if (it in '0'..'9') zero + (it - '0') else it }.joinToString("")
}

private fun at(time: Double, zone: ZoneId) = Instant.ofEpochMilli((time * 1000).toLong()).atZone(zone)

/** The time of day in a given zone, in the phone's 12- or 24-hour style. */
fun clock(context: Context, time: Double, zone: ZoneId): String =
    pattern(if (DateFormat.is24HourFormat(context)) "Hm" else "hm").format(at(time, zone))

/**
 * "6:15 PM – 8:45 PM" that never wraps inside a time or before the dash: no-break spaces, and
 * word joiners after the dash (line breaking allows a break after an en dash even before a
 * no-break space) and after Chinese and Japanese characters ("下午|4:15" would break there).
 */
fun unbrokenTimeRange(start: String, end: String): String = wholeTime(start) + "\u00A0–\u2060\u00A0" + wholeTime(end)

/** The same for large type, where the range may take two lines: it breaks after the dash only. */
fun timeRangeBreakingAfterDash(start: String, end: String): String = wholeTime(start) + "\u00A0– " + wholeTime(end)

private fun wholeTime(time: String) = buildString {
    for ((i, c) in time.withIndex()) {
        append(if (c == ' ') '\u00A0' else c)
        if (c.code in 0x2E80..0x9FFF && i < time.lastIndex) append('\u2060')
    }
}

/** The hour only, for chart axes. */
fun hourLabel(context: Context, time: Double, zone: ZoneId): String =
    pattern(if (DateFormat.is24HourFormat(context)) "H" else "ha").format(at(time, zone))

fun weekdayShort(time: Double, zone: ZoneId): String = pattern("EEE").format(at(time, zone)).uppercase(locale())
fun dayOfMonth(time: Double, zone: ZoneId): String = pattern("d").format(at(time, zone))
fun fullDay(time: Double, zone: ZoneId): String = pattern("EEEEMMMd").format(at(time, zone))

fun dateAndTime(context: Context, time: Double, zone: ZoneId): String =
    pattern(if (DateFormat.is24HourFormat(context)) "yMMMdHm" else "yMMMdhm").format(at(time, zone))

/** "WET", "CST" or "GMT+1": the zone as it stands on that day. */
fun zoneAbbreviation(time: Double, zone: ZoneId): String =
    // "GMT+03:00" has no form with other digits in Java; Android's own formatter writes it in the language.
    if (localDigits("0") != "0") android.icu.text.SimpleDateFormat("z", locale()).apply { timeZone = android.icu.util.TimeZone.getTimeZone(zone.id) }.format(java.util.Date((time * 1000).toLong()))
    else DateTimeFormatter.ofPattern("z", locale()).format(at(time, zone))

/** "2 hours ago", worded for the middle of a sentence: "… gespeichert vor 20 Minuten", not "Vor". */
fun relative(time: Double): String {
    val formatter = RelativeDateTimeFormatter.getInstance(
        ULocale.forLocale(locale()), null, RelativeDateTimeFormatter.Style.LONG, DisplayContext.CAPITALIZATION_FOR_MIDDLE_OF_SENTENCE,
    )
    val (count, unit) = ago(System.currentTimeMillis() / 1000.0 - time)
    return formatter.format(
        count.toDouble(), RelativeDateTimeFormatter.Direction.LAST,
        when (unit) {
            AgoUnit.MINUTES -> RelativeDateTimeFormatter.RelativeUnit.MINUTES
            AgoUnit.HOURS -> RelativeDateTimeFormatter.RelativeUnit.HOURS
            AgoUnit.DAYS -> RelativeDateTimeFormatter.RelativeUnit.DAYS
        },
    )
}

enum class AgoUnit { MINUTES, HOURS, DAYS }

/** An age in seconds as a whole count of its largest full unit. */
fun ago(seconds: Double): Pair<Long, AgoUnit> {
    val minutes = (seconds / 60).toLong().coerceAtLeast(0)
    return when {
        minutes < 60 -> minutes to AgoUnit.MINUTES
        minutes < 24 * 60 -> minutes / 60 to AgoUnit.HOURS
        else -> minutes / (24 * 60) to AgoUnit.DAYS
    }
}

fun number(value: Double, minFraction: Int, maxFraction: Int = minFraction): String =
    NumberFormat.getInstance(locale()).apply {
        minimumFractionDigits = minFraction
        maximumFractionDigits = maxFraction
        isGroupingUsed = false
    }.format(value)

fun percent(fraction: Double): String = NumberFormat.getPercentInstance(locale()).format(fraction)

private enum class Units { METRIC, UK, US }

private fun units(): Units = when (LocaleData.getMeasurementSystem(ULocale.forLocale(locale()))) {
    LocaleData.MeasurementSystem.US -> Units.US
    LocaleData.MeasurementSystem.UK -> Units.UK
    else -> Units.METRIC
}

internal fun measure(value: Double, unit: MeasureUnit, fraction: Int): String {
    val numbers = NumberFormat.getInstance(locale()).apply {
        minimumFractionDigits = fraction
        maximumFractionDigits = fraction
        isGroupingUsed = false
    }
    return MeasureFormat.getInstance(locale(), MeasureFormat.FormatWidth.SHORT, numbers).format(Measure(value, unit))
}

/** True where the weather is given in °F. */
fun usesFahrenheit(): Boolean = units() == Units.US

fun temperatureSymbol(): String = if (usesFahrenheit()) "°F" else "°C"

fun toDisplayTemperature(celsius: Double): Double = if (usesFahrenheit()) celsius * 9 / 5 + 32 else celsius
fun fromDisplayTemperature(value: Double): Double = if (usesFahrenheit()) (value - 32) * 5 / 9 else value

fun temperature(celsius: Double): String {
    // -0.3 would print as "-0"; the + 0.0 turns a negative zero into a plain one.
    val value = toDisplayTemperature(celsius).roundToInt().toDouble() + 0.0
    return measure(value, if (usesFahrenheit()) MeasureUnit.FAHRENHEIT else MeasureUnit.CELSIUS, 0)
}

fun windSpeed(kmh: Double): String =
    if (units() == Units.METRIC) measure(kmh, MeasureUnit.KILOMETER_PER_HOUR, 0) else measure(kmh / 1.609344, MeasureUnit.MILE_PER_HOUR, 0)

/** Inches of mercury move in hundredths; hectopascals in whole numbers, without grouping. */
fun pressure(hPa: Double): String =
    if (units() == Units.US) measure(hPa * 0.0295299830714, MeasureUnit.INCH_HG, 2) else measure(hPa, MeasureUnit.HECTOPASCAL, 0)

/** The phone barometer's own reading, in hectopascals everywhere, as on iOS. */
fun stationPressure(hPa: Double): String = measure(hPa, MeasureUnit.HECTOPASCAL, 1)

fun durationHours(hours: Double): String = measure(hours, MeasureUnit.HOUR, 1)

fun Species.label(context: Context): String = context.getString(
    when (this) {
        Species.LARGEMOUTH_BASS -> R.string.largemouth_bass
        Species.WALLEYE -> R.string.walleye
        Species.NORTHERN_PIKE -> R.string.northern_pike
        Species.RAINBOW_TROUT -> R.string.rainbow_trout
        Species.CRUCIAN_CARP -> R.string.crucian_carp
        Species.COMMON_CARP -> R.string.common_carp
        Species.EUROPEAN_PERCH -> R.string.perch
        Species.COMMON_BREAM -> R.string.bream
        Species.GENERAL -> R.string.any_fish
        Species.EUROPEAN_SEA_BASS -> R.string.sea_bass
        Species.ATLANTIC_COD -> R.string.cod
        Species.ATLANTIC_MACKEREL -> R.string.mackerel
        Species.SEA_TROUT -> R.string.sea_trout
        Species.FLOUNDER -> R.string.flounder
        Species.STRIPED_BASS -> R.string.striped_bass
        Species.RED_DRUM -> R.string.red_drum
        // Species added with the fish guide take their names from its language files.
        else -> return com.dautovri.bitecurve.data.FishGuide.entry(context, this)?.name ?: displayName
    },
)

/** Side-view illustration (the iOS asset of the same fish); none for "any fish". */
fun Species.image(): Int? = when (this) {
    Species.LARGEMOUTH_BASS -> R.drawable.fish_largemouth_bass
    Species.WALLEYE -> R.drawable.fish_walleye
    Species.NORTHERN_PIKE -> R.drawable.fish_northern_pike
    Species.RAINBOW_TROUT -> R.drawable.fish_rainbow_trout
    Species.CRUCIAN_CARP -> R.drawable.fish_crucian_carp
    Species.COMMON_CARP -> R.drawable.fish_common_carp
    Species.EUROPEAN_PERCH -> R.drawable.fish_european_perch
    Species.COMMON_BREAM -> R.drawable.fish_common_bream
    Species.GENERAL -> null
    Species.EUROPEAN_SEA_BASS -> R.drawable.fish_european_sea_bass
    Species.ATLANTIC_COD -> R.drawable.fish_atlantic_cod
    Species.ATLANTIC_MACKEREL -> R.drawable.fish_atlantic_mackerel
    Species.SEA_TROUT -> R.drawable.fish_sea_trout
    Species.FLOUNDER -> R.drawable.fish_flounder
    Species.STRIPED_BASS -> R.drawable.fish_striped_bass
    Species.RED_DRUM -> R.drawable.fish_red_drum
    else -> null
}

/**
 * The fish a picker offers: those of this water found around the coordinates, by name
 * after "Any fish", and the current fish even when it is not one of them.
 */
fun speciesChoices(context: Context, water: WaterType, latitude: Double, longitude: Double, current: Species?): List<Pair<Species, String>> {
    val collator = java.text.Collator.getInstance()
    val list = Species.choices(water, latitude, longitude).drop(1).sortedWith(compareBy(collator) { it.label(context) }).toMutableList()
    if (current != null && current != Species.GENERAL && current !in list && current.livesIn(water)) list.add(0, current)
    return (listOf(Species.GENERAL) + list).map { it to it.label(context) }
}

fun WaterType.label(context: Context): String = context.getString(
    when (this) {
        WaterType.WARM_FRESHWATER -> R.string.warm_freshwater
        WaterType.COLD_FRESHWATER -> R.string.cold_freshwater
        WaterType.INSHORE_SALT -> R.string.inshore_saltwater
        WaterType.OFFSHORE -> R.string.offshore
    },
)

/** The four steps of the bite index. */
enum class BiteBand {
    STRONG, ABOVE, BELOW, SLOW;

    companion object {
        /** Steps go by the number shown, so a 49.6 that reads "50" is above average like any 50. */
        fun of(index: Double): BiteBand {
            if (index.isNaN()) return SLOW
            val shown = index.roundToInt()
            return when {
                shown >= 65 -> STRONG
                shown >= 50 -> ABOVE
                shown >= 35 -> BELOW
                else -> SLOW
            }
        }
    }
}

/** Wording for a bite index. 50 is neutral. */
fun biteLabel(context: Context, index: Double): String = context.getString(
    when (BiteBand.of(index)) {
        BiteBand.STRONG -> R.string.strong_bite
        BiteBand.ABOVE -> R.string.above_average
        BiteBand.BELOW -> R.string.below_average
        BiteBand.SLOW -> R.string.slow
    },
)
