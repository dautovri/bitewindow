package com.dautovri.bitecurve.map

import android.location.Address
import android.location.Geocoder
import com.dautovri.bitecurve.BiteCurveApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** A place the geocoder found for the search text. */
class Place(val title: String, val subtitle: String, val latitude: Double, val longitude: Double)

private fun places(addresses: List<Address>?): List<Place> = (addresses ?: emptyList()).filter { it.hasLatitude() && it.hasLongitude() }.map { a ->
    val title = a.featureName?.takeIf { it.any(Char::isLetter) } ?: a.locality ?: a.adminArea ?: a.countryName ?: ""
    val subtitle = listOfNotNull(a.locality, a.adminArea, a.countryName).filter { it != title }.distinct().joinToString(", ")
    Place(title, subtitle, a.latitude, a.longitude)
}.filter { it.title.isNotEmpty() }

/**
 * Runs a geocoder call and waits `millis` for it at most. The call blocks its thread and cannot be
 * interrupted, so it runs apart from the caller: a timeout inside it would wait for it to end.
 */
private suspend fun <T> geocode(scope: CoroutineScope, millis: Long, call: () -> T?): T? {
    if (!Geocoder.isPresent()) return null
    val answer = scope.async(Dispatchers.IO) { runCatching(call).getOrNull() }
    return withTimeoutOrNull(millis) { answer.await() }
}

/** Android's own geocoder: no key and no account. Empty when it does not answer (offline). */
@Suppress("DEPRECATION")
suspend fun search(app: BiteCurveApp, query: String): List<Place> =
    places(geocode(app.scope, 8000) { Geocoder(app, Locale.getDefault()).getFromLocationName(query, 5) })

/** The country and town at a place. Three seconds at most, so a tap never hangs without signal. */
@Suppress("DEPRECATION")
suspend fun address(app: BiteCurveApp, latitude: Double, longitude: Double): Address? =
    geocode(app.scope, 3000) { Geocoder(app, Locale.getDefault()).getFromLocation(latitude, longitude, 1)?.firstOrNull() }
