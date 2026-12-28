package com.dautovri.bitecurve.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.map.HourBar
import com.dautovri.bitecurve.map.LivingFishSheet
import com.dautovri.bitecurve.map.Place
import com.dautovri.bitecurve.map.WaterMapCanvas
import com.dautovri.bitecurve.map.WaterMapModel
import com.dautovri.bitecurve.map.WaterMapState
import com.dautovri.bitecurve.map.WaterPanel
import com.dautovri.bitecurve.map.WaterRamp
import com.dautovri.bitecurve.map.floating
import com.dautovri.bitecurve.map.isAt
import com.dautovri.bitecurve.map.pointAt
import com.dautovri.bitecurve.map.search
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Something the Map tab should do as soon as it is in front (from the welcome screen). */
enum class MapRequest { LOCATE, SEARCH }

private class Here(val latitude: Double, val longitude: Double)

private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** The phone's position once, for centring the map. The permission must already be granted. */
@Suppress("MissingPermission")
private fun currentLocation(context: Context, onResult: (Here?) -> Unit) {
    val manager = context.getSystemService(LocationManager::class.java)
    val providers = manager.getProviders(true)
    val last = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    if (last != null && System.currentTimeMillis() - last.time < 10 * 60_000) return onResult(Here(last.latitude, last.longitude))
    val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { it in providers }
        ?: return onResult(last?.let { Here(it.latitude, it.longitude) })
    val signal: android.os.CancellationSignal? = null
    // Permission or the provider can go away between the check and the call.
    runCatching { LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(context), androidx.core.util.Consumer<android.location.Location?> { location ->
        onResult((location ?: last)?.let { Here(it.latitude, it.longitude) })
    }) }.onFailure { onResult(null) }
}

/**
 * The app's map: it opens on coloured water, the hour strip repaints it, the fish chip lists only
 * fish that live in view, and any water opens its details. Port of WaterMapView.swift.
 */
@Composable
fun MapScreen(request: MapRequest?, onRequestHandled: () -> Unit, onOpenSpot: (Spot) -> Unit, onPaywall: (PaywallContext) -> Unit, onSettings: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val colors = Theme.colors
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    val model: WaterMapModel = viewModel()
    val map = remember { WaterMapState() }
    val data by app.store.data.collectAsStateWithLifecycle()
    val spots = data.spots
    val catches = remember(data) { data.catchPlaces().mapNotNull { (_, detail) -> detail.place } }
    val catchTotals = remember(data) { data.catchTotalsBySpot() }

    /** Where the map opens: as it was left, else at a saved spot, else the whole world. */
    val start = remember {
        app.prefs.mapCamera ?: app.store.data.value.spots.firstOrNull()?.let { listOf(it.latitude, it.longitude, WaterMapModel.NEAR_ZOOM) } ?: WORLD
    }
    var showFish by rememberSaveable { mutableStateOf(false) }
    var showLocationHelp by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    var here by remember { mutableStateOf<Here?>(null) }
    var barHeight by remember { mutableIntStateOf(0) }
    /** The last search came back empty, or did not come back. */
    var notFound by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    /** Set while the field shows the chosen place's name, which is not a new search. */
    var showingChoice by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }

    DisposableEffect(model) {
        model.mapName = map::waterName
        model.onMove = map::move
        onDispose { model.mapName = null; model.onMove = null }
    }
    LifecycleStartEffect(model) {
        model.activityChanged(true)
        onStopOrDispose { model.activityChanged(false) }
    }
    // A phone that never moved the map and has no spot: its own country, once.
    LaunchedEffect(Unit) {
        val country = Locale.getDefault().displayCountry
        if (start != WORLD || country.isEmpty() || request != null) return@LaunchedEffect
        val place = search(app, country).firstOrNull() ?: return@LaunchedEffect
        val now = map.region
        // Still where it opened; the map gives its centre back slightly rounded.
        if (now == null || abs(now.latitude - WORLD[0]) < 0.5 && abs(now.longitude - WORLD[1]) < 0.5) map.move(place.latitude, place.longitude, 5.0)
    }

    fun centerOnMe() {
        if (locating) return
        // Location switched off for the whole phone: no fix would ever come.
        if (!LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))) { showLocationHelp = true; return }
        locating = true
        currentLocation(context) { location ->
            locating = false
            if (location != null) {
                here = location
                map.move(location.latitude, location.longitude, WaterMapModel.NEAR_ZOOM)
            } else notice(context, R.string.catch_no_precise_position)
        }
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        // Refused: explain where to allow it; the first ask was the system's own prompt.
        if (granted.values.any { it }) centerOnMe() else showLocationHelp = true
    }
    fun locate() {
        focus.clearFocus()
        if (hasLocationPermission(context)) centerOnMe()
        else askLocation.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
    }
    // From the welcome screen: go to the phone's position, or open the search.
    LaunchedEffect(request, map.map) {
        if (request == null || map.map == null) return@LaunchedEffect
        when (request) {
            MapRequest.LOCATE -> locate()
            MapRequest.SEARCH -> runCatching { searchFocus.requestFocus() }
        }
        onRequestHandled()
    }

    // Suggestions while typing, a moment after the last key.
    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (showingChoice) return@LaunchedEffect
        notFound = false
        if (trimmed.length < 2) { results = emptyList(); return@LaunchedEffect }
        delay(400)
        results = search(app, trimmed)
        notFound = results.isEmpty()
    }
    fun choose(place: Place) {
        focus.clearFocus()
        showingChoice = true
        query = place.title
        results = emptyList()
        model.close()
        map.move(place.latitude, place.longitude, 10.5)
    }

    val lastPrefetch by app.forecasts.lastPrefetch.collectAsStateWithLifecycle()
    val indices by produceState(emptyMap<String, Double>(), spots, model.look, model.shownTime, model.answers, lastPrefetch) {
        value = model.indices(spots, lastPrefetch)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Room for the details beside the map: tablets and unfolded phones.
        val isWide = maxWidth >= 600.dp && maxHeight >= 500.dp
        // A phone on its side.
        val isShort = maxHeight < 450.dp
        val panelWidth = min(420.dp, maxOf(320.dp, maxWidth * 0.36f))
        val fullHeight = maxHeight
        val hasPanel = model.selection != null
        BackHandler(hasPanel) { model.close() }
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                WaterMapCanvas(
                    map, { model.look }, model.atlas, start, with(density) { barHeight.toDp() }, Modifier.fillMaxSize(),
                    onOnline = model::cameOnline,
                    onRegion = { region, zoom ->
                        if (zoom > WORLD[2] + 0.1) app.prefs.mapCamera = listOf(region.latitude, region.longitude, zoom)
                        model.regionChanged(region)
                    },
                    onTap = { latitude, longitude, kilometers -> if (isSearching) focus.clearFocus() else model.tapped(latitude, longitude, kilometers) },
                )
                Pins(map, model, spots, indices, catchTotals, catches, here) { focus.clearFocus(); model.open(it) }
                Column(Modifier.fillMaxSize().statusBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            SearchBar(query, { showingChoice = false; query = it }, searchFocus, Modifier.widthIn(max = 460.dp).onFocusChanged { isSearching = it.hasFocus }) {
                                results.firstOrNull()?.let(::choose)
                            }
                        }
                        MapButtons(locating, ::locate, { map.region?.let { model.tapped(it.latitude, it.longitude, 1.0) } }, onSettings)
                    }
                    when {
                        isSearching && results.isNotEmpty() -> Suggestions(results, ::choose)
                        notFound && query.isNotBlank() -> Text(
                            stringResource(R.string.place_not_found), style = MaterialTheme.typography.bodyMedium, color = colors.primaryText,
                            modifier = Modifier.floating(RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                        else -> Pills(model, isShort) { focus.clearFocus(); showFish = true }
                    }
                }
                // Without a forecast for a view this wide there are no days to show.
                if (!isSearching && model.shownDays.isNotEmpty()) {
                    HourBar(
                        model, isShort, onPaywall,
                        Modifier.align(Alignment.BottomStart).padding(12.dp).widthIn(max = if (isWide) 620.dp else Dp.Unspecified).fillMaxWidth()
                            .onSizeChanged { barHeight = it.height + with(density) { 12.dp.roundToPx() } },
                    )
                } else LaunchedEffect(Unit) { barHeight = 0 }
                if (!isWide && hasPanel) DetailSheet(fullHeight, model::close) { WaterPanel(model, onOpenSpot, onPaywall) }
            }
            if (isWide && hasPanel) {
                Box(Modifier.width(panelWidth).fillMaxHeight().background(colors.background).statusBarsPadding()) { WaterPanel(model, onOpenSpot, onPaywall) }
            }
        }
    }

    if (showFish) LivingFishSheet(model) { showFish = false }
    if (showLocationHelp) {
        AlertDialog(
            onDismissRequest = { showLocationHelp = false },
            title = { Text(stringResource(R.string.location_is_off_for_bitecurve)) },
            text = { Text(stringResource(R.string.allow_location_in_settings_to_centre_the_map_on)) },
            confirmButton = {
                TextButton({
                    showLocationHelp = false
                    // The app may, but the phone's own switch is off: that is another page.
                    val intent = if (hasLocationPermission(context)) Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    runCatching { context.startActivity(intent) }
                }) { Text(stringResource(R.string.open_settings)) }
            },
            dismissButton = { TextButton({ showLocationHelp = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Latitude, longitude and zoom of the whole world. */
private val WORLD = listOf(30.0, 10.0, 1.5)

/** Saved spots with the score of the shown hour, catches, the picked water and the phone's position. */
@Composable
private fun Pins(
    map: WaterMapState, model: WaterMapModel, spots: List<Spot>, indices: Map<String, Double>, catchTotals: Map<String, Int>,
    catches: List<Pair<Double, Double>>, here: Here?, onSpot: (Spot) -> Unit,
) {
    val picked = (model.selection as? WaterMapModel.Selection.Water)?.water
    // From the left edge in every language: screen points do not mirror.
    Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        here?.let { me ->
            map.toScreen(me.latitude, me.longitude)?.let { (x, y) ->
                Box(Modifier.pinAt(x, y, 9.dp).size(18.dp).shadow(3.dp, CircleShape).background(Color.White, CircleShape).padding(3.dp).background(Color(0xFF2563EB), CircleShape))
            }
        }
        for ((latitude, longitude) in catches) map.toScreen(latitude, longitude)?.let { (x, y) -> Box(Modifier.pinAt(x, y, 11.dp)) { CatchPin() } }
        for (spot in spots) map.toScreen(spot.latitude, spot.longitude)?.let { (x, y) ->
            // The open one shows the same number as its details.
            val index = picked?.takeIf { !it.isLoading && spot.isAt(it) }?.days?.pointAt(model.time)?.index ?: indices[spot.id]
            Box(Modifier.pinAt(x, y, 17.dp)) { SpotPin(spot.name, index, catchTotals[spot.id] ?: 0) { onSpot(spot) } }
        }
        // A saved spot has its own pin.
        if (picked != null && spots.none { it.isAt(picked) }) {
            map.toScreen(picked.latitude, picked.longitude)?.let { (x, y) -> Box(Modifier.pinAt(x, y, 17.dp)) { IndexPin(picked.days.pointAt(model.time)?.index) } }
        }
    }
}

/** Places the content so that the point `anchorY` below its top centre sits at (x, y). */
private fun Modifier.pinAt(x: Float, y: Float, anchorY: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(0, 0) { placeable.place((x - placeable.width / 2f).roundToInt(), (y - anchorY.toPx()).roundToInt()) }
}

@Composable
private fun IndexPin(index: Double?) {
    Box(
        Modifier.size(34.dp).shadow(4.dp, CircleShape).background(Color.White, CircleShape).padding(2.dp)
            .background(index?.let { WaterRamp.color(it) } ?: Theme.colors.accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        // Dark on the ramp's amber and green, where white would be hard to read.
        // The pin does not grow with the text size, so neither does the number in it.
        if (index != null) Text(localDigits("${index.roundToInt()}"), color = Color(0xFF0B1522), fontSize = with(LocalDensity.current) { 14.dp.toSp() }, fontWeight = FontWeight.Bold)
        else FishIcon(Modifier.size(16.dp), Color.White)
    }
}

/** A small fish marker where a single catch was made. */
@Composable
private fun CatchPin() {
    val label = stringResource(R.string.catch_title)
    Box(
        Modifier.size(22.dp).shadow(2.dp, CircleShape).background(Color.White, CircleShape).padding(1.5.dp)
            .background(Theme.colors.accent, CircleShape).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { FishIcon(Modifier.size(12.dp), if (Theme.colors.isDark) Theme.colors.onSolid else Color.White) }
}

/** Pin for a saved spot: its index at the shown hour, its name and the fish logged there. */
@Composable
private fun SpotPin(name: String, index: Double?, catches: Int, onClick: () -> Unit) {
    val colors = Theme.colors
    val state = listOfNotNull(
        index?.let { "${stringResource(R.string.bite_index)} ${localDigits("${it.roundToInt()}")}" },
        catches.takeIf { it > 0 }?.let { stringResource(R.string.fish_caught_x, it) },
    ).joinToString(", ")
    Column(
        Modifier.clickable(onClick = onClick, indication = null, interactionSource = null)
            .clearAndSetSemantics { contentDescription = name; stateDescription = state; role = Role.Button },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IndexPin(index)
        Row(
            Modifier.background(colors.card.copy(alpha = 0.94f), CircleShape).border(0.5.dp, colors.stroke, CircleShape).padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(name, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = colors.primaryText, maxLines = 1)
            if (catches > 0) {
                FishIcon(Modifier.size(10.dp), colors.accent)
                Text(localDigits("$catches"), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = colors.accent)
            }
        }
    }
}

/** What is chosen and what is known: the fish, the best hours, the best water, the state of the forecast. */
@Composable
private fun Pills(model: WaterMapModel, isRow: Boolean, onFish: () -> Unit) {
    val context = LocalContext.current
    val colors = Theme.colors
    val survey = model.survey
    val species = model.species
    val pills = @Composable {
        Row(
            Modifier.floating(CircleShape).clickable(role = Role.Button, onClick = onFish).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (species == Species.GENERAL) FishIcon(Modifier.size(22.dp)) else SpeciesThumb(species, 52.dp, 32.dp)
            // In a scrolling row there is no width to share out.
            Column(if (isRow) Modifier else Modifier.weight(1f, fill = false)) {
                Text(
                    if (species == Species.GENERAL) stringResource(R.string.map_all_fish) else species.label(context),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        !survey.hasWater -> stringResource(R.string.map_no_water_in_view)
                        species != Species.GENERAL && species !in survey.seaFish && species !in survey.freshFish -> stringResource(R.string.map_does_not_live_here)
                        survey.fishCount == 0 -> stringResource(R.string.loading)
                        else -> stringResource(R.string.map_fish_area, survey.fishCount)
                    },
                    style = MaterialTheme.typography.bodySmall, color = colors.secondaryText, maxLines = 1,
                )
            }
            Icon(Icons.Filled.ExpandMore, null, Modifier.size(18.dp), tint = colors.secondaryText)
        }
        // An open water shows its own best hours: here it would not say whose they are.
        if (model.selection !is WaterMapModel.Selection.Water) model.shownDay?.window?.let { window ->
            val range = unbrokenTimeRange(clock(context, window.start, model.zone), clock(context, window.end, model.zone))
            Pill(stringResource(R.string.map_best_hours, range, window.meanIndex.roundToInt()), Icons.Filled.Schedule, WaterRamp.color(window.meanIndex)) {
                model.showTime(window.start + (window.end - window.start) / 2)
            }
        }
        model.best?.let { best ->
            Pill(stringResource(R.string.map_best_nearby, best.index.roundToInt()), Icons.Filled.Place, WaterRamp.color(best.index)) { model.pick(best.latitude, best.longitude, best.isSalt, isPrecise = model.isClose) }
        }
        val since = model.offlineSince
        val saved = since?.let { stringResource(R.string.map_saved_forecast, dateAndTime(context, it, model.zone)) }
        val status = when (model.status) {
            WaterMapModel.Status.TOO_WIDE -> stringResource(R.string.map_zoom_in_forecast)
            WaterMapModel.Status.LOADING -> stringResource(R.string.map_loading_weather)
            WaterMapModel.Status.NO_WEATHER -> stringResource(R.string.map_no_forecast)
            WaterMapModel.Status.SOME_MISSING -> stringResource(R.string.map_some_missing)
            null -> saved
        }
        if (status != null) Pill(status, null, Color.Unspecified, null)
        if (saved != null && model.status == WaterMapModel.Status.SOME_MISSING) Pill(saved, null, Color.Unspecified, null)
    }
    // Beside each other on a short screen.
    if (isRow) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { pills() }
    else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { pills() }
}

@Composable
private fun Pill(text: String, icon: ImageVector?, tint: Color, onClick: (() -> Unit)?) {
    Row(
        Modifier.floating(CircleShape).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 44.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = tint)
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Theme.colors.primaryText)
    }
}

@Composable
private fun MapButtons(locating: Boolean, onLocate: () -> Unit, onCentre: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val colors = Theme.colors
    // The way to a water without a touch on the map: only while a screen reader or a switch is used.
    val manager = remember { context.getSystemService(AccessibilityManager::class.java) }
    fun isAssisted() = manager.isTouchExplorationEnabled ||
        manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { it.id.contains("switchaccess", ignoreCase = true) }
    var hasReader by remember { mutableStateOf(isAssisted()) }
    DisposableEffect(manager) {
        val touch = AccessibilityManager.TouchExplorationStateChangeListener { hasReader = isAssisted() }
        val any = AccessibilityManager.AccessibilityStateChangeListener { hasReader = isAssisted() }
        manager.addTouchExplorationStateChangeListener(touch)
        manager.addAccessibilityStateChangeListener(any)
        onDispose {
            manager.removeTouchExplorationStateChangeListener(touch)
            manager.removeAccessibilityStateChangeListener(any)
        }
    }
    Row(Modifier.floating(CircleShape)) {
        if (hasReader) IconButton(onCentre) { Icon(Icons.Filled.FilterCenterFocus, stringResource(R.string.map_use_centre), Modifier.size(22.dp), tint = colors.accent) }
        IconButton(onLocate) {
            if (locating) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.accent)
            else Icon(Icons.Filled.MyLocation, stringResource(R.string.my_location), Modifier.size(22.dp), tint = colors.accent)
        }
        IconButton(onSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.settings), Modifier.size(22.dp), tint = colors.accent) }
    }
}

@Composable
private fun Suggestions(results: List<Place>, onChoose: (Place) -> Unit) {
    val colors = Theme.colors
    Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().floating(RoundedCornerShape(14.dp))) {
        results.take(5).forEachIndexed { i, place ->
            if (i > 0) Hairline()
            Column(Modifier.fillMaxWidth().clickable { onChoose(place) }.padding(horizontal = 14.dp, vertical = 9.dp)) {
                Text(place.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.primaryText)
                if (place.subtitle.isNotEmpty()) Text(place.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
            }
        }
    }
}

/** Floating search field over the map. */
@Composable
private fun SearchBar(query: String, onChange: (String) -> Unit, focus: FocusRequester, modifier: Modifier, onSubmit: () -> Unit) {
    val colors = Theme.colors
    val hint = stringResource(R.string.search_lakes_rivers_bays)
    Row(
        modifier.floating(CircleShape).heightIn(min = 48.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.Search, null, Modifier.size(20.dp), tint = colors.secondaryText)
        BasicTextField(
            query, onChange, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = hint }, singleLine = true,
            textStyle = TextStyle(color = colors.primaryText, fontSize = 16.sp), cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            decorationBox = { inner ->
                Box {
                    if (query.isEmpty()) Text(hint, color = colors.secondaryText, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            IconButton({ onChange("") }, Modifier.size(32.dp)) { Icon(Icons.Filled.Cancel, stringResource(R.string.cancel), Modifier.size(20.dp), tint = colors.secondaryText) }
        }
    }
}

/**
 * The details over the lower part of the map on a phone, in three heights; the map above stays in
 * use. Dragged below the lowest it closes.
 */
@Composable
private fun DetailSheet(full: Dp, onClose: () -> Unit, content: @Composable () -> Unit) {
    val colors = Theme.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val stops = remember(full) { with(density) { listOf(min(250.dp, full * 0.6f).toPx(), (full * 0.62f).toPx(), (full * 0.94f).toPx()) }.distinct() }
    val height = remember(full) { Animatable(stops[0]) }
    fun drag(by: Float) { scope.launch { height.snapTo((height.value - by).coerceIn(0f, stops.last())) } }
    suspend fun settle(velocity: Float) {
        val now = height.value
        if (now < stops[0] * 0.7f || velocity > 1500 && now < stops[0]) return onClose()
        val target = when {
            velocity < -700 -> stops.firstOrNull { it > now } ?: stops.last()
            velocity > 700 -> stops.lastOrNull { it < now } ?: stops.first()
            else -> stops.minBy { abs(it - now) }
        }
        height.animateTo(target, Motion.spec(Motion.SELECT))
    }
    // Scrolling up first opens the sheet; at the top of the list, dragging down lowers it.
    val nested = remember(full) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0 || height.value >= stops.last()) return Offset.Zero
                drag(available.y)
                return Offset(0f, available.y)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                drag(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (height.value in stops) return Velocity.Zero
                settle(available.y)
                return available
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        Column(
            Modifier.widthIn(max = Theme.readableWidth).fillMaxWidth().height(with(density) { height.value.toDp() })
                .shadow(12.dp, shape).background(colors.background, shape).nestedScroll(nested),
        ) {
            val isOpen = height.value > stops[0] + 1
            val label = stringResource(if (isOpen) R.string.map_collapse else R.string.map_expand)
            Box(
                Modifier.fillMaxWidth().height(24.dp)
                    .draggable(rememberDraggableState(::drag), Orientation.Vertical, onDragStopped = { settle(it) })
                    .clickable { scope.launch { height.animateTo(if (isOpen) stops[0] else stops.last(), Motion.spec(Motion.SELECT)) } }
                    .semantics { contentDescription = label; role = Role.Button },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(36.dp, 4.dp).background(colors.secondaryText.copy(alpha = 0.4f), CircleShape)) }
            content()
        }
    }
}
