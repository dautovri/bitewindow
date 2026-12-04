package com.dautovri.bitecurve.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.data.Forecast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

const val APPLE_WEATHER_LEGAL = "https://weatherkit.apple.com/legal-attribution.html"

/**
 * Apple's Weather mark, as Apple serves it for apps (`/attribution/{language}`: JSON with the
 * light and dark logo paths). Kept in memory and on disk for 30 days, so it also shows offline.
 */
internal object AppleWeatherMark {
    private const val HOST = "https://weatherkit.apple.com"
    private const val MAX_AGE_MS = 30 * 86_400_000L
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()
    private val memory = HashMap<String, ImageBitmap>()

    suspend fun load(context: Context, dark: Boolean, language: String): ImageBitmap? {
        val key = "${language.replace(Regex("[^A-Za-z0-9-]"), "")}-${if (dark) "dark" else "light"}"
        synchronized(memory) { memory[key] }?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = File(context.cacheDir, "apple-weather-mark-$key.png")
            val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS
            val bitmap = (if (fresh) decode(file) else null)
                ?: download(dark, language)?.let { bytes ->
                    // Written aside and moved into place: another load may be reading the file.
                    runCatching {
                        val temp = File.createTempFile("mark", ".tmp", context.cacheDir)
                        temp.writeBytes(bytes)
                        if (!temp.renameTo(file)) temp.delete()
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
                // A stale copy beats no mark when the download fails.
                ?: decode(file)
            bitmap?.also { synchronized(memory) { memory[key] = it } }
        }
    }

    private fun decode(file: File): ImageBitmap? =
        if (file.exists()) runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull() else null

    private fun download(dark: Boolean, language: String): ByteArray? = runCatching {
        val body = client.newCall(Request.Builder().url("$HOST/attribution/$language").build()).execute().use {
            if (!it.isSuccessful) return@runCatching null
            it.body.string()
        }
        val logos = Json.parseToJsonElement(body).jsonObject
        val path = logos[if (dark) "logoDark@3x" else "logoLight@3x"]?.jsonPrimitive?.content ?: return@runCatching null
        // Only Apple's own asset paths.
        if (!path.startsWith("/")) return@runCatching null
        client.newCall(Request.Builder().url(HOST + path).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null }
    }.onFailure { Log.i("BiteCurve", "Apple Weather mark: ${it.message}") }.getOrNull()
}

/**
 * The Apple Weather mark and the legal link, required by WeatherKit wherever its data is shown.
 * Before the mark has loaded (or with no network and no saved copy) the service name is written out.
 */
@Composable
fun AppleWeatherAttribution(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val language = Locale.getDefault().toLanguageTag()
    val mark by produceState<ImageBitmap?>(null, dark, language) { value = AppleWeatherMark.load(context.applicationContext, dark, language) }
    val colors = Theme.colors
    val linkText = stringResource(R.string.other_data_sources)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val current = mark
        if (current != null) {
            Image(current, contentDescription = "Apple Weather", modifier = Modifier.height(14.dp))
        } else {
            // Apple's text fallback is " Weather", but the Apple glyph does not exist outside Apple's fonts.
            Text("Apple Weather", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
        }
        Text(
            linkText,
            style = MaterialTheme.typography.labelMedium, color = colors.accent, textDecoration = TextDecoration.Underline,
            modifier = Modifier.heightIn(min = 24.dp).clickable(role = Role.Button) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(APPLE_WEATHER_LEGAL))) }
            },
        )
    }
}

/**
 * What the status line speaks about: a saved copy none of whose hours reach the days on screen
 * (`weatherless`) counts as no weather at all.
 */
internal fun statusForecast(forecast: Forecast, weatherless: Boolean): Forecast =
    if (forecast.source == Forecast.Source.CACHED && forecast.hours.isNotEmpty() && weatherless) {
        Forecast(emptyList(), Forecast.Source.NONE, failure = forecast.failure)
    } else forecast

/**
 * Which sentence says where the forecast on screen comes from; null for a live forecast.
 * Those about a saved copy take its time. UNAVAILABLE (the worker answered, 429/503 included,
 * with nothing fresh) is the "weather service busy" wording of the iOS app.
 */
internal fun weatherStatusRes(forecast: Forecast, short: Boolean = false): Int? {
    val busy = forecast.failure == Forecast.Failure.UNAVAILABLE && !short
    return when {
        forecast.source == Forecast.Source.LIVE -> null
        forecast.source == Forecast.Source.NONE || forecast.hours.isEmpty() || forecast.fetchedAt == null ->
            if (busy) R.string.weather_service_busy_no_saved_forecast_sun_moon else R.string.no_weather_data_sun_moon_and_tide_only
        forecast.failure == Forecast.Failure.UNREACHABLE -> if (short) R.string.offline else R.string.offline_forecast_saved_x
        busy -> R.string.weather_service_busy_forecast_saved_x
        // The saved copy shown while the network is still being asked, or the short form.
        else -> R.string.forecast_saved_x
    }
}

/**
 * Where the forecast on screen comes from, when it is not just downloaded: the saved copy and
 * its time (and why the live one is missing), or no weather at all. Null for a live forecast.
 */
@Composable
fun weatherStatusText(forecast: Forecast, short: Boolean = false): String? {
    val id = weatherStatusRes(forecast, short) ?: return null
    val saved = forecast.fetchedAt ?: return stringResource(id)
    return stringResource(id, relative(saved))
}

/** `weatherStatusText` with an icon that says why: no signal, no service, or no weather. */
@Composable
fun WeatherStatusNote(forecast: Forecast, short: Boolean = false, modifier: Modifier = Modifier) {
    val text = weatherStatusText(forecast, short) ?: return
    val icon = when {
        forecast.source == Forecast.Source.NONE || forecast.hours.isEmpty() -> Icons.Filled.NightsStay
        forecast.failure == Forecast.Failure.UNREACHABLE -> Icons.Filled.WifiOff
        else -> Icons.Filled.CloudOff
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, Modifier.size(15.dp), tint = Theme.colors.secondaryText)
        Text(text, style = MaterialTheme.typography.bodySmall, color = Theme.colors.secondaryText)
    }
}
