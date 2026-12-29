package com.dautovri.bitecurve.map

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.ArrowCircleDown
import androidx.compose.material.icons.filled.ArrowCircleUp
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.billing.Entitlements
import com.dautovri.bitecurve.core.Astro
import com.dautovri.bitecurve.core.FishRanges
import com.dautovri.bitecurve.core.ScorePoint
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.data.Forecast
import com.dautovri.bitecurve.data.SampleSpotRule
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.ui.AppleWeatherAttribution
import com.dautovri.bitecurve.ui.BiteCard
import com.dautovri.bitecurve.ui.Factor
import com.dautovri.bitecurve.ui.FactorBreakdown
import com.dautovri.bitecurve.ui.FishIcon
import com.dautovri.bitecurve.ui.IndexGauge
import com.dautovri.bitecurve.ui.PaywallContext
import com.dautovri.bitecurve.ui.SpeciesThumb
import com.dautovri.bitecurve.ui.Theme
import com.dautovri.bitecurve.ui.Well
import com.dautovri.bitecurve.ui.app
import com.dautovri.bitecurve.ui.biteLabel
import com.dautovri.bitecurve.ui.clock
import com.dautovri.bitecurve.ui.dateAndTime
import com.dautovri.bitecurve.ui.label
import com.dautovri.bitecurve.ui.localDigits
import com.dautovri.bitecurve.ui.temperature
import com.dautovri.bitecurve.ui.unbrokenTimeRange
import com.dautovri.bitecurve.ui.weekdayShort
import com.dautovri.bitecurve.ui.windSpeed
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Whether a saved spot is this very water. */
fun Spot.isAt(water: WaterMapModel.Picked): Boolean = abs(latitude - water.latitude) < 0.0001 && abs(longitude - water.longitude) < 0.0001

/** The details of one tapped water, beside the map on a tablet and in a sheet on the phone. Port of WaterPanel.swift. */
@Composable
fun WaterPanel(model: WaterMapModel, onOpenSpot: (Spot) -> Unit, onPaywall: (PaywallContext) -> Unit, modifier: Modifier = Modifier) {
    when (val selection = model.selection) {
        is WaterMapModel.Selection.Water -> key(selection.water.latitude, selection.water.longitude) { WaterDetails(model, selection.water, onOpenSpot, onPaywall, modifier) }
        is WaterMapModel.Selection.Land -> LandNotice(model, selection, modifier)
        null -> {}
    }
}

@Composable
private fun LandNotice(model: WaterMapModel, land: WaterMapModel.Selection.Land, modifier: Modifier) {
    val colors = Theme.colors
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.map_no_water_here), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.primaryText)
        Text(
            localDigits(stringResource(if (land.isFar) R.string.map_no_water_far else R.string.map_water_only)),
            style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText, textAlign = TextAlign.Center,
        )
        if (!land.isFar) Button({ model.pickNearestWater(land) }) { Text(stringResource(R.string.map_go_to_water)) }
        // A pond too small for the map can still be a spot.
        TextButton({ model.pick(land.latitude, land.longitude, false, isPrecise = land.isPrecise) }) { Text(stringResource(R.string.map_use_point)) }
        TextButton(model::close) { Text(stringResource(R.string.close)) }
    }
}

@Composable
private fun WaterDetails(model: WaterMapModel, water: WaterMapModel.Picked, onOpenSpot: (Spot) -> Unit, onPaywall: (PaywallContext) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val colors = Theme.colors
    val isPro by app().entitlements.isPro.collectAsStateWithLifecycle()
    val point = water.days.pointAt(model.time)
    val living = remember(water.latitude, water.longitude, water.isSalt) { FishRanges.water(water.latitude, water.longitude, water.isSalt) }
    val hasTide = WaterMapModel.water(water.latitude, water.isSalt).hasTide(water.latitude, water.longitude)
    val ranked by produceState(emptyList<WaterMapModel.Ranked>(), water, model.time) {
        if (water.days.isEmpty()) return@produceState
        // Dragging the hour changes it many times a second; rank when it rests.
        delay(200)
        val time = model.time
        value = withContext(Dispatchers.Default) {
            WaterMapModel.rank(living.species, water.latitude, water.longitude, water.isSalt, water.hours, water.waterTemp, water.tide, time) { isActive }
        }
    }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IndexGauge(point?.index, 64.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    water.name ?: living.sea?.let { seaName(context, it) } ?: stringResource(if (water.isSalt) R.string.map_sea else R.string.freshwater),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.primaryText, modifier = Modifier.semantics { heading() },
                )
                Text(
                    listOfNotNull(
                        // Not twice, when the water has no name.
                        if (water.isSalt) stringResource(R.string.saltwater) else stringResource(R.string.freshwater).takeIf { water.name != null },
                        water.waterTemp?.let { "≈\u00A0" + temperature(it) },
                        // A saved spot is scored for its own fish, the colour around it for any: say which.
                        water.scoredFor.takeIf { it != Species.GENERAL }?.label(context),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText,
                )
                if (point != null) Text(biteLabel(context, point.index), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.bite(point.index))
                // When to go, before anything else about this water.
                if (water.days.isNotEmpty()) model.shownDay?.window?.let { window ->
                    val range = unbrokenTimeRange(clock(context, window.start, model.zone), clock(context, window.end, model.zone))
                    Row(
                        Modifier.clickable(role = Role.Button) { model.showTime(window.start + (window.end - window.start) / 2) }.heightIn(min = 32.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Schedule, null, Modifier.size(18.dp), tint = colors.accent)
                        Text(stringResource(R.string.map_best_hours, range, window.meanIndex.roundToInt()), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.accent)
                    }
                }
            }
            FilledTonalIconButton(model::close) { Icon(Icons.Filled.Close, stringResource(R.string.close)) }
        }
        SpotActions(model, water, onOpenSpot, onPaywall)
        if (point == null) {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        if (model.species != Species.GENERAL && model.species !in living.species) {
            Callout(Icons.Filled.Cancel, stringResource(R.string.map_not_in_water, model.species.label(context)))
        } else Verdict(point, hasTide)
        val day = water.days.firstOrNull { it.date == model.dayStart }
        TitledCard(stringResource(R.string.map_this_day)) {
            HourStrip(
                day?.points ?: emptyList(), model.nights, day?.window, model.dayStart, model.dayEnd, model.time, model.zone,
                if (isPro) null else ({ onPaywall(PaywallContext.CURVE) }), model::showTime, Modifier.fillMaxWidth().height(stripHeight(96)),
            )
        }
        TitledCard(stringResource(R.string.map_this_week)) { WeekColumns(model, water.days, isPro, onPaywall) }
        FishHere(model, water, living, ranked)
        if (isPro) BiteCard { FactorBreakdown(factors(water, point, hasTide)) }
        val note = water.forecast?.takeIf { !water.isLoading || it.hours.isNotEmpty() }?.let { forecast ->
            when {
                forecast.source == Forecast.Source.LIVE -> null
                forecast.hours.isEmpty() -> stringResource(R.string.map_no_forecast_yet)
                else -> stringResource(R.string.map_not_fresh, forecast.fetchedAt?.let { dateAndTime(context, it, model.zone) } ?: "–")
            }
        }
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
        AppleWeatherAttribution()
    }
}

@Composable
private fun factors(water: WaterMapModel.Picked, point: ScorePoint, hasTide: Boolean): List<Factor> {
    val c = point.contributions
    val hour = water.hours.minByOrNull { abs(it.time - point.time) }
    return buildList {
        add(Factor(stringResource(R.string.light), c.light, Icons.Filled.WbSunny))
        water.waterTemp?.let { add(Factor(stringResource(R.string.water_temperature), c.thermal, Icons.Filled.Thermostat, "≈ ${temperature(it)}")) }
        if (point.hasWeather) {
            add(Factor(stringResource(R.string.wind), c.wind, Icons.Filled.Air, hour?.let { windSpeed(it.windSpeedKmh) }))
            add(Factor(stringResource(R.string.pressure_trend), c.pressure, Icons.Filled.Speed))
        }
        add(Factor(stringResource(R.string.moon), c.solunar, moonPhase = Astro.moonPhaseAngle(point.time), southern = water.latitude < 0))
        if (hasTide) add(Factor(stringResource(if (water.tide == null) R.string.tide_moon_phase_estimate else R.string.tide), c.tide, Icons.Filled.Waves))
    }
}

/** Saves the water as a spot, or opens the spot already saved there. */
@Composable
private fun SpotActions(model: WaterMapModel, water: WaterMapModel.Picked, onOpenSpot: (Spot) -> Unit, onPaywall: (PaywallContext) -> Unit) {
    val context = LocalContext.current
    val app = app()
    val data by app.store.data.collectAsStateWithLifecycle()
    val unlimited by app.entitlements.hasUnlimitedSpots.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf<String?>(null) }
    var showZoomIn by rememberSaveable { mutableStateOf(false) }
    val saved = data.spots.firstOrNull { it.isAt(water) }
    // The welcome sample uses no free spot, and the first own water takes its place.
    val adding = SampleSpotRule.addingOwnSpot(data.sampleStates(), unlimited, Entitlements.freeSpotLimit)
    val isFull = adding is SampleSpotRule.Outcome.LimitReached
    Button(
        {
            when {
                saved != null -> { model.close(); onOpenSpot(saved) }
                isFull -> onPaywall(PaywallContext.SPOTS)
                !water.isPrecise -> showZoomIn = true
                else -> name = (water.name ?: water.town ?: FishRanges.water(water.latitude, water.longitude, water.isSalt).sea?.let { seaName(context, it) } ?: "").take(60)
            }
        },
        Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = saved != null || !water.isLoading || water.isPlaced,
    ) {
        Icon(if (saved != null) Icons.AutoMirrored.Filled.ArrowForward else Icons.Filled.Add, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (saved != null) R.string.map_open_spot else R.string.map_save_spot), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
    if (showZoomIn) {
        AlertDialog({ showZoomIn = false }, text = { Text(stringResource(R.string.zoom_in_first)) }, confirmButton = { TextButton({ showZoomIn = false }) { Text(stringResource(R.string.ok)) } })
    }
    name?.let { typed ->
        AlertDialog(
            { name = null }, title = { Text(stringResource(R.string.name_this_spot)) },
            text = {
                OutlinedTextField(
                    typed, { name = it.take(60) }, label = { Text(stringResource(R.string.name)) }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                )
            },
            confirmButton = {
                TextButton({
                    name = null
                    // Counted again: the number of spots can change while the prompt is open.
                    when (adding) {
                        is SampleSpotRule.Outcome.LimitReached -> onPaywall(PaywallContext.SPOTS)
                        is SampleSpotRule.Outcome.Add -> model.save(water, typed, adding.replacing)
                    }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton({ name = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun TitledCard(title: String, content: @Composable () -> Unit) {
    BiteCard(padding = 14.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Theme.colors.primaryText, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
private fun Callout(icon: ImageVector, text: String) {
    Well(Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp), tint = Theme.colors.accent)
            Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Theme.colors.primaryText)
        }
    }
}

/** What helps and what holds the bite back at the shown hour, in one line each. */
@Composable
private fun Verdict(point: ScorePoint, hasTide: Boolean) {
    val c = point.contributions
    val all = buildList {
        add(R.string.light to c.light)
        add(R.string.water_temperature to c.thermal)
        add(R.string.wind to c.wind)
        add(R.string.pressure_trend to c.pressure)
        add(R.string.moon to c.solunar)
        if (hasTide) add(R.string.tide to c.tide)
    }
    val best = all.maxBy { it.second }
    val worst = all.minBy { it.second }
    if (best.second > 0.02) Callout(Icons.Filled.ArrowCircleUp, stringResource(R.string.map_helped_by, stringResource(best.first)))
    if (worst.second < -0.02) Callout(Icons.Filled.ArrowCircleDown, stringResource(R.string.map_held_back_by, stringResource(worst.first)))
}

@Composable
private fun WeekColumns(model: WaterMapModel, days: List<WaterMapModel.ScoredDay>, isPro: Boolean, onPaywall: (PaywallContext) -> Unit) {
    val colors = Theme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 118.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        days.forEachIndexed { offset, day ->
            val isLocked = !isPro && offset >= Entitlements.freeDays
            val index = if (isLocked) null else day.window?.meanIndex
            val isSelected = day.date == model.dayStart
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (isSelected) colors.well else Color.Transparent)
                    .clickable(role = Role.Tab) { if (isLocked) onPaywall(PaywallContext.DAYS) else model.showDay(day.date) }
                    .semantics(mergeDescendants = true) { selected = isSelected }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (isLocked) Icon(Icons.Filled.Lock, stringResource(R.string.bitecurve_pro), Modifier.size(14.dp), tint = colors.secondaryText)
                else Text(index?.let { localDigits("${it.roundToInt()}") } ?: "–", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
                Box(
                    Modifier.fillMaxWidth().height(max(6.0, ((index ?: 15.0) - 15) * 0.9).dp)
                        .background(index?.let { WaterRamp.color(it) } ?: colors.secondaryText.copy(alpha = 0.3f), RoundedCornerShape(5.dp)),
                )
                Text(weekdayShort(day.date, model.zone), style = MaterialTheme.typography.labelSmall, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal, color = colors.primaryText, maxLines = 1)
            }
        }
    }
}

/** The names in the ranges file are English. */
private fun seaName(context: Context, name: String): String = when (name) {
    "Baltic Sea" -> R.string.map_sea_baltic
    "Black Sea" -> R.string.map_sea_black
    "Caspian Sea" -> R.string.map_sea_caspian
    "Mediterranean Sea" -> R.string.map_sea_mediterranean
    "Persian Gulf" -> R.string.map_sea_persian_gulf
    "Red Sea" -> R.string.map_sea_red
    "Sea of Marmara" -> R.string.map_sea_marmara
    "Western Baltic" -> R.string.map_sea_western_baltic
    else -> null
}?.let(context::getString) ?: name

/** The fish that live in this water, best suited to the shown hour first. */
@Composable
private fun FishHere(model: WaterMapModel, water: WaterMapModel.Picked, living: FishRanges.Water, ranked: List<WaterMapModel.Ranked>) {
    val colors = Theme.colors
    var showsAll by rememberSaveable { mutableStateOf(false) }
    TitledCard(stringResource(if (water.isSalt) R.string.map_fish_here else R.string.map_fish_area, living.species.size)) {
        if (living.species.isEmpty()) Text(stringResource(R.string.map_no_known_fish), style = MaterialTheme.typography.bodyMedium, color = colors.secondaryText)
        for (item in if (showsAll) ranked else ranked.take(5)) {
            FishRow(item.species, item.index, item.species == model.species) { model.choose(if (item.species == model.species) Species.GENERAL else item.species) }
        }
        if (ranked.size > 5) TextButton({ showsAll = !showsAll }) { Text(if (showsAll) stringResource(R.string.map_show_fewer) else stringResource(R.string.map_show_all, ranked.size)) }
        if (!water.isSalt && living.species.isNotEmpty()) Text(stringResource(R.string.map_not_every_water), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
        if (living.isUncertain) Uncertain()
    }
}

@Composable
private fun Uncertain() {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.AutoMirrored.Filled.HelpOutline, null, Modifier.size(16.dp), tint = Theme.colors.secondaryText)
        Text(stringResource(R.string.map_uncertain), style = MaterialTheme.typography.bodySmall, color = Theme.colors.secondaryText)
    }
}

@Composable
private fun FishRow(species: Species, index: Double?, isSelected: Boolean, onPick: () -> Unit) {
    val colors = Theme.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onPick).semantics(mergeDescendants = true) { selected = isSelected }.padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SpeciesThumb(species)
        Column(Modifier.weight(1f)) {
            Text(species.label(LocalContext.current), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
            Text(species.scientificName, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = colors.secondaryText)
        }
        if (isSelected) Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = colors.accent)
        IndexGauge(index, 38.dp)
    }
}

/** The list behind the fish chip: only fish that live in the area on screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LivingFishSheet(model: WaterMapModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val colors = Theme.colors
    val survey = model.survey
    val pick = { species: Species -> model.choose(species); onDismiss() }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.background) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Text(stringResource(R.string.map_fish_in_area), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.primaryText, modifier = Modifier.semantics { heading() })
            }
            item {
                val isAll = model.species == Species.GENERAL
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { pick(Species.GENERAL) }.semantics { selected = isAll }.heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FishIcon(Modifier.size(24.dp))
                    Text(stringResource(R.string.map_all_fish), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
                    if (isAll) Icon(Icons.Filled.Check, null, tint = colors.accent)
                }
            }
            for ((title, fish) in listOf((survey.sea to R.string.map_sea) to survey.seaFish, (null to R.string.map_lakes_rivers) to survey.freshFish)) {
                if (fish.isEmpty()) continue
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
                        Text(title.first?.let { seaName(context, it) } ?: stringResource(title.second), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.secondaryText)
                        Text(localDigits("${fish.size}"), style = MaterialTheme.typography.titleSmall, color = colors.secondaryText)
                    }
                }
                items(fish.sortedByDescending { model.ranked[it] ?: 0.0 }) { species -> FishRow(species, model.ranked[species], species == model.species) { pick(species) } }
                if (survey.isUncertain) item { Uncertain() }
            }
            if (survey.fishCount == 0) item { Text(stringResource(R.string.map_no_water_in_view), color = colors.secondaryText) }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
