package com.dautovri.bitecurve.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.core.WaterType
import com.dautovri.bitecurve.data.Spot

// The spot's own settings as a sheet (iOS `SpotEditSheet` / `SpotEditor`), opened from the
// spot card on the map and from the spots list on the Forecast tab.

/** The side of the water the angler stands on, as the bearing from open water to that bank. */
private val banks = listOf(
    0.0 to R.string.north_bank, 45.0 to R.string.northeast_bank, 90.0 to R.string.east_bank, 135.0 to R.string.southeast_bank,
    180.0 to R.string.south_bank, 225.0 to R.string.southwest_bank, 270.0 to R.string.west_bank, 315.0 to R.string.northwest_bank,
)

/**
 * Name, fish, water, bank and water temperature of one spot, saved as they change.
 * [onDelete] null hides delete; [onMove] null hides "Move to crosshair" (only the map has one).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotEditSheet(spotId: String, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null, onMove: (() -> Unit)? = null) {
    val app = app()
    val data by app.store.data.collectAsStateWithLifecycle()
    val spot = data.spots.firstOrNull { it.id == spotId }
    if (spot == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val fallbackName = stringResource(R.string.spot)
    // Done or swiped away: a spot never ends up without a name.
    val close = {
        app.store.updateSpot(spotId) { if (it.name.isBlank()) it.copy(name = fallbackName) else it.copy(name = it.name.trim()) }
        onDismiss()
    }
    var confirmsDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Theme.colors.background) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = Theme.readableWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Theme.gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.spot_edit_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Theme.colors.primaryText)
                    TextButton(close) { Text(stringResource(R.string.spot_edit_done), fontWeight = FontWeight.SemiBold) }
                }
                SpotEditor(spot)
                if (onMove != null) {
                    OutlinedButton(onMove, Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.MyLocation, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.spot_edit_move))
                    }
                    Text(stringResource(R.string.spot_edit_move_note), style = MaterialTheme.typography.bodySmall, color = Theme.colors.secondaryText)
                }
                if (onDelete != null) {
                    OutlinedButton(
                        { confirmsDelete = true }, Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.spot_edit_delete))
                    }
                }
            }
        }
    }
    if (confirmsDelete && onDelete != null) {
        DeleteSpotDialog(onDismiss = { confirmsDelete = false }, onDelete = { onDismiss(); onDelete() })
    }
}

/** Asked before any spot is deleted, wherever that starts. */
@Composable
fun DeleteSpotDialog(onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.spot_edit_delete_confirm)) },
        text = { Text(stringResource(R.string.spot_edit_trips_stay)) },
        confirmButton = {
            TextButton({ onDismiss(); onDelete() }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(R.string.spot_edit_delete))
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The editable fields of a spot in one card. */
@Composable
private fun SpotEditor(spot: Spot) {
    val app = app()
    val context = LocalContext.current
    val colors = Theme.colors
    val service = app.forecasts
    var waterReading by remember(spot.id) { mutableStateOf(spot.waterReading(service)) }
    LaunchedEffect(spot.id, spot.waterRaw, spot.waterTempC) {
        waterReading = spot.waterReading(service)
        service.waterEstimate(spot.latitude, spot.longitude, spot.isSalt)
        waterReading = spot.waterReading(service)
    }
    BiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val nameLabel = stringResource(R.string.name)
            var name by remember(spot.id) { mutableStateOf(spot.name) }
            EditorRow(nameLabel) {
                BasicTextField(
                    value = name,
                    onValueChange = { typed ->
                        name = typed.take(60)
                        app.store.updateSpot(spot.id) { it.copy(name = name) }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    textStyle = TextStyle(color = colors.accent, fontSize = 16.sp, textAlign = TextAlign.End),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.widthIn(min = 120.dp, max = 220.dp).padding(vertical = 10.dp).semantics { contentDescription = nameLabel },
                )
            }
            Hairline()
            EditorRow(stringResource(R.string.target_species)) {
                MenuPicker(stringResource(R.string.target_species), spot.species.label(context), speciesChoices(context, spot.water, com.dautovri.bitecurve.core.FishRegion.of(spot.latitude, spot.longitude), spot.species)) { picked ->
                    app.store.updateSpot(spot.id) { it.copy(speciesRaw = picked.raw) }
                }
            }
            Hairline()
            EditorRow(stringResource(R.string.water)) {
                MenuPicker(stringResource(R.string.water), spot.water.label(context), WaterType.entries.map { it to it.label(context) }) { picked ->
                    app.store.updateSpot(spot.id) { it.withWater(picked) }
                }
            }
            Hairline()
            // Wind blowing onto the bank you stand on scores higher than wind off it.
            EditorRow(stringResource(R.string.bank_you_fish_from)) {
                val notSet = stringResource(R.string.not_set)
                val current = banks.firstOrNull { it.first == spot.bankBearingDeg }?.let { stringResource(it.second) } ?: notSet
                val options: List<Pair<Double?, String>> = listOf<Pair<Double?, String>>(null to notSet) + banks.map { it.first to stringResource(it.second) }
                MenuPicker(stringResource(R.string.bank_you_fish_from), current, options) { picked ->
                    app.store.updateSpot(spot.id) { it.copy(bankBearingDeg = picked) }
                }
            }
            Hairline()
            // Kept as text while typing ("68." must not lose its dot); every valid state is
            // stored in °C at once, and an empty field goes back to the estimate.
            val before = remember(spot.id) { spot.waterTempC }
            var text by remember(spot.id) { mutableStateOf(spot.waterTempC?.let { number(toDisplayTemperature(it), 0, 1) } ?: "") }
            val prompt = waterReading?.takeIf { !it.isMeasured }?.let { "≈ " + number(toDisplayTemperature(it.tempC), 0) } ?: stringResource(R.string.optional)
            val fieldLabel = stringResource(R.string.water_temperature)
            EditorRow(fieldLabel) {
                Row(
                    Modifier.padding(vertical = 6.dp).background(colors.well, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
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
            val note = when (waterReading?.source) {
                com.dautovri.bitecurve.data.WaterReading.Source.SATELLITE -> R.string.estimated_from_noaa_satellite_sea_surface_data_t
                com.dautovri.bitecurve.data.WaterReading.Source.MODELLED -> R.string.estimated_from_the_last_30_days_of_air_temperatu
                com.dautovri.bitecurve.data.WaterReading.Source.MEASURED -> R.string.your_reading_clear_the_field_to_go_back_to_the_e
                null -> null
            }
            if (note != null) Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
        }
    }
}

@Composable
private fun EditorRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Theme.colors.primaryText)
        content()
    }
}
