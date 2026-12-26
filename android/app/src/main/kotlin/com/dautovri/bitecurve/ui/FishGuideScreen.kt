package com.dautovri.bitecurve.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.core.FishRegion
import com.dautovri.bitecurve.core.Origin
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.core.Terms
import com.dautovri.bitecurve.data.FishGuide
import java.text.Collator
import java.util.Locale

/** The guide photo of a fish without a painted side view, if it has one. */
@SuppressLint("DiscouragedApi")
fun Species.photo(context: Context): Int? {
    if (image() != null || this == Species.GENERAL) return null
    return photoIds.getOrPut(this) {
        val name = "guide_" + raw.replace(Regex("(?<!^)(?=[A-Z])"), "_").lowercase()
        context.resources.getIdentifier(name, "drawable", context.packageName)
    }.takeIf { it != 0 }
}

/** Looked up once per fish, not on every recomposition. */
private val photoIds = java.util.concurrent.ConcurrentHashMap<Species, Int>()

fun FishRegion.label(context: Context): String {
    // The system names the continents (UN M49 codes) in every language.
    fun continent(code: String) = java.util.Locale("", code).getDisplayCountry(context.resources.configuration.locales[0])
    return when (this) {
        FishRegion.NORTH_AMERICA -> context.getString(R.string.north_america)
        FishRegion.EUROPE -> context.getString(R.string.europe)
        FishRegion.AUSTRALIA -> context.getString(R.string.australia)
        FishRegion.ASIA -> continent("142")
        FishRegion.AFRICA -> continent("002")
        FishRegion.SOUTH_AMERICA -> continent("005")
    }
}

/** A fish's picture on a light tile: the painted side view, else the guide photo filling the tile. */
@Composable
fun SpeciesThumb(species: Species, width: Dp = 72.dp, height: Dp = 44.dp) {
    val context = LocalContext.current
    Box(
        // A light tile, so dark fish (perch, pike) still read in dark mode; a shade dimmer there.
        Modifier.size(width, height).clip(RoundedCornerShape(10.dp))
            .background(if (Theme.colors.isDark) Color(0xFFDCE6EC) else Color(0xFFEEF3F6)),
        contentAlignment = Alignment.Center,
    ) {
        val drawing = species.image()
        val photo = species.photo(context)
        when {
            drawing != null -> Image(painterResource(drawing), null, Modifier.padding(horizontal = 6.dp, vertical = 4.dp), contentScale = ContentScale.Fit)
            photo != null -> Image(painterResource(photo), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else -> FishIcon(Modifier.size(22.dp), tint = Color(0xFF475868))
        }
    }
}

/**
 * Every fish the app knows, with how to recognise it, where and when to find it and how to
 * catch it. Free: it is the guide, not the forecast. Opens at `start` when given.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FishGuideScreen(start: Species?, onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = Theme.colors
    val path = remember { mutableStateListOf<Species>().apply { start?.let { add(it) } } }
    BackHandler(path.isNotEmpty()) { path.removeAt(path.lastIndex) }
    val top = path.lastOrNull()
    if (top != null) {
        FishDetail(top, onBack = { path.removeAt(path.lastIndex) }, onOpen = { path.add(it) })
        return
    }

    var query by rememberSaveable { mutableStateOf("") }
    // Water and region stay as the angler left them, as on iPhone.
    val prefs = remember(context) { context.getSharedPreferences("fishguide", Context.MODE_PRIVATE) }
    var water by rememberSaveable { mutableStateOf(prefs.getString("water", null) ?: "all") }
    var regionRaw by rememberSaveable {
        mutableStateOf(prefs.getString("region", null) ?: FishRegion.fromRegionCode(Locale.getDefault().country)?.raw ?: "all")
    }
    LaunchedEffect(water, regionRaw) { prefs.edit().putString("water", water).putString("region", regionRaw).apply() }
    val region = FishRegion.entries.firstOrNull { it.raw == regionRaw }
    val entries = remember(context) { FishGuide.entries(context) }
    val collator = remember { Collator.getInstance() }
    val all = remember(entries) {
        Species.entries.filter { entries.containsKey(it.raw) }.sortedWith(compareBy(collator) { it.label(context) })
    }
    val shown = all.filter { s ->
        if (region != null && !s.regions.containsKey(region)) return@filter false
        if (water == "fresh" && s.habitat == Species.Habitat.SALT) return@filter false
        if (water == "salt" && s.habitat == Species.Habitat.FRESH) return@filter false
        val q = query.trim()
        q.isEmpty() || s.label(context).contains(q, true) || s.scientificName.contains(q, true) || s.displayName.contains(q, true)
    }
    var regionMenu by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.fish_guide), fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Column(Modifier.widthIn(max = Theme.readableWidth), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text(stringResource(R.string.search_fish)) },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        shape = RoundedCornerShape(Theme.cardRadius),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = colors.card, unfocusedContainerColor = colors.card),
                    )
                    val options = listOf("all" to R.string.all, "fresh" to R.string.freshwater, "salt" to R.string.saltwater)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        options.forEachIndexed { i, (key, title) ->
                            SegmentedButton(water == key, { water = key }, SegmentedButtonDefaults.itemShape(i, options.size)) { Text(stringResource(title), maxLines = 1) }
                        }
                    }
                    Box {
                        BiteCard(onClick = { regionMenu = true }, padding = 12.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Filled.Public, null, tint = colors.accent)
                                Text(stringResource(R.string.fish_of), Modifier.weight(1f), color = colors.primaryText)
                                Text(region?.label(context) ?: stringResource(R.string.all_regions), color = colors.accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        DropdownMenu(regionMenu, { regionMenu = false }) {
                            for (r in FishRegion.entries) DropdownMenuItem({ Text(r.label(context)) }, { regionRaw = r.raw; regionMenu = false })
                            DropdownMenuItem({ Text(stringResource(R.string.all_regions)) }, { regionRaw = "all"; regionMenu = false })
                        }
                    }
                }
            }
            items(shown, key = { it.raw }) { species ->
                Box(Modifier.widthIn(max = Theme.readableWidth)) {
                    BiteCard(onClick = { path.add(species) }, padding = 10.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SpeciesThumb(species)
                            Column(Modifier.weight(1f)) {
                                Text(species.label(context), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
                                Text(species.scientificName, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = colors.secondaryText)
                                if (region != null && species.regions[region] == Origin.INTRODUCED) {
                                    Text(stringResource(R.string.introduced), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = colors.secondaryText)
                                }
                            }
                            Icon(Icons.Filled.ChevronRight, null, tint = colors.secondaryText)
                        }
                    }
                }
            }
            item {
                Text(
                    stringResource(if (shown.isEmpty()) R.string.no_fish_match else R.string.names_and_conservation_status_from_wikidata_alwa),
                    Modifier.widthIn(max = Theme.readableWidth).padding(horizontal = 4.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.secondaryText,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FishDetail(species: Species, onBack: () -> Unit, onOpen: (Species) -> Unit) {
    val context = LocalContext.current
    val colors = Theme.colors
    val entry = remember(species) { FishGuide.entry(context, species) }
    val name = species.label(context)
    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { Text(name, fontWeight = FontWeight.Bold, maxLines = 1) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        if (entry == null) return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = Theme.readableWidth), verticalArrangement = Arrangement.spacedBy(Theme.gap)) {
                val drawing = species.image()
                val photo = species.photo(context)
                if (drawing != null) {
                    Box(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(Theme.cardRadius)).background(Color(0xFFEEF3F6)), contentAlignment = Alignment.Center) {
                        Image(painterResource(drawing), null, Modifier.padding(20.dp), contentScale = ContentScale.Fit)
                    }
                } else if (photo != null) {
                    Image(
                        painterResource(photo), stringResource(R.string.photo_of_x, name),
                        Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(Theme.cardRadius)), contentScale = ContentScale.Crop,
                    )
                }
                Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = colors.primaryText)
                    Text(entry.scientific, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = colors.secondaryText)
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Tag(stringResource(when (species.habitat) {
                            Species.Habitat.FRESH -> R.string.freshwater
                            Species.Habitat.SALT -> R.string.saltwater
                            else -> R.string.fresh_and_salt_water
                        }))
                        iucn(entry.iucn)?.let { Tag(stringResource(it)) }
                    }
                    Text(entry.summary, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge, color = colors.primaryText)
                }
                TemperatureCard(species)
                Section(stringResource(R.string.how_to_recognise_it), entry.identify)
                if (entry.lookAlikes.isNotEmpty()) {
                    BiteCard {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Heading(stringResource(R.string.easily_confused_with))
                            for (other in entry.lookAlikes) {
                                val otherSpecies = Species.fromRaw(other.id) ?: continue
                                Row(Modifier.fillMaxWidth().clickable { onOpen(otherSpecies) }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SpeciesThumb(otherSpecies, 60.dp, 38.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(otherSpecies.label(context), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
                                        Text(other.tell, style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
                                    }
                                    Icon(Icons.Filled.ChevronRight, null, tint = colors.secondaryText)
                                }
                            }
                        }
                    }
                }
                Section(stringResource(R.string.where_to_find_it), entry.where)
                Section(stringResource(R.string.when_to_fish), entry.`when`)
                if (entry.baits.isNotEmpty()) Bullets(stringResource(R.string.baits), entry.baits)
                if (entry.lures.isNotEmpty()) Bullets(stringResource(R.string.lures_and_flies), entry.lures)
                Section(stringResource(R.string.how_to_catch_it), entry.tactics)
                BiteCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Heading(stringResource(R.string.size))
                        val t = entry.lengthCm.typical
                        if (t.size == 2) Text(stringResource(R.string.usually_x_to_x, lengthText(t[0]), lengthText(t[1])), color = colors.primaryText)
                        Text(stringResource(R.string.largest_recorded_about_x, lengthText(entry.lengthCm.max)), color = colors.secondaryText)
                    }
                }
                Section(stringResource(R.string.on_the_table), entry.eating)
                if (entry.care.isNotBlank()) {
                    BiteCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Heading(stringResource(R.string.rules_and_care))
                            Text(entry.care, color = colors.primaryText)
                            Text(stringResource(R.string.limits_and_seasons_differ_by_state_and_country_c), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
                        }
                    }
                }
                BiteCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Heading(stringResource(R.string.range))
                        for (r in FishRegion.entries) {
                            val origin = species.regions[r] ?: continue
                            Row {
                                Text(r.label(context), Modifier.weight(1f), color = colors.primaryText)
                                Text(stringResource(if (origin == Origin.NATIVE) R.string.native_ else R.string.introduced), color = colors.secondaryText)
                            }
                        }
                    }
                }
                Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    entry.photoCredit?.let { credit ->
                        val text = stringResource(R.string.photo_x_x_wikimedia_commons, credit.author, credit.license)
                        val source = credit.source
                        Text(
                            text,
                            if (source != null) Modifier.clickable {
                                // A phone without a browser: the credit stays readable, nothing opens.
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source))) }
                            } else Modifier,
                            style = MaterialTheme.typography.bodySmall, color = if (source != null) colors.accent else colors.secondaryText,
                        )
                    }
                    Text(stringResource(R.string.names_and_conservation_status_wikidata_cc0), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
                }
            }
        }
    }
}

private fun iucn(code: String?): Int? = when (code) {
    "LC" -> R.string.least_concern
    "NT" -> R.string.near_threatened
    "VU" -> R.string.vulnerable
    "EN" -> R.string.endangered
    "CR" -> R.string.critically_endangered
    else -> null
}

/** Centimetres, or inches where the phone uses them. */
private fun lengthText(cm: Double): String =
    if (usesFahrenheit()) measure(cm / 2.54, android.icu.util.MeasureUnit.INCH, 0) else measure(cm, android.icu.util.MeasureUnit.CENTIMETER, 0)

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Theme.colors.primaryText, modifier = Modifier.semantics { heading() })
}

@Composable
private fun Tag(text: String) {
    Text(
        text, Modifier.background(Theme.colors.well, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Theme.colors.secondaryText,
    )
}

@Composable
private fun Section(title: String, text: String) {
    BiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading(title)
            Text(text, style = MaterialTheme.typography.bodyLarge, color = Theme.colors.primaryText)
        }
    }
}

@Composable
private fun Bullets(title: String, items: List<String>) {
    BiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading(title)
            for (item in items) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(6.dp).background(Theme.colors.accent, CircleShape))
                    Text(item, style = MaterialTheme.typography.bodyLarge, color = Theme.colors.primaryText)
                }
            }
        }
    }
}

/** How well the water temperature suits the fish: the curve the forecast scores it with. */
@Composable
private fun TemperatureCard(species: Species) {
    val colors = Theme.colors
    val p = species.thermal
    val low = maxOf(0.0, p.optimum - p.sigmaLow)
    BiteCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading(stringResource(R.string.water_temperature))
            Text(stringResource(R.string.feeds_best_near_x_slows_below_about_x_and_stops, temperature(p.optimum), temperature(low), temperature(p.criticalMax)), color = colors.primaryText)
            val accent = colors.accent
            val grid = colors.stroke
            Canvas(Modifier.fillMaxWidth().height(80.dp)) {
                val maxT = 40.0
                fun x(t: Double) = (t / maxT * size.width).toFloat()
                fun y(f: Double) = (size.height - f * size.height * 0.92).toFloat()
                for (t in listOf(0.0, 10.0, 20.0, 30.0)) drawLine(grid, Offset(x(t), 0f), Offset(x(t), size.height), 1f)
                val line = Path()
                var t = 0.0
                while (t <= maxT) {
                    val f = (Terms.thermal(t, species) + 1) / 2
                    if (t == 0.0) line.moveTo(x(t), y(f)) else line.lineTo(x(t), y(f))
                    t += 0.5
                }
                val area = Path().apply { addPath(line); lineTo(x(maxT), size.height); lineTo(0f, size.height); close() }
                drawPath(area, accent.copy(alpha = 0.18f))
                drawPath(line, accent, style = Stroke(width = 2.dp.toPx()))
            }
            // Each label starts under its grid line, as on iOS.
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().height(16.dp)) {
                for (t in listOf(0.0, 10.0, 20.0, 30.0)) {
                    Text(
                        temperature(t), Modifier.offset(x = maxWidth * (t / 40.0).toFloat() + 2.dp),
                        style = MaterialTheme.typography.labelSmall, color = colors.secondaryText,
                    )
                }
            }
            Text(stringResource(R.string.the_bite_forecast_scores_this_fish_with_this_cur), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
        }
    }
}
