package com.dautovri.bitecurve.core

import java.util.zip.Inflater
import kotlin.math.floor

/**
 * Port of Sources/BiteCore/FishRanges.swift: which fish live at a coordinate, in half-degree
 * cells, sea and fresh water apart, and which seas have almost no tide. The file is built by
 * tools/ranges/range.py, which describes its format.
 */
object FishRanges {
    private class Table(
        val bytes: ByteArray, val bit: Map<Species, Int>, val maskBytes: Int, val recordBytes: Int,
        val recordCount: Int, val seas: List<String>, val tideless: Set<Int>,
    ) {
        /** Where the record of a coordinate's cell starts. */
        fun record(latitude: Double, longitude: Double): Int {
            val row = floor((90 - latitude) * 2).toInt().coerceIn(0, 359)
            val column = floor((longitude + 180).mod(360.0) * 2).toInt().coerceIn(0, 719)
            val at = recordCount * recordBytes + (row * 720 + column) * 2
            return ((bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)) * recordBytes
        }
    }

    private val table: Table? by lazy { runCatching { read() }.getOrNull() }

    private fun read(): Table? {
        val data = FishRanges::class.java.getResourceAsStream("/fish-ranges.bin")?.use { it.readBytes() } ?: return null
        if (data.size <= 16 || String(data, 0, 4, Charsets.US_ASCII) != "FRG2") return null
        fun number(at: Int) = (0..3).fold(0) { n, k -> n or ((data[at + k].toInt() and 0xff) shl (8 * k)) }
        val headerEnd = 16 + number(4)
        val raw = ByteArray(number(8))
        val count = number(12)
        val inflater = Inflater(true)
        try {
            inflater.setInput(data, headerEnd, data.size - headerEnd)
            var done = 0
            while (done < raw.size) {
                val n = inflater.inflate(raw, done, raw.size - done)
                if (n == 0) return null
                done += n
            }
        } finally {
            inflater.end()
        }
        val (names, seas) = String(data, 16, headerEnd - 16, Charsets.UTF_8).split("\n")
        val species = names.split(",")
        val maskBytes = (species.size + 7) / 8
        val recordBytes = maskBytes * 2 + 2
        if (raw.size != count * recordBytes + 360 * 720 * 2) return null
        val still = setOf("Black Sea", "Sea of Marmara", "Baltic Sea", "Western Baltic", "Caspian Sea")
        return Table(
            raw, species.withIndex().mapNotNull { (i, raw) -> Species.fromRaw(raw)?.let { it to i } }.toMap(),
            maskBytes, recordBytes, count, seas.split("|"), seas.split("|").withIndex().filter { it.value in still }.map { it.index }.toSet(),
        )
    }

    fun lives(species: Species, salt: Boolean, latitude: Double, longitude: Double): Boolean {
        val t = table ?: return true
        val i = t.bit[species] ?: return false
        val at = t.record(latitude, longitude) + if (salt) 0 else t.maskBytes
        return (t.bytes[at + i / 8].toInt() shr (i % 8)) and 1 == 1
    }

    /** What the map needs to know about one cell. */
    class Water(
        val species: Set<Species>,
        /** Few sightings of any fish around here, so the list may miss some. */
        val isUncertain: Boolean,
        /** The enclosed sea the cell is in, e.g. "Black Sea"; null in the open ocean and on land. */
        val sea: String?,
    )

    fun water(latitude: Double, longitude: Double, salt: Boolean): Water {
        val t = table ?: return Water(emptySet(), true, null)
        val record = t.record(latitude, longitude)
        val at = record + if (salt) 0 else t.maskBytes
        val found = t.bit.filterValues { i -> (t.bytes[at + i / 8].toInt() shr (i % 8)) and 1 == 1 }.keys
        val flags = t.bytes[record + t.maskBytes * 2].toInt()
        val sea = t.seas[t.bytes[record + t.maskBytes * 2 + 1].toInt() and 0xff]
        return Water(found, flags and (if (salt) 1 else 2) != 0, sea.takeIf { it.isNotEmpty() && it != "Open ocean" })
    }

    fun isTideless(latitude: Double, longitude: Double): Boolean {
        val t = table ?: return false
        return (t.bytes[t.record(latitude, longitude) + t.maskBytes * 2 + 1].toInt() and 0xff) in t.tideless
    }
}
