package com.dautovri.bitecurve.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.billing.Entitlements
import com.dautovri.bitecurve.data.DayOutlook
import com.dautovri.bitecurve.data.DayOutlooks
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.data.isPlannerCellLocked
import com.dautovri.bitecurve.data.nowSeconds
import com.dautovri.bitecurve.data.startOfDay
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Where and when to go: every spot against the days ahead, coloured by the day's bite index.
 * Free shows today and tomorrow; the rest of the ten days are Pro.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlannerScreen(onBack: () -> Unit, onOpen: (Spot, Double) -> Unit, onPaywall: (PaywallContext) -> Unit) {
    val app = app()
    val context = LocalContext.current
    val colors = Theme.colors
    val data by app.store.data.collectAsStateWithLifecycle()
    val isPro by app.entitlements.isPro.collectAsStateWithLifecycle()
    val lastPrefetch by app.forecasts.lastPrefetch.collectAsStateWithLifecycle()
    val spots = data.spots
    var rows by remember { mutableStateOf<Map<String, List<DayOutlook>>>(emptyMap()) }
    var loaded by remember { mutableStateOf(false) }
    /** Spots with no saved weather: their days rest on sun, moon and tide alone. */
    var weatherless by remember { mutableStateOf<Set<String>>(emptySet()) }

    val horizon = Entitlements.horizonDays
    val phone = ZoneId.systemDefault()
    // The days in the header: calendar dates, starting with the phone's today.
    val dayLabels = (0 until horizon).map { startOfDay(nowSeconds(), phone, it.toLong()) }

    val quarter = quarterHour()
    LaunchedEffect(lastPrefetch, isPro, quarter, spots.joinToString { "${it.id}${it.waterRaw}${it.speciesRaw}${it.waterTempC}${it.bankBearingDeg}${it.timeZoneId}" }) {
        val inputs = DayOutlooks.inputs(spots, app.forecasts)
        rows = DayOutlooks.compute(inputs, horizon + 1)
        // Nothing saved, or a saved copy whose hours have all gone by.
        val now = com.dautovri.bitecurve.data.nowSeconds()
        weatherless = inputs.filter { input -> input.hours.none { it.time >= now - 3600 } }.map { it.id }.toSet()
        loaded = true
    }

    /** The spot's day that falls on the header column's calendar date. */
    fun day(spot: Spot, column: Int): DayOutlook? {
        val wanted = Instant.ofEpochSecond(dayLabels[column].toLong()).atZone(phone).toLocalDate()
        return rows[spot.id]?.firstOrNull { Instant.ofEpochSecond(it.date.toLong()).atZone(spot.zone).toLocalDate() == wanted }
    }

    fun isLocked(spot: Spot, column: Int): Boolean =
        isPlannerCellLocked(column, day(spot, column)?.date, spot.zone, isPro, Entitlements.freeDays)

    // Locked columns of the coming weekend: someone planning Saturday on a Wednesday looks
    // exactly here. Only the weekend that starts within the week, as one run of days; on a
    // Sunday the Saturday six days off is next weekend, not "this weekend".
    val lockedWeekend: List<Int> = if (isPro) emptyList() else {
        val weekend = (Entitlements.freeDays until horizon).filter {
            Instant.ofEpochSecond(dayLabels[it].toLong()).atZone(phone).dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        }
        val first = weekend.firstOrNull()
        if (first == null || first >= 6) emptyList() else weekend.filterIndexed { i, column -> column == first + i }
    }
    // True when any spot has a strong window on a locked weekend day. Says no more than that.
    val weekendLooksStrong = lockedWeekend.any { column -> spots.any { (day(it, column)?.index ?: 0.0) >= 65 } }
    val lockedContext = if (weekendLooksStrong) PaywallContext.WEEKEND else PaywallContext.DAYS

    // The single best spot-and-day in view.
    var best: Pair<Spot, DayOutlook>? = null
    for (spot in spots) for (column in 0 until horizon) {
        if (isLocked(spot, column)) continue
        val d = day(spot, column) ?: continue
        val index = d.index ?: continue
        if (best == null || index > (best.second.index ?: 0.0)) best = spot to d
    }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.planner), fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = Theme.readableWidth), verticalArrangement = Arrangement.spacedBy(Theme.gap)) {
                val bestWindow = best?.second?.window
                if (best != null && bestWindow != null) {
                    val (spot, d) = best
                    BiteCard(onClick = { onOpen(spot, d.date) }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            IndexGauge(bestWindow.meanIndex, 60.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(stringResource(R.string.best_in_view).uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.secondaryText)
                                Text(spot.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                // The time range stays in one piece; at large text sizes the type gives way.
                                val style = MaterialTheme.typography.bodyMedium
                                Text(
                                    "${fullDay(d.date, spot.zone)} · ${unbrokenTimeRange(clock(context, bestWindow.start, spot.zone), clock(context, bestWindow.end, spot.zone))}",
                                    style = style, color = colors.bite(bestWindow.meanIndex), maxLines = 2,
                                    autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.7f, maxFontSize = style.fontSize),
                                )
                            }
                            Icon(Icons.Filled.ChevronRight, null, tint = colors.secondaryText)
                        }
                    }
                }

                if (spots.isEmpty()) {
                    BiteCard { Text(stringResource(R.string.add_a_fishing_spot_from_the_map_tab_to_see_its_b), color = colors.secondaryText) }
                } else {
                    val cell = 46.dp
                    val gap = 6.dp
                    val nameWidth = 112.dp
                    // The day headers are two lines of text and grow with it.
                    val headerHeight = 34.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                    BiteCard(padding = 12.dp) {
                        // Spot names stay put on the left; the days scroll sideways under their headers.
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                                Spacer(Modifier.size(nameWidth, headerHeight))
                                for (spot in spots) {
                                    Box(Modifier.size(nameWidth, cell), contentAlignment = Alignment.CenterStart) {
                                        Text(spot.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(gap)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                    dayLabels.forEachIndexed { offset, date ->
                                        Column(Modifier.size(cell, headerHeight), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                            Text(weekdayShort(date, phone), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = if (offset == 0) colors.accent else colors.secondaryText, maxLines = 1)
                                            Text(dayOfMonth(date, phone), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = colors.primaryText)
                                        }
                                    }
                                }
                                for (spot in spots) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                        for (offset in 0 until horizon) {
                                            val d = day(spot, offset)
                                            val index = d?.index
                                            val shape = RoundedCornerShape(12.dp)
                                            val pro = stringResource(R.string.bitecurve_pro)
                                            when {
                                                isLocked(spot, offset) -> {
                                                    val weekend = offset in lockedWeekend
                                                    Box(
                                                        Modifier.size(cell).clip(shape).background(colors.well.copy(alpha = 0.6f))
                                                            .then(if (weekend) Modifier.border(1.5.dp, colors.accent.copy(alpha = 0.6f), shape) else Modifier)
                                                            .clickable { onPaywall(if (weekend) lockedContext else PaywallContext.DAYS) }
                                                            .clearAndSetSemantics { contentDescription = pro },
                                                        contentAlignment = Alignment.Center,
                                                    ) { Icon(Icons.Filled.Lock, null, Modifier.size(14.dp), tint = if (weekend) colors.accent else colors.secondaryText) }
                                                }

                                                d != null && index != null -> {
                                                    val isBest = best?.let { it.first.id == spot.id && it.second.date == d.date } ?: false
                                                    val description = "${spot.name}, ${fullDay(d.date, spot.zone)}"
                                                    val state = "${localDigits("${index.roundToInt()}")}, ${biteLabel(context, index)}"
                                                    Box(
                                                        Modifier.size(cell)
                                                            .then(if (isBest) Modifier.border(2.dp, colors.primaryText, shape) else Modifier)
                                                            .clip(shape)
                                                            .clickable { onOpen(spot, d.date) }
                                                            .clearAndSetSemantics { contentDescription = description; stateDescription = state },
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        // Solid, outlined, dashed or flat by step, with its shape: readable without colour.
                                                        // Inside the best day's outline, a little smaller.
                                                        val inset = if (isBest) 8.dp else 0.dp
                                                        ScoreTile(index, cell - inset, cell - inset)
                                                    }
                                                }

                                                else -> Box(Modifier.size(cell).clip(shape).background(colors.well.copy(alpha = 0.4f)), contentAlignment = Alignment.Center) {
                                                    Text(if (loaded) "–" else "", color = colors.secondaryText)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // Wraps rather than scrolls: the last step must not be cut off on a narrow phone.
                    FlowRow(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (sample in listOf(70.0, 57.0, 42.0, 20.0)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                BiteShape(sample)
                                Text(biteLabel(context, sample), style = MaterialTheme.typography.labelSmall, color = colors.secondaryText, maxLines = 1)
                            }
                        }
                    }
                    val withoutWeather = spots.filter { it.id in weatherless }
                    if (loaded && withoutWeather.isNotEmpty()) {
                        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Filled.NightsStay, null, Modifier.size(15.dp), tint = colors.secondaryText)
                            val note = stringResource(R.string.no_weather_data_sun_moon_and_tide_only)
                            Text(
                                if (withoutWeather.size == spots.size) note else "${withoutWeather.joinToString { it.name }}: $note",
                                style = MaterialTheme.typography.bodySmall, color = colors.secondaryText,
                            )
                        }
                    }
                    if (!isPro) {
                        if (weekendLooksStrong) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                BiteShape(65.0, 9.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.a_strong_bite_is_forecast_this_weekend), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.bite(65.0))
                            }
                        }
                        Button({ onPaywall(if (lockedWeekend.isEmpty()) PaywallContext.DAYS else lockedContext) }, Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.LockOpen, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                localDigits(stringResource(if (lockedWeekend.isEmpty()) R.string.unlock_all_10_days_with_bitecurve_pro else R.string.see_the_weekend_with_bitecurve_pro)),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                // The days are scored from Apple Weather forecasts: its mark and legal link.
                if (spots.isNotEmpty()) AppleWeatherAttribution(Modifier.padding(horizontal = 4.dp))
                Spacer(Modifier.height(0.dp))
            }
        }
    }
}
