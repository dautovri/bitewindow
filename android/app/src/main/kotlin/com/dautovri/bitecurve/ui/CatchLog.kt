package com.dautovri.bitecurve.ui

import kotlinx.coroutines.isActive
import androidx.compose.foundation.layout.navigationBarsPadding
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.location.Location
import android.location.LocationManager
import android.media.ExifInterface
import android.net.Uri
import android.provider.Settings
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.location.LocationManagerCompat
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.data.CatchDetail
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.data.Trip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Catch photos, on the device only: `files/catch_photos/<detail id>.jpg`, at most 1600 px. */
object CatchPhotos {
    private val cache = LruCache<String, Bitmap>(48)

    private fun folder(context: Context) = File(context.filesDir, "catch_photos").apply { mkdirs() }

    fun file(context: Context, id: String) = File(folder(context), "$id.jpg")

    /**
     * The id a new picture is kept under while the editor is open. It takes the place of the saved
     * one only with Save, so neither Cancel nor a full disk can cost the photo that was there.
     */
    fun pendingId(id: String) = "$id.new"

    /** Save: the new picture becomes the catch's photo. */
    fun keepPending(context: Context, id: String): Boolean {
        val pending = file(context, pendingId(id))
        val kept = !pending.exists() || pending.renameTo(file(context, id))
        forget(id)
        return kept
    }

    private fun forget(id: String) = synchronized(cache) { cache.snapshot().keys.filter { it.startsWith(id) }.forEach { cache.remove(it) } }

    /** A fresh file the camera app may write into (shared through the FileProvider). */
    fun cameraTarget(context: Context): Pair<File, Uri> {
        val dir = File(context.cacheDir, "catch").apply { mkdirs() }
        val file = File(dir, "camera.jpg").apply { delete() }
        return file to FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    }

    /** Reads, upright-turns, shrinks and stores the picture. False when it could not be read. */
    suspend fun save(context: Context, source: Uri, id: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val longest = max(bounds.outWidth, bounds.outHeight)
            if (longest <= 0) return@runCatching false
            var sample = 1
            while (longest / (sample * 2) >= 1600) sample *= 2
            val decoded = resolver.openInputStream(source)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching false
            val rotation = resolver.openInputStream(source)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
            val scale = minOf(1f, 1600f / max(decoded.width, decoded.height))
            val matrix = Matrix().apply { postScale(scale, scale); postRotate(rotation) }
            val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            // Written aside and renamed when whole. Cancelled meanwhile: nothing is left behind.
            val temp = File.createTempFile("photo", null, context.cacheDir)
            try {
                val whole = temp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                (whole && isActive && temp.renameTo(file(context, id))).also { forget(id) }
            } finally {
                temp.delete()
            }
        }.getOrDefault(false)
    }

    fun remove(context: Context, id: String) {
        file(context, id).delete()
        synchronized(cache) { cache.snapshot().keys.filter { it.startsWith(id) }.forEach { cache.remove(it) } }
    }

    fun remove(context: Context, details: List<CatchDetail>) = details.forEach { remove(context, it.id) }

    /** Removes the photos of details the change dropped (a fish taken back, a trip deleted). */
    fun removeDropped(context: Context, before: Trip?, after: Trip?) {
        val kept = after?.details?.map { it.id }?.toSet() ?: emptySet()
        before?.details?.filter { it.id !in kept }?.let { remove(context, it) }
    }

    suspend fun thumbnail(context: Context, detail: CatchDetail, pixels: Int): Bitmap? {
        val key = "${detail.id}-${detail.photoVersion ?: 0}-$pixels"
        synchronized(cache) { cache.get(key) }?.let { return it }
        val bitmap = withContext(Dispatchers.IO) {
            val f = file(context, detail.id)
            if (!f.exists()) return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, bounds)
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= pixels) sample *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
        bitmap?.let { synchronized(cache) { cache.put(key, it) } }
        return bitmap
    }
}

/** Lengths and weights in the angler's units: inches and pounds in the US, else cm and kg. */
object CatchUnits {
    val isUS: Boolean get() = usesFahrenheit()

    private fun format(value: Double, unit: MeasureUnit, fraction: Int): String {
        val f = MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT,
            android.icu.text.NumberFormat.getInstance(Locale.getDefault()).apply { maximumFractionDigits = fraction; minimumFractionDigits = 0 })
        return f.format(Measure(value, unit))
    }

    fun length(cm: Double?): String? = cm?.let { if (isUS) format(it / 2.54, MeasureUnit.INCH, 1) else format(it, MeasureUnit.CENTIMETER, 1) }

    fun weight(kg: Double?): String? = kg?.let { if (isUS) format(it / 0.45359237, MeasureUnit.POUND, 2) else format(it, MeasureUnit.KILOGRAM, 2) }

    fun distance(meters: Double): String = if (isUS) {
        val feet = meters / 0.3048
        if (feet < 1000) format(feet.roundToInt().toDouble(), MeasureUnit.FOOT, 0) else (meters / 1609.344).let { format(it, MeasureUnit.MILE, if (it < 10) 1 else 0) }
    } else {
        if (meters < 1000) format(meters.roundToInt().toDouble(), MeasureUnit.METER, 0) else (meters / 1000).let { format(it, MeasureUnit.KILOMETER, if (it < 10) 1 else 0) }
    }

    val lengthSymbol: String get() = if (isUS) "in" else "cm"
    val weightSymbol: String get() = if (isUS) "lb" else "kg"

    /** A typed value in the shown unit to the stored one; null when empty, unreadable or out of range. */
    fun parse(text: String, factor: Double, range: ClosedFloatingPointRange<Double>): Double? {
        val value = parseNumber(text) ?: return null
        if (value <= 0) return null
        return (value * factor).takeIf { it in range }
    }

    fun parseLength(text: String) = parse(text, if (isUS) 2.54 else 1.0, 0.5..400.0)
    fun parseWeight(text: String) = parse(text, if (isUS) 0.45359237 else 1.0, 0.001..500.0)

    fun field(value: Double?, factor: Double): String =
        value?.let { v -> (v / factor).let { if (it == it.roundToInt().toDouble()) "${it.roundToInt()}" else "%.2f".format(Locale.ROOT, it).trimEnd('0').trimEnd('.') }.let(::localDigits).replace('.', java.time.format.DecimalStyle.of(Locale.getDefault()).decimalSeparator) } ?: ""

    fun lengthField(cm: Double?) = field(cm, if (isUS) 2.54 else 1.0)
    fun weightField(kg: Double?) = field(kg, if (isUS) 0.45359237 else 1.0)
}

fun CatchDetail.caption(context: Context): String? =
    listOfNotNull(speciesValue?.label(context), CatchUnits.length(lengthCm), if (lengthCm == null) CatchUnits.weight(weightKg) else null)
        .takeIf { it.isNotEmpty() }?.joinToString(" · ")

/** The photo of a noted fish, or a fish glyph when it has none. */
@Composable
fun CatchPhoto(detail: CatchDetail, modifier: Modifier = Modifier, pixels: Int = 360) {
    val context = LocalContext.current
    val image by produceState<Bitmap?>(null, detail.id, detail.photoVersion, detail.hasPhoto) {
        value = if (detail.hasPhoto) CatchPhotos.thumbnail(context, detail, pixels) else null
    }
    Box(modifier.background(Theme.colors.accent.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else FishIcon(Modifier.size(28.dp))
    }
}

/**
 * The noted fish of a trip as photo tiles, with a tile that adds one while the trip can take
 * another. Tapping a tile opens its editor.
 */
@Composable
fun CatchStrip(trip: Trip, spot: Spot?, newestFirst: Boolean, onSave: (CatchDetail) -> Unit, onRemove: (CatchDetail) -> Unit) {
    val context = LocalContext.current
    val colors = Theme.colors
    val zone = spot?.zone ?: ZoneId.systemDefault()
    // Saveable, so a rotation or theme change keeps the editor open with what was typed.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing: CatchDetail? = editingId?.let { id -> trip.details.firstOrNull { it.id == id } }
    var adding by rememberSaveable { mutableStateOf(false) }
    val entries = if (newestFirst) trip.details.reversed() else trip.details
    if (entries.isEmpty() && !trip.canAddCatchDetail) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (trip.canAddCatchDetail) item("add") {
            val label = stringResource(if (trip.isActive) R.string.catch_fish_with_photo else R.string.catch_add_details)
            Column(
                Modifier.width(84.dp).clip(RoundedCornerShape(12.dp)).clickable { adding = true }.semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)).background(colors.accent.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                    Icon(if (trip.isActive) Icons.Filled.CameraAlt else Icons.Filled.Add, null, tint = colors.accent)
                }
                Text(label, style = MaterialTheme.typography.labelSmall, color = colors.accent, maxLines = 2)
            }
        }
        items(entries, key = { it.id }) { detail ->
            val when_ = clock(context, detail.time, zone)
            val size = CatchUnits.length(detail.lengthCm) ?: CatchUnits.weight(detail.weightKg)
            val name = detail.speciesValue?.label(context)
            val description = listOfNotNull(detail.caption(context), when_).joinToString(", ")
            Column(
                Modifier.width(84.dp).clip(RoundedCornerShape(12.dp)).clickable { editingId = detail.id }
                    .semantics(mergeDescendants = true) { contentDescription = description },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                CatchPhoto(detail, Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)))
                Text(name ?: size ?: when_, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = colors.primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (name == null) (if (size == null) " " else when_) else listOfNotNull(size, when_).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall, color = colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (adding || editing != null) {
        CatchEditor(trip, spot, editing, onDismiss = { adding = false; editingId = null }, onSave = { onSave(it); adding = false; editingId = null },
            onRemove = { onRemove(it); adding = false; editingId = null })
    }
}

/** Precise location only: an approximate one (about 2 km) can never place a catch on the right bank. */
private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** One fresh position (a fix from the last two minutes counts). The permission must be granted. */
@Suppress("MissingPermission")
private fun oneShotLocation(context: Context, onResult: (Location?) -> Unit) {
    val manager = context.getSystemService(LocationManager::class.java) ?: return onResult(null)
    val providers = runCatching { manager.getProviders(true) }.getOrDefault(emptyList())
    val last = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    if (last != null && System.currentTimeMillis() - last.time < 2 * 60_000 && last.accuracy < 200) return onResult(last)
    // The fused provider blends GPS with Wi-Fi and works under a roof; GPS alone often times out there.
    val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { it in providers }
        ?: return onResult(null)
    val signal: android.os.CancellationSignal? = null
    // Permission or the provider can go away between the check and the call.
    runCatching { LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(context), androidx.core.util.Consumer<Location?> { location ->
        // As on iOS: worse than 200 m would put the pin on the wrong bank.
        onResult(location?.takeIf { it.accuracy <= 200 })
    }) }.onFailure { onResult(null) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatchEditor(trip: Trip, spot: Spot?, existing: CatchDetail?, onDismiss: () -> Unit, onSave: (CatchDetail) -> Unit, onRemove: (CatchDetail) -> Unit) {
    val context = LocalContext.current
    val colors = Theme.colors
    val scope = rememberCoroutineScope()
    // Opened afresh (not after a rotation): a picture left by an editor that was never closed goes.
    val id = rememberSaveable { (existing?.id ?: java.util.UUID.randomUUID().toString()).also { CatchPhotos.remove(context, CatchPhotos.pendingId(it)) } }
    val time = rememberSaveable { existing?.time ?: trip.nextDetailTime() }
    var species by rememberSaveable { mutableStateOf(existing?.species ?: if (existing == null) spot?.speciesRaw else null) }
    var length by rememberSaveable { mutableStateOf(CatchUnits.lengthField(existing?.lengthCm)) }
    var weight by rememberSaveable { mutableStateOf(CatchUnits.weightField(existing?.weightKg)) }
    var bait by rememberSaveable { mutableStateOf(existing?.bait ?: "") }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var released by rememberSaveable { mutableStateOf(existing?.released ?: false) }
    var hasPhoto by rememberSaveable { mutableStateOf(existing?.hasPhoto ?: false) }
    var photoVersion by rememberSaveable { mutableStateOf(existing?.photoVersion ?: 0) }
    var photoChanged by rememberSaveable { mutableStateOf(false) }
    var latitude by rememberSaveable { mutableStateOf(existing?.latitude) }
    var longitude by rememberSaveable { mutableStateOf(existing?.longitude) }
    /** The picture being read in. Save waits for it, or the fish would be stored without it; a rotation starts it again. */
    var incoming by rememberSaveable { mutableStateOf<String?>(null) }
    val lengthReadable = length.isBlank() || CatchUnits.parseLength(length) != null
    val weightReadable = weight.isBlank() || CatchUnits.parseWeight(weight) != null
    var locating by remember { mutableStateOf(false) }
    var noFix by remember { mutableStateOf(false) }
    var deniedAlert by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var speciesMenu by remember { mutableStateOf(false) }
    var cameraFile by remember { mutableStateOf<File?>(null) }

    fun locate() {
        locating = true; noFix = false
        oneShotLocation(context) { loc ->
            locating = false
            if (loc == null) noFix = true else { latitude = loc.latitude; longitude = loc.longitude }
        }
    }

    fun takePhotoFrom(uri: Uri) { incoming = uri.toString() }

    LaunchedEffect(incoming) {
        val source = incoming ?: return@LaunchedEffect
        if (CatchPhotos.save(context, Uri.parse(source), CatchPhotos.pendingId(id))) { hasPhoto = true; photoVersion += 1; photoChanged = true }
        else notice(context, R.string.photo_not_added)
        incoming = null
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Approximate alone is not enough; the Settings dialog explains where to turn on precise location.
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) locate() else deniedAlert = true
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        // The app may have been killed while the camera was open; the target path is fixed.
        val f = cameraFile ?: File(File(context.cacheDir, "catch"), "camera.jpg")
        if (ok && f != null) takePhotoFrom(Uri.fromFile(f))
    }
    val library = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { takePhotoFrom(it) } }

    // A new fish on a running trip is pinned where it was caught, once location was allowed.
    LaunchedEffect(Unit) {
        if (existing == null && trip.isActive && latitude == null && hasLocationPermission(context)) locate()
    }

    fun save() {
        if (!hasPhoto && photoChanged) {
            CatchPhotos.remove(context, CatchPhotos.pendingId(id))
            CatchPhotos.remove(context, id)
        } else if (photoChanged && !CatchPhotos.keepPending(context, id)) {
            notice(context, R.string.photo_not_added)
            return
        }
        onSave(
            CatchDetail(
                id = id, time = time, species = species,
                lengthCm = CatchUnits.parseLength(length), weightKg = CatchUnits.parseWeight(weight),
                bait = bait.trim(), note = note.trim(), hasPhoto = hasPhoto, released = released,
                photoVersion = photoVersion.takeIf { it > 0 }, latitude = latitude, longitude = longitude,
            ),
        )
    }

    fun cancel() {
        CatchPhotos.remove(context, CatchPhotos.pendingId(id))
        onDismiss()
    }

    Dialog(onDismissRequest = ::cancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
                TopAppBar(
                    title = { Text(stringResource(if (existing == null) R.string.catch_new_catch else R.string.catch_title)) },
                    navigationIcon = { TextButton(::cancel) { Text(stringResource(R.string.cancel)) } },
                    actions = { TextButton(::save, enabled = incoming == null && lengthReadable && weightReadable) { Text(stringResource(R.string.save), fontWeight = FontWeight.SemiBold) } },
                )
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)
                        .widthIn(max = Theme.readableWidth).align(Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Photo
                    val shown = CatchDetail(id = if (photoChanged) CatchPhotos.pendingId(id) else id, hasPhoto = hasPhoto, photoVersion = photoVersion)
                    if (hasPhoto) {
                        CatchPhoto(shown, Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(Theme.cardRadius)), pixels = 1200)
                    } else {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(Theme.cardRadius)).background(colors.accent.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.catch_no_photo_yet), color = colors.secondaryText)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton({
                            val (f, uri) = CatchPhotos.cameraTarget(context)
                            cameraFile = f
                            runCatching { camera.launch(uri) }
                        }, Modifier.weight(1f)) {
                            Icon(Icons.Filled.CameraAlt, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.catch_take_photo), maxLines = 1)
                        }
                        OutlinedButton({ library.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.weight(1f)) {
                            Icon(Icons.Filled.PhotoLibrary, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.catch_choose_photo), maxLines = 1)
                        }
                        if (hasPhoto) {
                            val removePhoto = stringResource(R.string.catch_remove_photo)
                            IconButton({ hasPhoto = false; photoChanged = true }, Modifier.semantics { contentDescription = removePhoto }) {
                                Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    Text(stringResource(R.string.catch_photos_stay_on_device), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)

                    // Species
                    Box {
                        val choices = if (spot == null) Species.entries.filter { it != Species.GENERAL }.sortedBy { it.label(context) }
                            else speciesChoices(context, spot.water, spot.latitude, spot.longitude, Species.fromRaw(species)).map { it.first }.filter { it != Species.GENERAL }
                        OutlinedTextField(
                            species?.let { Species.fromRaw(it)?.label(context) } ?: stringResource(R.string.catch_not_set), {},
                            Modifier.fillMaxWidth(), readOnly = true, label = { Text(stringResource(R.string.catch_species)) },
                        )
                        Box(Modifier.matchParentSize().clickable { speciesMenu = true })
                        DropdownMenu(speciesMenu, { speciesMenu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.catch_not_set)) }, onClick = { species = null; speciesMenu = false })
                            for (s in choices) DropdownMenuItem(text = { Text(s.label(context)) }, onClick = { species = s.raw; speciesMenu = false })
                            // Every other fish of this water, below the local ones: a rare catch is still a catch.
                            val others = if (spot == null) emptyList()
                                else Species.choices(spot.water).filter { it != Species.GENERAL && it !in choices }.sortedBy { it.label(context) }
                            if (others.isNotEmpty()) HorizontalDivider()
                            for (s in others) DropdownMenuItem(text = { Text(s.label(context)) }, onClick = { species = s.raw; speciesMenu = false })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(length, { length = it }, Modifier.weight(1f), isError = !lengthReadable, label = { Text(stringResource(R.string.catch_length)) },
                            placeholder = { Text(stringResource(R.string.catch_optional)) }, suffix = { Text(CatchUnits.lengthSymbol) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        OutlinedTextField(weight, { weight = it }, Modifier.weight(1f), isError = !weightReadable, label = { Text(stringResource(R.string.catch_weight)) },
                            placeholder = { Text(stringResource(R.string.catch_optional)) }, suffix = { Text(CatchUnits.weightSymbol) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                    OutlinedTextField(bait, { bait = it.take(200) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.catch_bait)) },
                        placeholder = { Text(stringResource(R.string.catch_optional)) }, singleLine = true)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.catch_released), Modifier.weight(1f), color = colors.primaryText)
                        Switch(released, { released = it })
                    }
                    OutlinedTextField(note, { note = it.take(2000) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.catch_note)) }, minLines = 2)

                    // Place
                    val lat = latitude
                    val lon = longitude
                    if (lat != null && lon != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.LocationOn, null, tint = colors.accent)
                            Spacer(Modifier.width(8.dp))
                            Text(placeText(lat, lon, spot), Modifier.weight(1f), color = colors.primaryText)
                            val removePlace = stringResource(R.string.catch_remove_place)
                            IconButton({ latitude = null; longitude = null }, Modifier.semantics { contentDescription = removePlace }) { Icon(Icons.Filled.Close, null) }
                        }
                    } else {
                        TextButton({
                            if (hasLocationPermission(context)) locate()
                            else permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }, enabled = !locating) {
                            Icon(Icons.Filled.MyLocation, null); Spacer(Modifier.width(6.dp))
                            Text(stringResource(if (locating) R.string.catch_locating else R.string.catch_add_where_i_am))
                        }
                        if (noFix) Text(stringResource(R.string.catch_no_precise_position), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
                    }

                    if (existing != null) {
                        TextButton({ confirmRemove = true }) {
                            Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.catch_remove_details), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    if (confirmRemove && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.catch_remove_details)) },
            text = { Text(stringResource(R.string.catch_remove_details_message)) },
            confirmButton = { TextButton({ confirmRemove = false; onRemove(existing) }) { Text(stringResource(R.string.catch_remove_details), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmRemove = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (deniedAlert) {
        AlertDialog(
            onDismissRequest = { deniedAlert = false },
            text = { Text(stringResource(R.string.catch_location_denied)) },
            confirmButton = {
                TextButton({
                    deniedAlert = false
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text(stringResource(R.string.open_settings)) }
            },
            dismissButton = { TextButton({ deniedAlert = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun placeText(lat: Double, lon: Double, spot: Spot?): String {
    if (spot == null) return stringResource(R.string.catch_place_saved)
    val result = FloatArray(1)
    Location.distanceBetween(spot.latitude, spot.longitude, lat, lon, result)
    val meters = result[0].toDouble()
    return if (meters < 30) stringResource(R.string.catch_at_the_spot) else stringResource(R.string.catch_from_the_spot, CatchUnits.distance(meters))
}
