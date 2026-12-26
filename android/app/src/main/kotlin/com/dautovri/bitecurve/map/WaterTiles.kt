package com.dautovri.bitecurve.map

import android.content.Context
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.Inflater
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

/** The same meridian between -180 and 180; also turns a difference into the short way round. */
val Double.wrappedLongitude: Double get() = if (this >= -180 && this < 180) this else this - 360 * floor((this + 180) / 360)

/**
 * Which pixels of the map are water, and whether that water is sea or fresh. Port of
 * App/BiteWindow/WaterMap/WaterTiles.swift; the packs are the same files, linked from there.
 */
class WaterTiles(data: ByteBuffer) {
    enum class Kind { LAND, FRESH, SALT }

    private val data: ByteBuffer = data.duplicate().order(ByteOrder.LITTLE_ENDIAN)

    /** Pixels per degree. */
    val resolution: Int = this.data.getInt(4)

    /** Offset and length of each 1° tile. */
    private val index = HashMap<Int, IntArray>().apply {
        val d = this@WaterTiles.data
        for (i in 0 until d.getInt(8)) {
            val at = 12 + i * 12
            put(key(d.getShort(at).toInt(), d.getShort(at + 2).toInt()), intArrayOf(d.getInt(at + 4), d.getInt(at + 8)))
        }
    }

    /** Unpacked tiles, four pixels a byte, the least recently used dropped first. */
    private val cache = LinkedHashMap<Int, ByteArray>(64, 0.75f, true)
    private val tileBytes = (resolution * resolution + 3) / 4
    private val cacheLimit = max(4, 32_000_000 / tileBytes)

    fun has(latitude: Int, longitude: Int): Boolean = key(latitude, longitude) in index

    private fun tile(latitude: Int, longitude: Int): ByteArray? {
        val key = key(latitude, longitude)
        val range = index[key] ?: return null
        synchronized(cache) { cache[key] }?.let { return it }
        val packed = ByteArray(range[1])
        data.duplicate().apply { position(range[0]) }.get(packed)
        val out = ByteArray(tileBytes)
        val inflater = Inflater(true)
        try {
            inflater.setInput(packed)
            var done = 0
            while (done < out.size) {
                val n = inflater.inflate(out, done, out.size - done)
                if (n == 0) return null
                done += n
            }
        } catch (_: java.util.zip.DataFormatException) {
            return null
        } finally {
            inflater.end()
        }
        synchronized(cache) {
            cache[key] = out
            if (cache.size > cacheLimit) cache.remove(cache.keys.first())
        }
        return out
    }

    /**
     * Reads pixels by their number counted from 90° S, 180° W, around the 180° meridian too;
     * keeps the last tile at hand. Where a fine tile is not bundled `coarse` answers. One thread each.
     */
    class Reader(val tiles: WaterTiles, private val coarse: WaterTiles) {
        private var row = Int.MIN_VALUE
        private var column = Int.MIN_VALUE
        private var tile: ByteArray? = null
        private var standIn: ByteArray? = null

        fun pixel(x: Int, y: Int): Int {
            val r = tiles.resolution
            val tileRow = Math.floorDiv(y, r)
            val tileColumn = Math.floorDiv(x, r)
            if (tileRow != row || tileColumn != column) {
                row = tileRow
                column = tileColumn
                val longitude = Math.floorMod(tileColumn, 360) - 180
                tile = tiles.tile(tileRow - 90, longitude)
                standIn = if (tile == null && tiles !== coarse) coarse.tile(tileRow - 90, longitude) else null
            }
            val inX = x - tileColumn * r
            val inY = y - tileRow * r
            tile?.let { return at(it, inY * r + inX) }
            val c = coarse.resolution
            return standIn?.let { at(it, inY * c / r * c + inX * c / r) } ?: 0
        }

        private fun at(packed: ByteArray, i: Int): Int = (packed[i shr 2].toInt() shr ((i and 3) * 2)) and 3

        fun kind(latitude: Double, longitude: Double): Kind {
            val r = tiles.resolution
            return Kind.entries.getOrElse(pixel(floor((longitude + 180) * r).toInt(), floor((latitude + 90) * r).toInt())) { Kind.LAND }
        }
    }

    companion object {
        private fun key(latitude: Int, longitude: Int): Int = (latitude + 90) * 1000 + longitude + 180
    }
}

/** Both sizes of the water map: about 150 m a pixel where bundled, about 1.5 km for the whole world. */
class WaterAtlas(val fine: WaterTiles, val coarse: WaterTiles) {
    class Found(val latitude: Double, val longitude: Double, val isSalt: Boolean)

    fun reader(tiles: WaterTiles) = WaterTiles.Reader(tiles, coarse)

    /** The fine tiles where they are bundled around a place, the coarse ones everywhere else. */
    fun best(latitude: Double, longitude: Double): WaterTiles {
        val la = floor(latitude).toInt()
        val lo = floor(longitude.wrappedLongitude).toInt()
        for (a in -1..1) for (b in -1..1) if (fine.has(la + a, (lo + b + 540) % 360 - 180)) return fine
        return coarse
    }

    /** The water closest to a point, within `kilometers`. */
    fun nearestWater(latitude: Double, longitude: Double, kilometers: Double): Found? {
        val tiles = best(latitude, longitude)
        val reader = reader(tiles)
        val r = tiles.resolution.toDouble()
        val squeeze = max(0.15, cos(Math.toRadians(latitude)))
        val x0 = floor((longitude + 180) * r).toInt()
        val y0 = floor((latitude + 90) * r).toInt()
        val reach = max(1, (kilometers / 111.2 * r).toInt())
        var best = reach + 0.5
        var bestX = 0
        var bestY = 0
        var kind = 0
        fun look(dx: Int, dy: Int) {
            val k = reader.pixel(x0 + dx, y0 + dy)
            if (k == 0) return
            val d = hypot(dx * squeeze, dy.toDouble())
            if (d < best) { best = d; bestX = x0 + dx; bestY = y0 + dy; kind = k }
        }
        look(0, 0)
        // On the water already: the exact point stays.
        if (kind != 0) return Found(latitude, longitude.wrappedLongitude, kind == 2)
        var ring = 1
        while (ring <= (reach / squeeze).toInt() && (kind == 0 || ring * squeeze <= best)) {
            for (i in -ring..ring) {
                look(i, -ring)
                look(i, ring)
                look(-ring, i)
                look(ring, i)
            }
            ring += 1
        }
        if (kind == 0) return null
        return Found((bestY + 0.5) / r - 90, ((bestX + 0.5) / r - 180).wrappedLongitude, kind == 2)
    }

    companion object {
        @Volatile private var shared: WaterAtlas? = null

        /** Reads the index on the first call: not for the main thread. */
        fun get(context: Context): WaterAtlas = shared ?: synchronized(this) {
            shared ?: WaterAtlas(open(context, "water750"), open(context, "water75")).also { shared = it }
        }

        private fun open(context: Context, name: String): WaterTiles =
            context.assets.openFd("water/$name.pack").use { fd ->
                FileInputStream(fd.fileDescriptor).use { WaterTiles(it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length)) }
            }
    }
}
