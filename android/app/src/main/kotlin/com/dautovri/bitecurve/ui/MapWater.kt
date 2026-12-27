package com.dautovri.bitecurve.ui

import android.graphics.RectF
import android.util.Log
import com.dautovri.bitecurve.data.SpotWater
import com.dautovri.bitecurve.data.WaterDetection
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Geometry
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPoint
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.util.Locale

private fun Point.plain() = WaterDetection.Point(longitude(), latitude())

private fun rings(geometry: Geometry?): List<List<WaterDetection.Point>> = when (geometry) {
    is Polygon -> geometry.coordinates().map { ring -> ring.map { it.plain() } }
    is MultiPolygon -> geometry.coordinates().flatten().map { ring -> ring.map { it.plain() } }
    else -> emptyList()
}

private fun points(geometry: Geometry?): List<Point> = when (geometry) {
    is Point -> listOf(geometry)
    is MultiPoint -> geometry.coordinates()
    is LineString -> geometry.coordinates()
    is MultiLineString -> geometry.coordinates().flatten()
    else -> emptyList()
}

private fun Feature.text(key: String): String? =
    if (hasNonNullValueForProperty(key)) getStringProperty(key)?.takeIf { it.isNotBlank() } else null

/** The name in the phone's language where the map has it, else the local one. */
private fun Feature.waterName(): String? = text("name:${Locale.getDefault().toLanguageTag().substringBefore('-')}") ?: text("name")

/**
 * Reads the water under a point from the map as drawn. Main thread only. Nothing known (an
 * empty `SpotWater`) while the style is not loaded or the map has no tiles.
 */
fun waterAt(map: MapLibreMap, density: Float, at: LatLng): SpotWater = runCatching {
    val style = map.style?.takeIf { it.isFullyLoaded } ?: return SpotWater()
    // By source layer, not by name: the light and dark styles call their layers differently.
    val fills = style.layers.filterIsInstance<FillLayer>().filter { it.sourceLayer == "water" }.map { it.id }.toTypedArray()
    val lines = style.layers.filterIsInstance<LineLayer>().filter { it.sourceLayer == "waterway" }.map { it.id }.toTypedArray()
    // No layer names would mean "every layer" to the query.
    if (fills.isEmpty() || lines.isEmpty()) return SpotWater()
    val pixel = map.projection.toScreenLocation(at)
    fun around(dp: Int) = RectF(pixel.x - dp * density, pixel.y - dp * density, pixel.x + dp * density, pixel.y + dp * density)
    val areas = map.queryRenderedFeatures(pixel, *fills).map { WaterDetection.Area(it.text("class"), rings(it.geometry())) }
    val waterways = map.queryRenderedFeatures(around(16), *lines).filter { it.text("brunnel") != "tunnel" }.map { it.waterName() }
    val bounds = map.projection.visibleRegion.latLngBounds
    val names = (style.getSource("openmaptiles") as? VectorSource)?.querySourceFeatures(arrayOf("water_name"), null).orEmpty()
    val labels = if (areas.isEmpty()) emptyList() else names.mapNotNull { feature ->
        val name = feature.waterName() ?: return@mapNotNull null
        val visible = points(feature.geometry()).filter { bounds.contains(LatLng(it.latitude(), it.longitude())) }
        if (visible.isEmpty()) null else WaterDetection.Label(name, visible.map { it.plain() })
    }
    val drawn = areas.isNotEmpty() || map.queryRenderedFeatures(around(150)).isNotEmpty()
    WaterDetection.detect(WaterDetection.Point(at.longitude, at.latitude), map.cameraPosition.zoom, areas, labels, waterways, drawn)
}.getOrElse {
    Log.i("BiteCurve", "water lookup failed: ${it.message}")
    SpotWater()
}
