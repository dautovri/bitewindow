package com.dautovri.bitecurve.map

import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.view.Gravity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dautovri.bitecurve.ui.waterAt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.ImageSource
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The map under the controls: its camera, and where places are on screen. Main thread only. */
@Stable
class WaterMapState {
    internal var map by mutableStateOf<MapLibreMap?>(null)
    internal var style by mutableStateOf<Style?>(null)
    /** The part of the world on screen; changes with every step of a move. */
    var region by mutableStateOf<MapRegion?>(null)
        internal set
    internal var density = 1f

    /** Pixel position of a place; null before the map is ready. */
    fun toScreen(latitude: Double, longitude: Double): Pair<Float, Float>? {
        // Read, so whatever is drawn at the answer follows the map.
        val region = region ?: return null
        val map = map ?: return null
        val x = MapRect.x(region.longitude + (longitude - region.longitude).wrappedLongitude)
        return ((x - region.rect.x0) / region.rect.width * map.width).toFloat() to
            ((MapRect.y(latitude) - region.rect.y0) / region.rect.height * map.height).toFloat()
    }

    fun move(latitude: Double, longitude: Double, zoom: Double) {
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(latitude, longitude), zoom), 700)
    }

    fun waterName(latitude: Double, longitude: Double): String? = map?.let { waterAt(it, density, LatLng(latitude, longitude)).name }
}

/** Shown when the map's own style cannot be loaded (no signal): the water on a plain ground. */
private fun plainStyle(dark: Boolean) =
    """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"${if (dark) "#1b2126" else "#f1efe9"}"}}]}"""

/** The map with the water painted in the colour of the bite index. */
@Composable
fun WaterMapCanvas(
    state: WaterMapState, look: () -> WaterLook, atlas: WaterAtlas?, start: List<Double>, bottomInset: Dp, modifier: Modifier,
    onOnline: () -> Unit, onRegion: (MapRegion, Double) -> Unit, onTap: (latitude: Double, longitude: Double, kilometers: Double) -> Unit,
) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    /** Without signal the plain style stands in; back online the real one is asked for again. */
    var isPlain by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    val online by rememberUpdatedState(onOnline)

    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(null)
            // With a keyboard Android would tint the whole focused map.
            defaultFocusHighlightEnabled = false
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        // Told of the states already passed as soon as it is added.
        lifecycle.addObserver(observer)
        val network = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { mapView.post { isPlain = false; online() } }
        }
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity.registerDefaultNetworkCallback(network)
        onDispose {
            connectivity.unregisterNetworkCallback(network)
            lifecycle.removeObserver(observer)
            state.map = null
            state.style = null
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(Unit) {
        state.density = density.density
        mapView.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.attributionGravity = Gravity.BOTTOM or Gravity.END
            m.setMinZoomPreference(1.0)
            m.setMaxZoomPreference(17.0)
            m.cameraPosition = CameraPosition.Builder().target(LatLng(start[0], start[1])).zoom(start[2]).build()
            fun seen(): MapRegion? {
                val target = m.cameraPosition.target ?: return null
                if (m.width <= 0 || m.height <= 0) return null
                // One turn of the world is 512 dp at zoom 0.
                val world = 512 * 2.0.pow(m.cameraPosition.zoom) * density.density
                val x = MapRect.x(target.longitude)
                val y = MapRect.y(target.latitude)
                val w = m.width / world / 2
                val h = m.height / world / 2
                return MapRegion(target.latitude, target.longitude, MapRect(x - w, max(0.0, y - h), x + w, min(1.0, y + h)))
            }
            fun settled() { seen()?.let { state.region = it; onRegion(it, m.cameraPosition.zoom) } }
            m.addOnCameraMoveListener { seen()?.let { state.region = it } }
            m.addOnCameraIdleListener(::settled)
            mapView.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) mapView.post(::settled) }
            m.addOnMapClickListener { at ->
                val metres = 40_075_017 * cos(Math.toRadians(at.latitude)) / (512 * 2.0.pow(m.cameraPosition.zoom))
                // A finger covers about 22 dp each way.
                onTap(at.latitude, at.longitude, 22 * metres / 1000)
                true
            }
            state.map = m
            settled()
        }
    }
    // OpenFreeMap vector tiles: free, no key.
    LaunchedEffect(state.map, dark, isPlain) {
        val map = state.map ?: return@LaunchedEffect
        state.style = null
        val builder = if (isPlain) Style.Builder().fromJson(plainStyle(dark))
            else Style.Builder().fromUri("https://tiles.openfreemap.org/styles/${if (dark) "dark" else "liberty"}")
        map.setStyle(builder) { state.style = it }
        // Offline the map waits without an error; a style seen before is there within a second.
        val isOnline = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null
        // Each new try on a weak signal gets twice as long.
        delay(if (isPlain) 60_000 else if (isOnline) 12_000L shl min(tries, 4) else 3_000)
        if (isPlain) { if (isOnline) isPlain = false } else if (state.style == null) { if (isOnline) tries += 1; isPlain = true }
    }
    LaunchedEffect(state.map, bottomInset) {
        val margin = with(density) { 8.dp.roundToPx() }
        state.map?.uiSettings?.setAttributionMargins(margin, margin, margin, margin + with(density) { bottomInset.roundToPx() })
    }
    LaunchedEffect(state.style, atlas) {
        val style = state.style ?: return@LaunchedEffect
        paintWater(state, style, WaterPainter(atlas ?: return@LaunchedEffect), look)
    }
    AndroidView({ mapView }, modifier)
}

/** Keeps the coloured water up to date while the map moves or the look changes. Never returns. */
private suspend fun paintWater(state: WaterMapState, style: Style, painter: WaterPainter, look: () -> WaterLook) {
    var shown: Pair<MapRect, WaterLook>? = null
    var bitmap: Bitmap? = null
    // Slower than the finger is fine: the picture reaches beyond the screen.
    snapshotFlow { state.region?.rect to look() }.conflate().collect { (view, look) ->
        val map = state.map ?: return@collect
        if (view == null || !style.isFullyLoaded && state.style !== style) return@collect
        val old = shown
        if (old != null && old.second == look && old.first.holds(view) && old.first.width / view.width < 2.4) return@collect
        val rect = view.grown(0.3)
        val wide = map.width * rect.width / view.width
        val high = map.height * rect.height / view.height
        val scale = min(1.0, sqrt(1_500_000 / (wide * high)))
        val picture = painter.paint(rect, max(1, (wide * scale).roundToInt()), max(1, (high * scale).roundToInt()), look)
        if (state.style !== style) return@collect
        val image = bitmap?.takeIf { it.width == picture.width && it.height == picture.height }
            ?: Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888).also { bitmap = it }
        image.setPixels(picture.pixels, 0, picture.width, 0, 0, picture.width, picture.height)
        val north = MapRect.latitude(rect.y0)
        val south = MapRect.latitude(rect.y1)
        val west = MapRect.longitude(rect.x0)
        val east = MapRect.longitude(rect.x1)
        val quad = LatLngQuad(LatLng(north, west), LatLng(north, east), LatLng(south, east), LatLng(south, west))
        val source = style.getSourceAs<ImageSource>(SOURCE)
        if (source != null) {
            source.setCoordinates(quad)
            source.setImage(image)
        } else {
            style.addSource(ImageSource(SOURCE, quad, image))
            val layer = RasterLayer("bite-water", SOURCE).withProperties(PropertyFactory.rasterFadeDuration(0f))
            // Under roads, bridges and names, over the map's own water.
            val roads = style.layers.firstOrNull { (it as? LineLayer)?.sourceLayer == "transportation" || (it as? FillLayer)?.sourceLayer == "transportation" }
                ?: style.layers.firstOrNull { it is SymbolLayer }
            if (roads != null) style.addLayerBelow(layer, roads.id) else style.addLayer(layer)
        }
        shown = rect to look
    }
}

private const val SOURCE = "bite-water"
