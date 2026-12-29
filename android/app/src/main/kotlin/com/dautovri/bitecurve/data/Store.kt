package com.dautovri.bitecurve.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Spots and trips, on the device only: one JSON file, written whole after every change
 * (a temporary file renamed over the old one, so a crash cannot leave half a file).
 */
class Store(
    private val file: File,
    /** Where the file is written: a thread of its own in the app, so typing never waits for the disk. */
    private val writer: Executor = Executor { it.run() },
    /** Told once when writing starts to fail, not for every change after it. */
    private val onWriteFailed: () -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val state = MutableStateFlow(read())
    val data: StateFlow<StoreData> = state

    private fun read(): StoreData =
        runCatching { json.decodeFromString<StoreData>(file.readText()) }.getOrElse {
            // An unreadable store is kept aside rather than overwritten by an empty one.
            if (file.exists()) {
                Log.e("BiteCurve", "store unreadable, kept as store.bad.json", it)
                // An earlier unreadable copy stays too. A full disk must not stop the app from opening.
                val first = File(file.parentFile, "store.bad.json")
                file.renameTo(if (first.exists()) File(file.parentFile, "store.bad-${System.currentTimeMillis()}.json") else first)
            }
            StoreData()
        }

    @Synchronized
    fun update(change: (StoreData) -> StoreData) {
        val next = change(state.value)
        if (next == state.value) return
        // Kept in memory whatever the disk says: the next change writes everything again.
        state.value = next
        writer.execute(::flush)
    }

    private val disk = Any()
    private var written = state.value
    private var failing = false

    /** Writes what is not on the disk yet, and waits for it. Several quick changes are one write. */
    fun flush() = synchronized(disk) {
        val next = state.value
        if (next === written) return
        try {
            write(json.encodeToString(StoreData.serializer(), next))
            written = next
            failing = false
        } catch (e: IOException) {
            Log.e("BiteCurve", "store could not be written", e)
            if (!failing) onWriteFailed()
            failing = true
        }
    }

    private fun write(text: String) {
        val temp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(temp).use {
            it.write(text.toByteArray())
            // On the disk before the rename, or a power cut could leave an empty file under the real name.
            it.fd.sync()
        }
        if (!temp.renameTo(file)) throw IOException("rename failed")
    }

    /** `replacing`: the sample a free user's first own water takes the place of (`SampleSpotRule`), in the same write. */
    fun addSpot(spot: Spot, replacing: List<String> = emptyList()) = update { d ->
        d.copy(
            spots = d.spots.filter { it.id !in replacing } + spot,
            trips = if (replacing.isEmpty()) d.trips else d.trips.map { if (it.spotId in replacing) it.copy(spotId = null) else it },
        )
    }

    fun updateSpot(id: String, change: (Spot) -> Spot) =
        update { d -> d.copy(spots = d.spots.map { if (it.id == id) change(it) else it }) }

    /** Trips logged at a deleted spot stay in the log, without a spot. */
    fun deleteSpot(id: String) = update { d ->
        d.copy(spots = d.spots.filter { it.id != id }, trips = d.trips.map { if (it.spotId == id) it.copy(spotId = null) else it })
    }

    fun addTrip(trip: Trip) = update { it.copy(trips = it.trips + trip) }

    fun updateTrip(id: String, change: (Trip) -> Trip) =
        update { d -> d.copy(trips = d.trips.map { if (it.id == id) change(it) else it }) }

    fun deleteTrip(id: String) = update { d -> d.copy(trips = d.trips.filter { it.id != id }) }

    companion object {
        fun open(context: Context, onWriteFailed: () -> Unit): Store =
            Store(File(context.filesDir, "store.json"), Executors.newSingleThreadExecutor(), onWriteFailed)
    }
}
