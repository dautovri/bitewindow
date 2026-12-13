package com.dautovri.bitecurve.data

import android.content.Context
import com.dautovri.bitecurve.core.Species
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The fish guide's text, read once from assets/fishguide (built by tools/fishguide/build.py,
 * the same files as on iOS) and the phone's language file. English fills anything a
 * translation lacks.
 */
object FishGuide {
    @Serializable data class Credit(val author: String, val license: String, val source: String? = null)
    @Serializable data class LookAlike(val id: String, val tell: String)
    @Serializable data class Length(val typical: List<Double>, val max: Double)

    @Serializable
    data class Entry(
        val id: String,
        val scientific: String,
        val regions: Map<String, String> = emptyMap(),
        val iucn: String? = null,
        val wikidata: String? = null,
        val lengthCm: Length,
        val lookAlikes: List<LookAlike> = emptyList(),
        val baits: List<String> = emptyList(),
        val lures: List<String> = emptyList(),
        val photo: Boolean = false,
        val photoCredit: Credit? = null,
        val name: String,
        val summary: String = "",
        val identify: String = "",
        val where: String = "",
        val `when`: String = "",
        val tactics: String = "",
        val eating: String = "",
        val care: String = "",
    )

    @Serializable private data class File(val species: List<Entry>)

    @Serializable
    private data class Translation(
        val name: String? = null, val summary: String? = null, val identify: String? = null,
        val where: String? = null, val `when`: String? = null, val tactics: String? = null,
        val eating: String? = null, val care: String? = null,
        val baits: List<String>? = null, val lures: List<String>? = null,
        val lookAlikes: Map<String, String>? = null,
    )

    @Serializable private data class TranslationFile(val species: Map<String, Translation> = emptyMap())

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var loaded: Pair<String, Map<String, Entry>>? = null

    /** All entries, keyed by species raw value, in the phone's language. */
    fun entries(context: Context): Map<String, Entry> {
        // The language Android chose for the app's own text, so the guide always matches it.
        val language = context.getString(com.dautovri.bitecurve.R.string.guide_language)
        loaded?.let { (lang, map) -> if (lang == language) return map }
        val assets = context.applicationContext.assets
        val base = runCatching {
            json.decodeFromString<File>(assets.open("fishguide/fishguide.json").bufferedReader().use { it.readText() }).species
        }.getOrDefault(emptyList()).associateBy { it.id }.toMutableMap()
        if (language != "en") {
            runCatching {
                json.decodeFromString<TranslationFile>(assets.open("fishguide/fishguide.$language.json").bufferedReader().use { it.readText() })
            }.getOrNull()?.species?.forEach { (id, t) ->
                val e = base[id] ?: return@forEach
                base[id] = e.copy(
                    name = t.name?.takeIf { it.isNotBlank() } ?: e.name,
                    summary = t.summary ?: e.summary, identify = t.identify ?: e.identify,
                    where = t.where ?: e.where, `when` = t.`when` ?: e.`when`, tactics = t.tactics ?: e.tactics,
                    eating = t.eating ?: e.eating, care = t.care ?: e.care,
                    baits = t.baits?.takeIf { it.size == e.baits.size } ?: e.baits,
                    lures = t.lures?.takeIf { it.size == e.lures.size } ?: e.lures,
                    lookAlikes = e.lookAlikes.map { LookAlike(it.id, t.lookAlikes?.get(it.id) ?: it.tell) },
                )
            }
        }
        loaded = language to base
        return base
    }

    fun entry(context: Context, species: Species): Entry? = entries(context)[species.raw]
}
