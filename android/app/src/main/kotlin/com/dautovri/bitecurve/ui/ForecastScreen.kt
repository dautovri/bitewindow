package com.dautovri.bitecurve.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dautovri.bitecurve.BiteCurveApp
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.core.BiteWindow
import com.dautovri.bitecurve.core.Forecaster
import com.dautovri.bitecurve.core.ScorePoint
import com.dautovri.bitecurve.core.SpotContext
import com.dautovri.bitecurve.data.Forecast
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.data.nowSeconds
import com.dautovri.bitecurve.data.startOfDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun app(): BiteCurveApp = LocalContext.current.applicationContext as BiteCurveApp

/** What a spot card shows, worked out from one forecast. */
private class SpotSnapshot(
    val today: BiteWindow? = null,
    val tomorrow: BiteWindow? = null,
    /** Today's curve, for the small chart. */
    val points: List<ScorePoint> = emptyList(),
    val conditions: Conditions? = null,
    /** The forecast behind the card, for saying where its weather comes from. */
    val forecast: Forecast? = null,
    /** No forecast hour covers the rest of today (nothing saved, or a copy that has run out). */
    val todayWeatherless: Boolean = false,
)

private suspend fun snapshot(spot: Spot, context: SpotContext, forecast: Forecast): SpotSnapshot = withContext(Dispatchers.Default) {
    val now = nowSeconds()
    val today = startOfDay(now, spot.zone)
    val tomorrow = startOfDay(now, spot.zone, 1)
    val end = startOfDay(now, spot.zone, 2)
    val all = Forecaster.curve(context, forecast.hours, today, end, fillMissingWeather = true)
    val points = all.filter { it.time < tomorrow }
    SpotSnapshot(
        // Windows that already started more than one 15-minute step ago are over for today.
        today = Forecaster.bestWindow(points, notBefore = now - 900),
        tomorrow = Forecaster.bestWindow(all.filter { it.time >= tomorrow && it.time < end }),
        points = points,
        conditions = Conditions(now, forecast.hours, spot.latitude, spot.longitude, spot.zone),
        forecast = forecast,
        todayWeatherless = points.none { it.hasWeather },
    )
}

/** The Spots tab: one card per saved spot with today's index, best window and the weather now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForecastScreen(onAddSpot: () -> Unit, onOpen: (Spot) -> Unit, onPlanner: () -> Unit, onSettings: () -> Unit, onGuide: () -> Unit = {}) {
    val app = app()
    val data by app.store.data.collectAsStateWithLifecycle()
    val isPro by app.entitlements.isPro.collectAsStateWithLifecycle()
    val alertsOn by app.prefs.alertsEnabled.collectAsStateWithLifecycle()
    var alertsPromptAnswered by remember { mutableStateOf(app.prefs.alertsPromptAnswered) }
    val spots = data.spots
    /** The spot whose settings sheet is open (long-press menu or accessibility action). */
    var editingSpotId by remember { mutableStateOf<String?>(null) }
    // The cards fade and rise once, when the list first shows. One clock for all of them, so a
    // card scrolled to later is simply there.
    val entrance = rememberEntrance("home", Motion.ENTER, ready = spots.isNotEmpty())

    // A spot added, removed or changed: the alerts follow.
    LaunchedEffect(spots.joinToString { "${it.id}${it.name}${it.waterRaw}${it.speciesRaw}${it.waterTempC}${it.bankBearingDeg}${it.latitude}${it.longitude}" }) {
        delay(4000)
        com.dautovri.bitecurve.alerts.BiteAlerts.reschedule(app)
    }
    Scaffold(
        containerColor = Theme.colors.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.spots), fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onPlanner) { Icon(Icons.Filled.CalendarMonth, stringResource(R.string.planner), tint = Theme.colors.accent) }
                    IconButton(onAddSpot) { Icon(Icons.Filled.Add, stringResource(R.string.add_spot), tint = Theme.colors.accent) }
                    IconButton(onGuide) { Icon(FishGlyph, stringResource(R.string.fish_guide), tint = Theme.colors.accent) }
                    IconButton(onSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.settings), tint = Theme.colors.accent) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Theme.colors.background),
            )
        },
    ) { padding ->
        if (spots.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.Place, null, Modifier.size(48.dp), tint = Theme.colors.secondaryText)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.no_spots_yet), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Theme.colors.primaryText)
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.add_a_fishing_spot_from_the_map_tab_to_see_its_b),
                    color = Theme.colors.secondaryText, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Button(onAddSpot) { Text(stringResource(R.string.add_your_first_spot)) }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(Theme.gap), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Once, to someone with a spot and no alerts: free for today and tomorrow, so not a paywall.
                if (!alertsOn && !alertsPromptAnswered) {
                    item(key = "alerts-prompt") {
                        Box(Modifier.widthIn(max = Theme.readableWidth)) { AlertsPromptCard { alertsPromptAnswered = true } }
                    }
                }
                items(spots, key = { it.id }) { spot ->
                    val rising = Modifier.graphicsLayer {
                        alpha = entrance.value
                        translationY = (1 - entrance.value) * Motion.RISE_DP.dp.toPx()
                    }
                    SpotCard(spot, data.isGuestSample(spot), isPro, onOpen = { onOpen(spot) }, onEdit = { editingSpotId = spot.id }, onDelete = { app.store.deleteSpot(spot.id) }, modifier = rising)
                }
                // The cards show Apple Weather data: its mark and legal link.
                item(key = "attribution") {
                    Box(Modifier.widthIn(max = Theme.readableWidth).fillMaxWidth()) { AppleWeatherAttribution(Modifier.padding(horizontal = 4.dp)) }
                }
            }
        }
    }
    editingSpotId?.let { id ->
        SpotEditSheet(id, onDismiss = { editingSpotId = null }, onDelete = { app.store.deleteSpot(id) })
    }
}

/** One spot on the Forecast tab. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SpotCard(spot: Spot, isSample: Boolean, isPro: Boolean, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    val app = app()
    val context = LocalContext.current
    val colors = Theme.colors
    val lastPrefetch by app.forecasts.lastPrefetch.collectAsStateWithLifecycle()
    var snapshot by remember(spot.id) { mutableStateOf(SpotSnapshot()) }
    var loaded by remember(spot.id) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmsDelete by remember { mutableStateOf(false) }
    /** The spot settings the card was last filled for. */
    var filledFor by remember { mutableStateOf<List<Any?>?>(null) }
    val quarter = quarterHour()

    LaunchedEffect(spot.id, spot.waterRaw, spot.speciesRaw, spot.waterTempC, spot.bankBearingDeg, spot.timeZoneId, lastPrefetch, quarter) {
        val service = app.forecasts
        // Saved forecast first, so the card fills at once with weak or no signal;
        // the network result (up to the 10 s timeout) replaces it.
        val saved = service.saved(spot.latitude, spot.longitude)
        // A card already filled for this spot stays as it is until the new answer is in.
        val settings = listOf(spot.waterRaw, spot.speciesRaw, spot.waterTempC, spot.bankBearingDeg, spot.timeZoneId)
        if (saved != null) {
            if (!loaded || filledFor != settings) snapshot = snapshot(spot, spot.context(service), saved)
            loaded = true
        } else if (snapshot.today == null) {
            // Nothing saved yet (a new spot): sun and moon alone until the weather is in, rather
            // than an empty card for as long as the requests take with a weak signal.
            // (LIVE here only keeps the status line away while loading; the real answer follows.)
            snapshot = snapshot(spot, spot.context(service), Forecast(emptyList(), Forecast.Source.LIVE))
        }
        val tide = if (spot.isSalt) service.tideStation(spot.latitude, spot.longitude) else null
        val forecast = service.forecast(spot.latitude, spot.longitude)
        // Shown at once, with its status, before the water request (which can take its full timeout).
        snapshot = snapshot(spot, spot.context(service).copy(tide = tide), forecast)
        loaded = true
        filledFor = settings
        // The water estimate feeds the score; the context is rebuilt once it is in.
        service.waterEstimate(spot.latitude, spot.longitude, spot.isSalt)
        snapshot = snapshot(spot, spot.context(service).copy(tide = tide), forecast)
        // Once the spot's zone is known the card redraws in it (the zone is one of the keys).
        com.dautovri.bitecurve.data.SpotTimeZone.resolveIfNeeded(context, app.store, spot)
    }

    val delete = stringResource(R.string.delete)
    val edit = stringResource(R.string.spot_edit_title)
    Box(modifier.widthIn(max = Theme.readableWidth)) {
        BiteCard(
            Modifier
                .clip(RoundedCornerShape(Theme.cardRadius))
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                .semantics { customActions = listOf(CustomAccessibilityAction(edit) { onEdit(); true }, CustomAccessibilityAction(delete) { confirmsDelete = true; true }) },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(spot.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
                        if (isSample) SampleSpotLabel()
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            WaterIcon(spot.isSalt, Modifier.size(15.dp))
                            Text("${spot.species.label(context)} · ${spot.water.label(context)}", style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText)
                        }
                    }
                    IndexGauge(snapshot.today?.meanIndex, 60.dp, entranceKey = "home:${spot.id}")
                }

                // The verdict first: today's window, with the day's shape (Pro) or tomorrow (free) beside it.
                FlowRow(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val window = snapshot.today
                    if (window != null) {
                        WindowPill(context, window, spot.zone)
                    } else {
                        // Sun and moon fill any gap in the weather, so a missing window means the day is nearly over.
                        Text(
                            stringResource(if (loaded) R.string.not_enough_forecast_left_for_today else R.string.loading),
                            style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText,
                        )
                    }
                    if (isPro) {
                        if (snapshot.points.size > 1) {
                            MiniCurve(snapshot.points, colors.bite(snapshot.today?.meanIndex), Modifier.weight(1f).widthIn(min = 96.dp).height(36.dp))
                        }
                    } else {
                        snapshot.tomorrow?.let { tomorrow ->
                            Row(
                                Modifier.background(colors.well, CircleShape).padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(stringResource(R.string.tomorrow), style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText)
                                Box(Modifier.size(8.dp).background(colors.bite(tomorrow.meanIndex), CircleShape))
                                Text(localDigits("${tomorrow.meanIndex.roundToInt()}"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
                            }
                        }
                    }
                }

                snapshot.conditions?.let { conditions ->
                    if (conditions.hour != null) {
                        Text(
                            stringResource(R.string.now).uppercase(), style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold, color = colors.secondaryText, modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    ConditionsGrid(conditions)
                    // Saved copy (and why), or no weather at all; nothing for a live forecast.
                    snapshot.forecast?.let { forecast ->
                        // A saved copy that no longer covers today: say what the score really rests on.
                        WeatherStatusNote(statusForecast(forecast, snapshot.todayWeatherless))
                    }
                }
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(
                text = { Text(edit) },
                leadingIcon = { Icon(Icons.Filled.Tune, null) },
                onClick = { menu = false; onEdit() },
            )
            DropdownMenuItem(
                text = { Text(delete) },
                leadingIcon = { Icon(Icons.Filled.Delete, null) },
                onClick = { menu = false; confirmsDelete = true },
            )
        }
        Spacer(Modifier.width(0.dp))
    }
    if (confirmsDelete) DeleteSpotDialog(onDismiss = { confirmsDelete = false }, onDelete = onDelete)
}
