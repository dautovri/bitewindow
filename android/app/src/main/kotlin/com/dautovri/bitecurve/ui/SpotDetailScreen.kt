package com.dautovri.bitecurve.ui

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Air
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.billing.Entitlements
import com.dautovri.bitecurve.core.BiteWindow
import com.dautovri.bitecurve.core.CatchModel
import com.dautovri.bitecurve.core.Forecaster
import com.dautovri.bitecurve.core.ScorePoint
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.core.TideStation
import com.dautovri.bitecurve.core.WaterType
import com.dautovri.bitecurve.data.Forecast
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.data.Trip
import com.dautovri.bitecurve.data.WaterReading
import com.dautovri.bitecurve.data.livePressureSeries
import com.dautovri.bitecurve.data.nowSeconds
import com.dautovri.bitecurve.data.startOfDay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

private class DaySummary(
    val date: Double,
    val window: BiteWindow?,
    val points: List<ScorePoint>,
    /** A day past the free horizon: the date is real, the forecast is not shown. */
    val isLocked: Boolean = false,
) {
    /** No weather covered any part of the day: the score is sun, moon and tide only. */
    val weatherless: Boolean get() = points.none { it.hasWeather }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotDetailScreen(spotId: String, initialDay: Double?, onBack: () -> Unit, onPaywall: (PaywallContext) -> Unit, onTripStarted: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val colors = Theme.colors
    val data by app.store.data.collectAsStateWithLifecycle()
    val isPro by app.entitlements.isPro.collectAsStateWithLifecycle()
    val lastPrefetch by app.forecasts.lastPrefetch.collectAsStateWithLifecycle()
    val didOnboard by app.prefs.didOnboard.collectAsStateWithLifecycle()
    val houbyPromoDone by app.prefs.houbyPromoDone.collectAsStateWithLifecycle()
    val readings by app.pressureLog.samples.collectAsStateWithLifecycle()
    val spot = data.spots.firstOrNull { it.id == spotId }
    if (spot == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val hasTide = spot.water.hasTide(spot.latitude, spot.longitude)
    val service = app.forecasts
    val zone = spot.zone

    var forecast by remember { mutableStateOf<Forecast?>(null) }
    var tide by remember { mutableStateOf<TideStation?>(null) }
    /** The worker has answered for this place's tide (a station or "none"); false when it never could be asked. */
    var tideAnswered by remember { mutableStateOf(false) }
    /** False until the tide lookup has finished, so nothing claims "no tide data" while it runs. */
    var tideLoaded by remember { mutableStateOf(!spot.isSalt) }
    /** The day the screen explains; null means today. */
    var selectedDay by rememberSaveable { mutableStateOf(initialDay) }
    /** Where the water temperature in the score comes from; set again when an estimate arrives. */
    var waterReading by remember { mutableStateOf(spot.waterReading(service)) }

    // Also when forecasts are downloaded again while this screen is open.
    val quarter = quarterHour()
    LaunchedEffect(lastPrefetch, quarter) {
        // Saved forecast first, so the screen fills at once with weak or no signal.
        if (forecast == null) forecast = service.saved(spot.latitude, spot.longitude)
        forecast = service.forecast(spot.latitude, spot.longitude)
        // In case this screen opened before the card on the Forecast tab had asked.
        com.dautovri.bitecurve.data.SpotTimeZone.resolveIfNeeded(context, app.store, spot)
    }
    // Again after a prefetch: the screen may have opened before the signal came back.
    LaunchedEffect(spot.waterRaw, spot.waterTempC, lastPrefetch) {
        waterReading = spot.waterReading(service)
        // A water just changed to salt has not been asked about yet.
        if (spot.isSalt && tide == null && !tideAnswered) tideLoaded = false
        // Tide first: a saved answer comes from disk at once, before the water request can time out.
        tide = if (spot.isSalt) service.tideStation(spot.latitude, spot.longitude) else null
        tideAnswered = spot.isSalt && service.tideAnswerSaved(spot.latitude, spot.longitude)
        tideLoaded = true
        service.waterEstimate(spot.latitude, spot.longitude, spot.isSalt)
        waterReading = spot.waterReading(service)
    }

    // While a trip runs here, the phone barometer stands in for the forecast pressure trend.
    val tripStart = data.activeTripAt(spot)?.startedAt
    val usePhonePressure by app.prefs.livePressure.collectAsStateWithLifecycle()
    val livePressure = remember(forecast, readings, tripStart, usePhonePressure) {
        livePressureSeries(forecast?.hours ?: emptyList(), readings, tripStart.takeIf { usePhonePressure })
    }

    // Free: today and tomorrow, then locked dates. Pro: the full 10-day horizon.
    val days by produceState(emptyList<DaySummary>(), forecast, tide, isPro, spot.timeZoneId, spot.waterRaw, spot.speciesRaw, spot.bankBearingDeg, waterReading, livePressure, quarter) {
        val f = forecast ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val now = nowSeconds()
            val today = startOfDay(now, zone)
            val count = if (isPro) Entitlements.horizonDays else Entitlements.freeDays
            val end = startOfDay(now, zone, count.toLong())
            val spotContext = spot.context(service).copy(tide = if (spot.isSalt) tide else null)
            val points = Forecaster.curve(spotContext, f.hours, today, end, pressure = livePressure, fillMissingWeather = true)
            // Today's window starts no earlier than now; the curve still covers the whole day.
            val cutoff = now - 900
            val out = points.groupBy { startOfDay(it.time, zone) }.filter { it.key < end }
                .map { (day, list) -> DaySummary(day, Forecaster.bestWindow(list, notBefore = if (day == today) cutoff else null), list) }
                .sortedBy { it.date }.toMutableList()
            if (!isPro) {
                for (offset in Entitlements.freeDays until Entitlements.horizonDays) {
                    out.add(DaySummary(startOfDay(now, zone, offset.toLong()), null, emptyList(), isLocked = true))
                }
            }
            out
        }
    }
    val day = days.firstOrNull { !it.isLocked && it.date == selectedDay } ?: days.firstOrNull()
    val multiplier = data.catchMultiplier(spot)
    val tripCount = data.fittedTrips(spot).size

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(spot.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // The welcome sample says so under its name.
                        if (data.isGuestSample(spot)) Text(stringResource(R.string.sample_spot), style = MaterialTheme.typography.labelMedium, color = colors.secondaryText)
                    }
                },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close)) } },
                actions = {
                    val window = day?.window
                    if (day != null && window != null) {
                        IconButton({
                            val card = ShareCard.Forecast(spot.name, day.date, window, zone)
                            app.scope.launch { ShareSender.send(context, app.scope, card) }
                        }) { Icon(Icons.Filled.Share, stringResource(R.string.share), tint = colors.accent) }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        // Above the keyboard, or it would cover the water temperature being typed.
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = Theme.readableWidth).padding(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Theme.gap)) {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val shown = days.filter { !it.isLocked }
                    StatusBanner(forecast?.let { statusForecast(it, shown.isNotEmpty() && shown.all { d -> d.weatherless }) })
                    if (livePressure != null) Note(Icons.Filled.Speed, stringResource(R.string.pressure_trend_from_your_phone_s_barometer))
                }

                if (days.isNotEmpty()) {
                    DayStrip(days.map { StripDay(it.date, it.window?.meanIndex, it.isLocked) }, day?.date, zone) { tapped ->
                        if (tapped.isLocked) onPaywall(PaywallContext.DAYS) else selectedDay = tapped.date
                    }
                }

                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(Theme.gap)) {
                    if (day != null) {
                        val isToday = day.date == startOfDay(nowSeconds(), zone)
                        // The moment a day's readings describe: the middle of its best window, now
                        // for today without one, otherwise midday.
                        val moment = day.window?.let { it.start + (it.end - it.start) / 2 } ?: if (isToday) nowSeconds() else day.date + 12 * 3600
                        val conditions = remember(day.date, moment, forecast) {
                            Conditions(moment, forecast?.hours ?: emptyList(), spot.latitude, spot.longitude, zone)
                        }

                        // Mean weighted contribution of each active factor over the window, with the reading behind it.
                        val factors: List<Factor>? = day.window?.let { w ->
                            val inside = day.points.filter { it.time >= w.start && it.time <= w.end }
                            if (inside.isEmpty()) return@let null
                            fun mean(pick: (ScorePoint) -> Double) = inside.sumOf(pick) / inside.size
                            buildList {
                                add(Factor(stringResource(R.string.light), mean { it.contributions.light }, Icons.Filled.WbSunny, conditions.cloud))
                                waterReading?.let { water ->
                                    // "≈" marks an estimate.
                                    val degrees = temperature(water.tempC)
                                    add(Factor(stringResource(R.string.water_temperature), mean { it.contributions.thermal }, Icons.Filled.Thermostat, if (water.isMeasured) degrees else "≈ $degrees"))
                                }
                                if (!day.weatherless) {
                                    add(Factor(stringResource(R.string.wind), mean { it.contributions.wind }, Icons.Filled.Air, conditions.wind))
                                    add(Factor(stringResource(R.string.pressure_trend), mean { it.contributions.pressure }, Icons.Filled.Speed, conditions.pressure, conditions.pressureTrend))
                                }
                                add(Factor(stringResource(R.string.moon), mean { it.contributions.solunar }, moonPhase = conditions.moonPhaseAngle, southern = conditions.southern))
                                // Without a station the tide term still counts: the moon phase stands in for spring and neap tides.
                                if (hasTide) {
                                    val reading = if (tide == null && tideLoaded) stringResource(R.string.moon_phase_estimate) else null
                                    add(Factor(stringResource(R.string.tide), mean { it.contributions.tide }, Icons.Filled.Waves, reading))
                                }
                            }
                        }

                        // The day's index and best window, the curve, and the expected catch.
                        BiteCard {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                // Away from the phone's own zone, say whose clock the times are on.
                                val suffix = if (zone.rules.getOffset(Instant.ofEpochSecond(day.date.toLong())) ==
                                    ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(day.date.toLong()))) "" else " · ${zoneAbbreviation(day.date, zone)}"
                                Text(fullDay(day.date, zone) + suffix, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.secondaryText)
                                val window = day.window
                                if (window != null) {
                                    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                        IndexGauge(window.meanIndex, 76.dp, entranceKey = "dial:${spot.id}")
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(stringResource(R.string.best_window), style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText)
                                            Text(
                                                timeRangeBreakingAfterDash(clock(context, window.start, zone), clock(context, window.end, zone)),
                                                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.primaryText, maxLines = 2,
                                            )
                                            Text(biteLabel(context, window.meanIndex), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.bite(window.meanIndex))
                                        }
                                    }
                                } else {
                                    Text(stringResource(if (isToday) R.string.not_enough_forecast_left_for_today else R.string.no_forecast), color = colors.secondaryText)
                                }

                                // The banner at the top already says so when there is no weather at all.
                                if (day.weatherless && forecast?.hours?.isEmpty() == false) {
                                    Note(Icons.Filled.NightsStay, stringResource(R.string.no_weather_data_sun_moon_and_tide_only))
                                }

                                val dayEnd = startOfDay(day.date + 3600, zone, 1)
                                // Today's curve is free: it shows what the index is made of. Other days' curves and the tide curve are Pro.
                                if (isPro || isToday) {
                                    BiteCurveChart(
                                        day.points, day.window, spot.latitude, spot.longitude, zone, Modifier.height(190.dp),
                                        entranceKey = "curve:${spot.id}",
                                    )
                                } else {
                                    // The day's real frame (daylight, best window) with the curve withheld, never a made-up one.
                                    Box(Modifier.clip(RoundedCornerShape(14.dp)).clickable { onPaywall(PaywallContext.CURVE) }, contentAlignment = Alignment.Center) {
                                        BiteCurveChart(emptyList(), day.window, spot.latitude, spot.longitude, zone, Modifier.height(170.dp), domain = day.date..dayEnd)
                                        Row(
                                            Modifier.padding(horizontal = 24.dp)
                                                .background(colors.card.copy(alpha = 0.92f), RoundedCornerShape(14.dp))
                                                .border(1.dp, colors.stroke, RoundedCornerShape(14.dp))
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(Icons.Filled.Lock, null, Modifier.size(16.dp), tint = colors.primaryText)
                                            Text(
                                                localDigits(stringResource(R.string.unlock_hourly_curve_tide_curve_expected_catch_an)),
                                                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = colors.primaryText,
                                            )
                                        }
                                    }
                                }

                                if (window != null) {
                                    factors?.let { HelpsHurts(it) }
                                    Hairline()
                                    // Pro: the number, with the personal multiplier it includes. Free: the label and a lock.
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FishIcon(Modifier.size(18.dp))
                                        Text(stringResource(R.string.expected_fish_in_window), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.primaryText)
                                        if (isPro) {
                                            if (tripCount > 0) {
                                                val rate = stringResource(R.string.your_catch_rate_here)
                                                Text(
                                                    "×${number(multiplier.mean, 2)}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.secondaryText,
                                                    modifier = Modifier.background(colors.well, CircleShape).padding(horizontal = 7.dp, vertical = 3.dp)
                                                        .clearAndSetSemantics { contentDescription = "$rate ${number(multiplier.mean, 2)}" },
                                                )
                                            }
                                            val fish = CatchModel.expectedCatch(day.points, window.start, window.end) * multiplier.mean
                                            Text(number(fish, 1), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.primaryText)
                                        } else {
                                            val plans = stringResource(R.string.see_pro_plans)
                                            Box(
                                                Modifier.size(34.dp).clip(CircleShape).background(colors.well).clickable { onPaywall(PaywallContext.FACTORS) }
                                                    .clearAndSetSemantics { contentDescription = plans },
                                                contentAlignment = Alignment.Center,
                                            ) { Icon(Icons.Filled.Lock, null, Modifier.size(15.dp), tint = colors.primaryText) }
                                        }
                                    }
                                }
                            }
                        }

                        // The weather, sun and moon in the middle of the best window (now, without one).
                        BiteCard {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (conditions.hour != null) {
                                    // The readings are for the middle of the window, not for now.
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Icon(Icons.Filled.Schedule, null, Modifier.size(14.dp), tint = colors.secondaryText)
                                        Text(clock(context, moment, zone), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.secondaryText)
                                    }
                                }
                                ConditionsGrid(conditions)
                                if (conditions.hour != null) AppleWeatherAttribution()
                            }
                        }

                        // Everyone: the weather hour by hour. Pro: with each hour's bite index.
                        val dayEndTime = startOfDay(day.date + 3600, zone, 1)
                        val nowOnDay = if (isToday) nowSeconds() else null
                        val dayHours = remember(forecast, day.date) {
                            (forecast?.hours ?: emptyList()).filter { it.time >= day.date && it.time < dayEndTime }.sortedBy { it.time }
                        }
                        if (dayHours.isNotEmpty()) {
                            HourlyCard(dayHours, if (isPro) day.points else null, spot.latitude, spot.longitude, zone, nowOnDay)
                        }

                        // One tap from the forecast to the log, while no trip is running.
                        if (isToday && data.trips.none { it.isActive }) {
                            OutlinedButton(
                                {
                                    // Asked again at the tap: a second tap can land before this screen is gone.
                                    if (app.store.data.value.trips.none { it.isActive }) {
                                        app.store.addTrip(Trip(spotId = spot.id))
                                        app.scope.launch { com.dautovri.bitecurve.alerts.BiteAlerts.reschedule(app) }
                                    }
                                    onTripStarted()
                                },
                                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.start_trip_here), fontWeight = FontWeight.SemiBold)
                            }
                        }

                        val window = day.window
                        // Pro: every factor, on every day. Free: the two that move today's score most.
                        if ((isPro || isToday) && window != null) {
                            if (factors != null) {
                                if (isPro) {
                                    BiteCard { FactorBreakdown(factors) }
                                } else {
                                    BiteCard {
                                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                            FactorBreakdown(
                                                factors.sortedByDescending { kotlin.math.abs(it.value) }.take(2),
                                                stringResource(R.string.why_today_scores_x, window.meanIndex.roundToInt()),
                                            )
                                            Hairline()
                                            Row(
                                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPaywall(PaywallContext.FACTORS) }.padding(vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(Icons.Filled.Lock, null, Modifier.size(15.dp), tint = colors.accent)
                                                Text(stringResource(R.string.see_all_factors), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.accent)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val solunar = remember(day.date, spot.latitude, spot.longitude) { SolunarDay(day.date, dayEndTime, spot.latitude, spot.longitude) }
                        SolunarCard(solunar, zone, nowOnDay, southern = spot.latitude < 0)

                        // Everyone: tide times at saltwater spots, and where they come from.
                        val station = tide
                        if (hasTide && station != null) {
                            TideCard(station, day.date, dayEndTime, zone, nowOnDay, showsCurve = isPro) { onPaywall(PaywallContext.CURVE) }
                        } else if (hasTide) {
                            BiteCard {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (station != null) {
                                        val extremes = remember(station, day.date) { station.extremes(day.date, startOfDay(day.date + 3600, zone, 1)) }
                                        if (extremes.isNotEmpty()) {
                                            LabeledRow(stringResource(R.string.tides)) {
                                                Text(
                                                    extremes.joinToString("  ") { "${if (it.isHigh) "▲" else "▼"} ${clock(context, it.time, zone)}" },
                                                    style = MaterialTheme.typography.bodySmall, color = colors.primaryText, textAlign = TextAlign.End,
                                                )
                                            }
                                        }
                                        LabeledRow(stringResource(R.string.tide_station)) {
                                            Text(station.name, style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText, textAlign = TextAlign.End)
                                        }
                                    }
                                    val style = if (station != null) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
                                    Text(stringResource(tideNoteRes(station != null, tideLoaded, tideAnswered)), style = style, color = colors.secondaryText)
                                }
                            }
                        }

                        // The one-time Houby card, inline under a strong bite day's forecast.
                        if (SisterApp.offersOnSpot(SisterApp.isEnabled, day.window?.meanIndex, app.prefs.launchCount, didOnboard, houbyPromoDone, SisterApp.debugAnyWindow)) {
                            HoubySpotPromo(
                                onOpen = {
                                    app.prefs.setHoubyPromoDone()
                                    SisterApp.openListing(context)
                                },
                                onDismiss = { app.prefs.setHoubyPromoDone() },
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CardHeader(stringResource(R.string.your_record))
                        BiteCard {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    RecordTile(Icons.Filled.Flag, localDigits("$tripCount"), stringResource(R.string.trips_logged_here), Modifier.weight(1f))
                                    if (tripCount > 0) {
                                        RecordTile(FishGlyph, "×${number(multiplier.mean, 2)}", stringResource(R.string.your_catch_rate_here), Modifier.weight(1f))
                                    }
                                }
                                Text(
                                    localDigits(stringResource(if (tripCount == 0) R.string.log_trips_here_blank_ones_included_and_the_expec else R.string.relative_to_the_starting_estimate_it_moves_slowl)),
                                    style = MaterialTheme.typography.bodySmall, color = colors.secondaryText,
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CardHeader(stringResource(R.string.spot))
                        SpotSettingsCard(spot, waterReading)
                    }

                    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppleWeatherAttribution()
                        Text(stringResource(R.string.bite_windows_are_estimates_from_weather_sun_moon), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
                    }
                }
            }
        }
    }
}

/**
 * The line under the tide card. NOAA is named only when there is a station's data to credit;
 * "no station" only when the worker said so, otherwise it could not be asked.
 */
internal fun tideNoteRes(hasStation: Boolean, loaded: Boolean, answered: Boolean): Int = when {
    hasStation -> R.string.tide_predictions_from_noaa_harmonic_constants_no
    !loaded -> R.string.loading
    answered -> R.string.no_tide_station_found_near_this_spot_the_score_e
    else -> R.string.no_tide_data_here_moon_estimate
}

@Composable
private fun StatusBanner(forecast: Forecast?) {
    val colors = Theme.colors
    if (forecast == null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.loading_forecast), color = colors.secondaryText)
        }
    } else {
        WeatherStatusNote(forecast)
    }
}

@Composable
private fun Note(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, Modifier.size(15.dp), tint = Theme.colors.secondaryText)
        Text(text, style = MaterialTheme.typography.bodySmall, color = Theme.colors.secondaryText)
    }
}

@Composable
private fun LabeledRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Theme.colors.primaryText)
        Spacer(Modifier.weight(1f))
        content()
    }
}

/** A number with its label on a recessed tile. */
@Composable
private fun RecordTile(icon: ImageVector, value: String, label: String, modifier: Modifier = Modifier) {
    Well(modifier.semantics(mergeDescendants = true) {}) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(20.dp), tint = Theme.colors.accent)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Theme.colors.primaryText)
            Text(label, style = MaterialTheme.typography.labelMedium, color = Theme.colors.secondaryText)
        }
    }
}

/** A value that opens a menu of choices, like the pickers of the iOS spot card. */
@Composable
fun <T> MenuPicker(label: String, value: String, options: List<Pair<T, String>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(10.dp)).clickable { open = true }.padding(start = 8.dp, top = 6.dp, bottom = 6.dp)
                .semantics { contentDescription = label },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = Theme.colors.accent, textAlign = TextAlign.End)
            Icon(Icons.Filled.ArrowDropDown, null, tint = Theme.colors.accent)
        }
        DropdownMenu(open, { open = false }) {
            for ((option, name) in options) {
                DropdownMenuItem(text = { Text(name) }, onClick = { open = false; onPick(option) })
            }
        }
    }
}

/** Species, water, the bank fished from and the angler's own water temperature. */
@Composable
private fun SpotSettingsCard(spot: Spot, waterReading: WaterReading?) {
    val app = app()
    val context = LocalContext.current
    val colors = Theme.colors
    // The side of the water the angler stands on, as the bearing from open water to that bank.
    val banks = listOf(
        0.0 to R.string.north_bank, 45.0 to R.string.northeast_bank, 90.0 to R.string.east_bank, 135.0 to R.string.southeast_bank,
        180.0 to R.string.south_bank, 225.0 to R.string.southwest_bank, 270.0 to R.string.west_bank, 315.0 to R.string.northwest_bank,
    )
    BiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LabeledRow(stringResource(R.string.target_species)) {
                MenuPicker(stringResource(R.string.target_species), spot.species.label(context), speciesChoices(context, spot.water, spot.latitude, spot.longitude, spot.species)) { picked ->
                    app.store.updateSpot(spot.id) { it.copy(speciesRaw = picked.raw) }
                }
            }
            Hairline()
            LabeledRow(stringResource(R.string.water)) {
                MenuPicker(stringResource(R.string.water), spot.water.label(context), WaterType.entries.map { it to it.label(context) }) { picked ->
                    app.store.updateSpot(spot.id) { it.withWater(picked) }
                }
            }
            Hairline()
            // Wind blowing onto the bank you stand on scores higher than wind off it.
            LabeledRow(stringResource(R.string.bank_you_fish_from)) {
                val current = banks.firstOrNull { it.first == spot.bankBearingDeg }?.let { stringResource(it.second) } ?: stringResource(R.string.not_set)
                val options: List<Pair<Double?, String>> = listOf<Pair<Double?, String>>(null to stringResource(R.string.not_set)) + banks.map { it.first to stringResource(it.second) }
                MenuPicker(stringResource(R.string.bank_you_fish_from), current, options) { picked ->
                    app.store.updateSpot(spot.id) { it.copy(bankBearingDeg = picked) }
                }
            }
            Hairline()
            // The measured water temperature as the angler types it, in the unit the forecast
            // shows. Kept as text while typing ("68." must not lose its dot); every valid state
            // is stored in °C at once, and an empty field goes back to the estimate.
            val before = remember(spot.id) { spot.waterTempC }
            var text by remember(spot.id) { mutableStateOf(spot.waterTempC?.let { number(toDisplayTemperature(it), 0, 1) } ?: "") }
            val prompt = waterReading?.takeIf { !it.isMeasured }?.let { "≈ " + number(toDisplayTemperature(it.tempC), 0) } ?: stringResource(R.string.optional)
            val fieldLabel = stringResource(R.string.water_temperature)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(fieldLabel, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.primaryText)
                Row(
                    Modifier.background(colors.well, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BasicTextField(
                        value = text,
                        onValueChange = { typed ->
                            text = typed.take(6)
                            // Unreadable or out of range: back to the reading from before, not the "6" of a "68".
                            val celsius = if (text.isBlank()) null else parseWaterTemperature(text) ?: before
                            app.store.updateSpot(spot.id) { it.copy(waterTempC = celsius) }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = TextStyle(color = if (text.isBlank() || parseWaterTemperature(text) != null) colors.accent else MaterialTheme.colorScheme.error, fontSize = 16.sp, textAlign = TextAlign.End),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier.width(72.dp).semantics { contentDescription = fieldLabel },
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterEnd) {
                                if (text.isEmpty()) Text(prompt, color = colors.secondaryText, fontSize = 16.sp, maxLines = 1)
                                inner()
                            }
                        },
                    )
                    Text(temperatureSymbol(), color = colors.secondaryText)
                }
            }
            // Says where the temperature in the score comes from.
            val note = when (waterReading?.source) {
                WaterReading.Source.SATELLITE -> R.string.estimated_from_noaa_satellite_sea_surface_data_t
                WaterReading.Source.MODELLED -> R.string.estimated_from_the_last_30_days_of_air_temperatu
                WaterReading.Source.MEASURED -> R.string.your_reading_clear_the_field_to_go_back_to_the_e
                null -> null
            }
            if (note != null) Text(localDigits(stringResource(note)), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
        }
    }
}
