package com.dautovri.bitecurve.data

import com.dautovri.bitecurve.core.WaterType
import kotlin.math.cos

/** What the map shows under the crosshair. */
data class SpotWater(
    /** The water's name, when the map carries one for it. */
    val name: String? = null,
    /** Salt in the sea, fresh in inland water; null when neither is certain. */
    val water: WaterType? = null,
    /** The map is detailed enough here and shows no water at the point. */
    val looksLikeLand: Boolean = false,
) : java.io.Serializable

/**
 * The counterpart of iOS's `SpotSuggestion` water check. Android's geocoder cannot tell a lake
 * from the sea or from land, so the answer comes from the map tiles already on screen
 * (OpenMapTiles layers `water`, `waterway` and `water_name`): nothing else is asked. Pure.
 */
object WaterDetection {
    /** Below this zoom the tiles leave small waters out, so "no water here" means nothing. */
    const val landZoom = 11.0

    data class Point(val longitude: Double, val latitude: Double)

    /** A water polygon at the point: its class, and rings (outlines and holes). */
    class Area(val waterClass: String?, val rings: List<List<Point>>)

    /** A water's name and where the map writes it. */
    class Label(val name: String, val points: List<Point>)

    /** Even-odd over all rings, so holes (islands) are outside. */
    fun contains(rings: List<List<Point>>, point: Point): Boolean {
        var inside = false
        for (ring in rings) {
            var j = ring.lastIndex
            for (i in ring.indices) {
                val a = ring[i]
                val b = ring[j]
                if ((a.latitude > point.latitude) != (b.latitude > point.latitude) &&
                    point.longitude < (b.longitude - a.longitude) * (point.latitude - a.latitude) / (b.latitude - a.latitude) + a.longitude
                ) inside = !inside
                j = i
            }
        }
        return inside
    }

    fun type(waterClass: String?): WaterType? = when (waterClass) {
        "ocean" -> WaterType.INSHORE_SALT
        "lake", "pond", "river" -> WaterType.WARM_FRESHWATER
        else -> null
    }

    /**
     * `areas`: water polygons under the point. `labels`: water names on screen. `waterways`:
     * rivers and streams drawn as lines close to the point, with their name if they have one.
     * `anythingDrawn`: the map has any content around the point (offline it may have none).
     */
    fun detect(
        at: Point, zoom: Double, areas: List<Area>, labels: List<Label>, waterways: List<String?>, anythingDrawn: Boolean,
    ): SpotWater {
        val here = areas.filter { it.waterClass != "swimming_pool" }
        if (here.isNotEmpty()) {
            val area = here.first()
            val scale = cos(Math.toRadians(at.latitude))
            fun distance(p: Point): Double {
                val x = (p.longitude - at.longitude) * scale
                val y = p.latitude - at.latitude
                return x * x + y * y
            }
            // The nearest name written on this same piece of water.
            val name = labels.flatMap { label -> label.points.filter { contains(area.rings, it) }.map { label.name to distance(it) } }
                .minByOrNull { it.second }?.first
            return SpotWater(name ?: if (area.waterClass == "river") waterways.firstNotNullOfOrNull { it } else null, type(area.waterClass))
        }
        if (waterways.isNotEmpty()) return SpotWater(waterways.firstNotNullOfOrNull { it }, WaterType.WARM_FRESHWATER)
        return SpotWater(looksLikeLand = zoom >= landZoom && anythingDrawn)
    }
}
