package com.dautovri.bitecurve.map

import androidx.compose.ui.graphics.Color
import com.dautovri.bitecurve.core.FishRanges
import com.dautovri.bitecurve.core.Species
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sinh
import kotlin.math.tan

/** The bite index over an area at one moment: a small grid, read with bilinear interpolation. */
data class ScoreField(
    val south: Double = 0.0, val west: Double = 0.0, val step: Double = 1.0, val rows: Int = 0, val columns: Int = 0,
    val salt: List<Float> = emptyList(), val fresh: List<Float> = emptyList(),
) {
    fun value(latitude: Double, longitude: Double, isSalt: Boolean): Float? {
        if (rows <= 0 || columns <= 0) return null
        val grid = if (isSalt) salt else fresh
        // Up to one step beyond the grid its edge answers; further out nothing is known.
        val up = (latitude - south) / step
        val middle = (columns - 1) / 2.0
        val right = (longitude - west - middle * step).wrappedLongitude / step + middle
        if (up < -1 || up > rows || right < -1 || right > columns) return null
        val y = up.coerceIn(0.0, rows - 1.0)
        val x = right.coerceIn(0.0, columns - 1.0)
        val r = y.toInt()
        val c = x.toInt()
        val fy = (y - r).toFloat()
        val fx = (x - c).toFloat()
        var sum = 0f
        var weight = 0f
        fun add(dr: Int, dc: Int, w: Float) {
            if (w <= 0) return
            val v = grid[min(rows - 1, r + dr) * columns + min(columns - 1, c + dc)]
            if (!v.isNaN()) { sum += v * w; weight += w }
        }
        add(0, 0, (1 - fy) * (1 - fx)); add(0, 1, (1 - fy) * fx); add(1, 0, fy * (1 - fx)); add(1, 1, fy * fx)
        return if (weight > 0.05f) sum / weight else null
    }
}

/**
 * Colours for water by bite index: quiet slate when slow, then amber, then green. No blue, so
 * coloured water never looks like plain map water. The same stops as on iPhone.
 */
object WaterRamp {
    private val at = doubleArrayOf(30.0, 43.0, 52.0, 61.0, 74.0)
    private val stops = arrayOf(intArrayOf(112, 118, 146), intArrayOf(150, 134, 140), intArrayOf(244, 178, 62), intArrayOf(150, 196, 58), intArrayOf(20, 160, 92))

    /** 0xRRGGBB. */
    fun rgb(index: Double): Int {
        val i = at.indexOfFirst { index <= it }
        if (i == 0) return pack(stops[0], stops[0], 0.0)
        if (i < 0) return pack(stops.last(), stops.last(), 0.0)
        return pack(stops[i - 1], stops[i], (index - at[i - 1]) / (at[i] - at[i - 1]))
    }

    private fun pack(a: IntArray, b: IntArray, f: Double): Int = (0..2).fold(0) { n, k -> (n shl 8) or (a[k] + (b[k] - a[k]) * f).toInt() }

    fun color(index: Double): Color = Color(0xFF000000.toInt() or rgb(index))

    val gradient: List<Color> = (30..74 step 4).map { color(it.toDouble()) }
}

/** What the water is painted for. */
data class WaterLook(val field: ScoreField = ScoreField(), val species: Species = Species.GENERAL)

/**
 * A piece of the web map: 0...1 is once around the world from 180° W, and from the top of the
 * map to its bottom. `x0` may lie below 0 and `x1` above 1, across the 180° meridian.
 */
data class MapRect(val x0: Double, val y0: Double, val x1: Double, val y1: Double) {
    val width: Double get() = x1 - x0
    val height: Double get() = y1 - y0
    fun holds(other: MapRect): Boolean = other.x0 >= x0 && other.x1 <= x1 && other.y0 >= y0 && other.y1 <= y1

    fun grown(by: Double) = MapRect(x0 - width * by, max(0.0, y0 - height * by), x1 + width * by, min(1.0, y1 + height * by))

    companion object {
        fun longitude(x: Double): Double = x * 360 - 180
        fun latitude(y: Double): Double = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))
        fun x(longitude: Double): Double = (longitude + 180) / 360
        fun y(latitude: Double): Double = (1 - ln(tan(PI / 4 + Math.toRadians(latitude.coerceIn(-85.05, 85.05)) / 2)) / PI) / 2
    }
}

/** Paints water in the colour of the bite index. Port of `WaterRenderer` in WaterOverlay.swift. */
class WaterPainter(private val atlas: WaterAtlas) {
    class Picture(val rect: MapRect, val width: Int, val height: Int, val pixels: IntArray)

    /** Where the water is: 0 for land, else its cover 1...127, plus 128 for salt. The same for every hour. */
    private class Mask(val rect: MapRect, val width: Int, val height: Int, val cells: ByteArray)

    private var mask: Mask? = null

    /** One call at a time. */
    suspend fun paint(rect: MapRect, width: Int, height: Int, look: WaterLook): Picture = coroutineScope {
        val known = mask?.takeIf { it.rect == rect && it.width == width && it.height == height }
        val cells = known?.cells ?: ByteArray(width * height)
        val pixels = IntArray(width * height)
        // Bands of whole blocks, one coroutine each.
        val band = max(BLOCK, ceil(height / 8.0 / BLOCK).toInt() * BLOCK)
        (0 until height step band).map { from ->
            async(Dispatchers.Default) {
                val rows = from until min(height, from + band)
                if (known == null) cover(rect, width, height, rows, cells)
                colour(rect, width, height, rows, cells, look, pixels)
            }
        }.awaitAll()
        mask = Mask(rect, width, height, cells)
        Picture(rect, width, height, pixels)
    }

    private fun cover(rect: MapRect, width: Int, height: Int, rows: IntRange, out: ByteArray) {
        val west = MapRect.longitude(rect.x0)
        val degrees = rect.width * 360 / width
        val tiles = if (degrees < 0.006) atlas.best(MapRect.latitude((rect.y0 + rect.y1) / 2), west + rect.width * 180) else atlas.coarse
        val reader = atlas.reader(tiles)
        val r = tiles.resolution.toDouble()
        val perPixel = degrees * r
        val samples = ceil(perPixel).toInt().coerceIn(1, 4)
        for (row in rows) {
            val y = (MapRect.latitude(rect.y0 + (row + 0.5) / height * rect.height) + 90) * r
            for (column in 0 until width) {
                val x = (west + (column + 0.5) * degrees + 180) * r
                var cover = 0f
                var kind = 0
                if (perPixel < 1) {
                    // Closer than one water pixel: soften the steps along the shore.
                    val bx = x - 0.5
                    val by = y - 0.5
                    val x0 = floor(bx).toInt()
                    val y0 = floor(by).toInt()
                    val fx = (bx - x0).toFloat()
                    val fy = (by - y0).toFloat()
                    for (i in 0..3) {
                        val dx = i and 1
                        val dy = i shr 1
                        val k = reader.pixel(x0 + dx, y0 + dy)
                        if (k != 0) {
                            cover += (if (dx == 1) fx else 1 - fx) * (if (dy == 1) fy else 1 - fy)
                            kind = max(kind, k)
                        }
                    }
                    cover = ((cover - 0.3f) / 0.4f).coerceIn(0f, 1f)
                } else {
                    // Further out: a river one pixel wide still shows.
                    var hits = 0
                    for (a in 0 until samples) for (b in 0 until samples) {
                        val k = reader.pixel(
                            floor(x + ((a + 0.5) / samples - 0.5) * perPixel).toInt(),
                            floor(y + ((b + 0.5) / samples - 0.5) * perPixel).toInt(),
                        )
                        if (k != 0) { hits += 1; kind = max(kind, k) }
                    }
                    if (hits > 0) cover = max(0.55f, hits / (samples * samples).toFloat())
                }
                val strength = (cover * 127).toInt()
                if (strength > 0) out[row * width + column] = (strength or if (kind == 2) 128 else 0).toByte()
            }
        }
    }

    private fun colour(rect: MapRect, width: Int, height: Int, rows: IntRange, cells: ByteArray, look: WaterLook, out: IntArray) {
        val west = MapRect.longitude(rect.x0)
        val degrees = rect.width * 360 / width
        // The index changes slowly over the map: worked out once per small block, sea and fresh apart.
        val blocks = width / BLOCK + 1
        val colours = IntArray(blocks * 2)
        for (row in rows) {
            if (row % BLOCK == 0) colours.fill(0)
            for (column in 0 until width) {
                val cell = cells[row * width + column].toInt() and 0xff
                if (cell == 0) continue
                val isSalt = cell >= 128
                val at = column / BLOCK * 2 + if (isSalt) 1 else 0
                if (colours[at] == 0) {
                    colours[at] = colour(
                        MapRect.latitude(rect.y0 + (row / BLOCK * BLOCK + BLOCK / 2.0) / height * rect.height),
                        west + (column / BLOCK * BLOCK + BLOCK / 2.0) * degrees, isSalt, look,
                    )
                }
                val full = colours[at]
                out[row * width + column] = (((full ushr 24) * (cell and 127) / 127) shl 24) or (full and 0xFFFFFF)
            }
        }
    }

    private fun colour(latitude: Double, longitude: Double, isSalt: Boolean, look: WaterLook): Int {
        val lives = look.species == Species.GENERAL || FishRanges.lives(look.species, isSalt, latitude, longitude)
        val value = if (lives) look.field.value(latitude, longitude, isSalt) else null
        if (value != null) return (204 shl 24) or WaterRamp.rgb(value.toDouble())
        // Grey over the map's blue: no data yet, or the chosen fish does not live here.
        return ((if (lives) 77 else 158) shl 24) or 0x788291
    }

    private companion object {
        const val BLOCK = 4
    }
}
