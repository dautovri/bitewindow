package com.dautovri.bitecurve.map

import android.app.Application
import android.location.Address
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dautovri.bitecurve.BiteCurveApp
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.core.BiteWindow
import com.dautovri.bitecurve.core.FishRanges
import com.dautovri.bitecurve.core.Forecaster
import com.dautovri.bitecurve.core.HourConditions
import com.dautovri.bitecurve.core.ScorePoint
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.core.SpotContext
import com.dautovri.bitecurve.core.TideStation
import com.dautovri.bitecurve.core.WaterType
import com.dautovri.bitecurve.data.Forecast
import com.dautovri.bitecurve.data.Spot
import com.dautovri.bitecurve.data.SpotTimeZone
import com.dautovri.bitecurve.data.nowSeconds
import com.dautovri.bitecurve.data.startOfDay
import com.dautovri.bitecurve.ui.label
import com.dautovri.bitecurve.ui.nights as nightsIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The part of the world on screen. `east` can pass 180, `west` stay below -180. */
data class MapRegion(val latitude: Double, val longitude: Double, val rect: MapRect) {
    val south: Double get() = MapRect.latitude(rect.y1)
    val north: Double get() = MapRect.latitude(rect.y0)
    val west: Double get() = MapRect.longitude(rect.x0)
    val east: Double get() = MapRect.longitude(rect.x1)
    val latitudeSpan: Double get() = north - south
    val longitudeSpan: Double get() = east - west
}

/**
 * The state behind the water map: weather for a coarse grid under the visible area, the bite
 * index of every grid point for the coming days, and the water the angler tapped.
 * Port of App/BiteWindow/WaterMap/WaterMapModel.swift. Changed on the main thread only.
 */
class WaterMapModel(application: Application) : AndroidViewModel(application) {
    /** Weather at one grid point. */
    private class Cell(val latitude: Double, val longitude: Double, val forecast: Forecast, private val loadedAt: Double = nowSeconds()) {
        /** The colours of the map need no newer forecast than three hours; a missing or saved one is asked for again after a minute. */
        val isFresh: Boolean
            get() {
                val age = nowSeconds() - loadedAt
                return if (forecast.source == Forecast.Source.LIVE) age < 900 || nowSeconds() - (forecast.fetchedAt ?: loadedAt) < 3 * 3600 else age < 60
            }
    }

    private class Sample(val latitude: Double, val longitude: Double, val isSalt: Boolean)

    /** The water temperature at one place; null when nothing is known there. */
    private class Temperature(val latitude: Double, val longitude: Double, val isSalt: Boolean, val celsius: Double?, private val loadedAt: Double = nowSeconds()) {
        val isFresh: Boolean get() = nowSeconds() - loadedAt < if (celsius == null) 300 else 12 * 3600
    }

    data class Grid(val south: Double = 0.0, val west: Double = 0.0, val step: Double = 1.0, val rows: Int = 0, val columns: Int = 0) {
        val points: List<Pair<Double, Double>>
            get() = (0 until rows).flatMap { r -> (0 until columns).map { c -> (south + r * step).coerceIn(-89.0, 89.0) to (west + c * step).wrappedLongitude } }
    }

    /** The index of every grid point from midnight on, every 15 minutes. */
    private class Scores(val grid: Grid = Grid(), val start: Double = 0.0, val salt: List<FloatArray> = emptyList(), val fresh: List<FloatArray> = emptyList()) {
        fun field(time: Double): ScoreField {
            val i = ((time - start) / 900).roundToInt()
            fun pick(all: List<FloatArray>) = all.map { it.getOrElse(i) { Float.NaN } }
            return ScoreField(grid.south, grid.west, grid.step, grid.rows, grid.columns, pick(salt), pick(fresh))
        }
    }

    class ScoredDay(val date: Double, val window: BiteWindow?, val points: List<ScorePoint>)

    class Ranked(val species: Species, val index: Double)

    /** The water the angler picked, and what is known about it. */
    data class Picked(
        val latitude: Double, val longitude: Double, val isSalt: Boolean, val name: String? = null,
        /** The clock of the days and hours shown while this water is open. */
        val zone: ZoneId = ZoneId.systemDefault(),
        /** From the geocoder: the country, for the usual fish, and a town to suggest as the name. */
        val regionCode: String? = null, val town: String? = null,
        val isLoading: Boolean = true,
        /** The geocoder answered or gave up: all there is to know for saving a spot. */
        val isPlaced: Boolean = false,
        /** Picked on a map close enough to mean this very water, not somewhere in the country. */
        val isPrecise: Boolean = true,
        /** The saved spot this is: scored as on the Spots tab. */
        val spot: SpotContext? = null,
        val waterTemp: Double? = null, val tide: TideStation? = null,
        val forecast: Forecast? = null, val days: List<ScoredDay> = emptyList(),
        /** The dark hours at the water, for the same days. */
        val nights: List<ClosedFloatingPointRange<Double>> = emptyList(),
        /** The fish `days` was scored for. */
        val scoredFor: Species = Species.GENERAL,
    ) {
        val hours: List<HourConditions> get() = forecast?.hours ?: emptyList()
        val context: SpotContext
            get() = spot?.let { it.copy(waterTempC = it.waterTempC ?: waterTemp, tide = if (isSalt) tide else null) }
                ?: SpotContext(latitude, longitude, water(latitude, isSalt), Species.GENERAL, waterTempC = waterTemp, tide = tide)
    }

    sealed interface Selection {
        data class Water(val water: Picked) : Selection
        data class Land(val latitude: Double, val longitude: Double, val isPrecise: Boolean = true, val isFar: Boolean = false) : Selection
    }

    /** What is in view, from the bundled maps: works with no signal. */
    class Survey(
        val hasWater: Boolean = true, val isMostlySalt: Boolean = false, val isUncertain: Boolean = false, val sea: String? = null,
        val seaFish: List<Species> = emptyList(), val freshFish: List<Species> = emptyList(),
    ) {
        val fishCount: Int = (seaFish + freshFish).toSet().size
    }

    class Best(val latitude: Double, val longitude: Double, val isSalt: Boolean, val index: Double)

    enum class Status { TOO_WIDE, LOADING, NO_WEATHER, SOME_MISSING }

    private val app = application as BiteCurveApp
    private val service = app.forecasts
    var atlas by mutableStateOf<WaterAtlas?>(null)
        private set
    var region by mutableStateOf<MapRegion?>(null)
        private set
    var species by mutableStateOf(Species.GENERAL)
        private set
    /** The moment the map shows. */
    var time by mutableStateOf(nowSeconds())
        private set
    private var areaZone: ZoneId by mutableStateOf(ZoneId.systemDefault())
    /** The clock on screen: the open water's, else that of the middle of the map. */
    val zone: ZoneId get() = (selection as? Selection.Water)?.water?.zone ?: areaZone
    var field by mutableStateOf(ScoreField())
        private set
    var survey by mutableStateOf(Survey())
        private set
    /** The days of the area, for the kind of water that fills most of the view. */
    private var centerDays by mutableStateOf<List<ScoredDay>>(emptyList())
    private var centerNights by mutableStateOf<List<ClosedFloatingPointRange<Double>>>(emptyList())
    var ranked by mutableStateOf<Map<Species, Double>>(emptyMap())
        private set
    var best by mutableStateOf<Best?>(null)
        private set
    var status by mutableStateOf<Status?>(null)
        private set
    /** When the saved forecast on screen is from; null while it is a fresh one. */
    var offlineSince by mutableStateOf<Double?>(null)
        private set
    var selection by mutableStateOf<Selection?>(null)
        private set
    /** Counts up with every new answer, for the numbers on the saved spots. */
    var answers by mutableIntStateOf(0)
        private set

    /** The water's name on the map as drawn; set by the screen, called on the main thread. */
    var mapName: ((Double, Double) -> String?)? = null
    /** Moves the map: latitude, longitude, zoom. Set by the screen. */
    var onMove: ((Double, Double, Double) -> Unit)? = null

    private val cells = HashMap<Pair<Double, Double>, Cell>()
    private val temperatures = HashMap<Triple<Double, Double, Boolean>, Temperature>()
    /** One point on each kind of water near each grid point in view. */
    private var samples: List<Sample> = emptyList()
    private var centerSea: Pair<Double, Double>? = null
    private var grid = Grid()
    private var scores = Scores()
    private var retries = 0
    /** Live weather came in and the open water has not used it yet, also when a pan stops the load that brought it. */
    private var hasNews = false
    private var askedAgain = 0L
    private var leftAt: Double? = null
    /** The tide at the sea closest to the middle of the map, for the whole view. */
    private var tide: Pair<Pair<Double, Double>?, TideStation?>? = null
    private var loadJob: Job? = null
    private var scoreJob: Job? = null
    private var fieldJob: Job? = null
    private var rankJob: Job? = null
    private var bestJob: Job? = null

    /** The hour the map was last painted for: follows `time` a few times a second while it is dragged. */
    var shownTime by mutableStateOf(0.0)
        private set
    private var pickJob: Job? = null

    val today: Double get() = startOfDay(nowSeconds(), zone)
    val dayStart: Double get() = startOfDay(time, zone)
    val dayEnd: Double get() = startOfDay(time, zone, 1)
    /** The days the bottom bar shows: the tapped water's, else those of the area. */
    val shownDays: List<ScoredDay> get() = (selection as? Selection.Water)?.water?.days?.takeIf { it.isNotEmpty() } ?: centerDays
    /** The dark hours that belong to [shownDays]: the open water's, not those where the map is. */
    val nights: List<ClosedFloatingPointRange<Double>> get() = (selection as? Selection.Water)?.water?.takeIf { it.days.isNotEmpty() }?.nights ?: centerNights
    val shownDay: ScoredDay? get() = dayStart.let { start -> shownDays.firstOrNull { it.date == start } }
    val look: WaterLook get() = WaterLook(this.field, species)

    // Moving

    fun regionChanged(new: MapRegion) {
        if (new == region) return
        region = new
        retries = 0
        load(350)
    }

    private fun load(after: Long) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            delay(after)
            load()
        }
    }

    /** The app went to the background or came back. */
    fun activityChanged(isActive: Boolean) {
        if (!isActive) {
            leftAt = leftAt ?: nowSeconds()
            // No asking again while nobody looks; coming back loads at once.
            loadJob?.cancel()
            return
        }
        val away = nowSeconds() - (leftAt ?: return)
        leftAt = null
        // Back after a while: the hour that was shown is history.
        if (away > 1800 || time < today) time = nowSeconds()
        retries = 0
        load(0)
        val water = (selection as? Selection.Water)?.water
        if (water != null && !water.isLoading && away > 1800) pick(again = water)
    }

    /** Signal again: saved and missing forecasts are asked for at once. */
    fun cameOnline() {
        if (cells.values.none { it.forecast.source != Forecast.Source.LIVE }) return
        cells.values.removeAll { it.forecast.source != Forecast.Source.LIVE }
        retries = 0
        load(500)
    }

    fun showTime(new: Double) {
        time = new.coerceIn(today, startOfDay(nowSeconds(), zone, DAYS.toLong()) - 900)
        // The map repaints at most about seven times a second while the hour is dragged.
        if (fieldJob?.isActive == true) return
        fieldJob = viewModelScope.launch {
            delay(140)
            field = scores.field(time)
            shownTime = time
            fieldJob = null
            rankFish()
            findBest()
        }
    }

    /** The same clock time on another day. */
    fun showDay(date: Double) {
        fun local(t: Double) = Instant.ofEpochSecond(t.toLong()).atZone(zone)
        showTime(local(date).toLocalDate().atTime(local(time).toLocalTime()).atZone(zone).toEpochSecond().toDouble())
    }

    fun choose(fish: Species) {
        if (fish == species) return
        species = fish
        rescore()
        rescoreSelection()
        findBest()
    }

    // Weather under the visible area

    private suspend fun load() {
        val region = region ?: return
        val atlas = atlas ?: withContext(Dispatchers.IO) { WaterAtlas.get(app) }.also { atlas = it }
        surveyWater(atlas, region)
        zoneAt(region.latitude, region.longitude.wrappedLongitude)?.let {
            val before = zone
            // Those days were cut at the old zone's midnight.
            if (!isSameClock(areaZone, it)) centerDays = emptyList()
            areaZone = it
            // The chosen hour can lie outside the seven days that start with today over there.
            if (!isSameClock(before, zone)) showTime(time)
        }
        val new = grid(region)
        if (new.rows * new.columns > MAX_CELLS) {
            // The colours of the last close view say nothing about a continent.
            clearForecast()
            status = Status.TOO_WIDE
            return
        }
        // Nor do the days of the last place about one with no water on the map.
        if (!survey.hasWater) { clearForecast(); status = null; return }
        grid = new
        val wanted = new.points
        val missing = wanted.filter { cells[it]?.isFresh != true }
        val water = temperaturePlaces(region, new.step)
        if (missing.isNotEmpty() || water.isNotEmpty()) {
            if (missing.isNotEmpty()) status = Status.LOADING
            showSaved(missing, water, region)
            coroutineScope {
                val warmth = water.map { async { temperature(it) } }
                for (cell in missing.map { (la, lo) -> async { Cell(la, lo, service.forecast(la, lo, forMap = true)) } }.awaitAll()) {
                    val key = cell.latitude to cell.longitude
                    // An answer without weather never replaces a forecast.
                    if (cell.forecast.hours.isEmpty() && cells[key]?.forecast?.hours?.isNotEmpty() == true) continue
                    cells[key] = cell
                    if (cell.forecast.source == Forecast.Source.LIVE) hasNews = true
                }
                for (t in warmth.awaitAll()) temperatures[Triple(t.latitude, t.longitude, t.isSalt)] = t
            }
        }
        val used = wanted.mapNotNull { cells[it] }
        loadTide(region)
        status = when {
            used.none { it.forecast.hours.isEmpty() } -> null
            used.all { it.forecast.hours.isEmpty() } -> Status.NO_WEATHER
            else -> Status.SOME_MISSING
        }
        offlineSince = used.filter { it.forecast.source == Forecast.Source.CACHED && it.forecast.hours.isNotEmpty() }.mapNotNull { it.forecast.fetchedAt }.minOrNull()
        rescore()
        // Offline or a busy server: ask again by itself, less and less often.
        if (used.any { it.forecast.source != Forecast.Source.LIVE }) {
            retries = min(retries + 1, 5)
            // Not from inside this job, which `load(after)` cancels.
            viewModelScope.launch { load(45_000L shl retries) }
        } else {
            retries = 0
            // Signal again: the open water gets its fresh forecast too. When only its own request
            // failed, it is asked for again at most once a minute.
            val water = (selection as? Selection.Water)?.water
            val isDue = hasNews || System.currentTimeMillis() - askedAgain > 60_000
            if (isDue && water != null && !water.isLoading && water.forecast?.source != Forecast.Source.LIVE) {
                askedAgain = System.currentTimeMillis()
                pick(again = water)
            }
            hasNews = false
        }
    }

    /** What is saved on the phone colours the map at once: a slow server can take twenty seconds. */
    private suspend fun showSaved(places: List<Pair<Double, Double>>, waters: List<Sample>, region: MapRegion) {
        for (place in places) if (cells[place] == null) {
            service.saved(place.first, place.second)?.let { cells[place] = Cell(place.first, place.second, it, loadedAt = 0.0) }
        }
        for (w in waters) {
            val key = Triple(w.latitude, w.longitude, w.isSalt)
            if (temperatures[key] != null) continue
            val found = withContext(Dispatchers.IO) { service.cachedWaterEstimate(w.latitude, w.longitude, w.isSalt) } ?: continue
            if (!w.isSalt || found.source == "sst") temperatures[key] = Temperature(w.latitude, w.longitude, w.isSalt, found.tempC, loadedAt = 0.0)
        }
        // Asked for again afterwards: no key is no answer.
        centerSea?.takeIf { region.latitudeSpan < 6 && tide == null }?.let { sea ->
            service.cachedTideStation(sea.first, sea.second)?.let { tide = null to it }
        }
        if (grid.points.any { cells[it]?.forecast?.hours?.isNotEmpty() == true }) rescore()
    }

    private suspend fun zoneAt(latitude: Double, longitude: Double): ZoneId? =
        withContext(Dispatchers.IO) { SpotTimeZone.waterZoneAt(app, latitude, longitude) }?.let { runCatching { ZoneId.of(it) }.getOrNull() }

    /** Shows another selection, or none, on its own clock. */
    private fun show(new: Selection?) {
        val before = zone
        selection = new
        if (!isSameClock(before, zone)) {
            showTime(time)
            rescore()
        }
    }

    private fun clearForecast() {
        scoreJob?.cancel()
        bestJob?.cancel()
        grid = Grid()
        scores = Scores()
        field = ScoreField()
        centerDays = emptyList()
        best = null
        offlineSince = null
        answers += 1
    }

    private suspend fun loadTide(region: MapRegion) {
        // Over a wide view one station would be wrong for most of it.
        val sea = centerSea.takeIf { region.latitudeSpan < 6 } ?: run { tide = null; return }
        val key = floor(sea.first * 2 + 0.5) to floor(sea.second * 2 + 0.5)
        if (tide?.first == key) return
        val station = service.tideStation(sea.first, sea.second)
        // No answer is not "no station": asked again with the next look at the area.
        tide = (if (station != null || service.tideAnswerSaved(sea.first, sea.second)) key else null) to station
    }

    /**
     * Where to ask for water temperatures: a few waters in view, far from each other. Each fresh
     * one costs the weather server three calls, and water differs little over a small area.
     */
    private fun temperaturePlaces(region: MapRegion, step: Double): List<Sample> {
        val out = ArrayList<Sample>()
        for ((isSalt, limit) in listOf(true to (if (step < 2) 2 else 4), false to (if (step < 2) 1 else if (step < 8) 2 else 3))) {
            val known = temperatures.values.filter { it.isSalt == isSalt && it.isFresh }.map { it.latitude to it.longitude }.toMutableList()
            val left = samples.filter { it.isSalt == isSalt }.sortedBy { apart(it.latitude, it.longitude, region.latitude, region.longitude) }.toMutableList()
            fun gap(s: Sample) = known.minOfOrNull { apart(it.first, it.second, s.latitude, s.longitude) } ?: Double.MAX_VALUE
            // The water in the middle first, then whatever is furthest from all known ones.
            repeat(limit) {
                val next = (if (known.isEmpty()) left.firstOrNull() else left.maxByOrNull(::gap))?.takeIf { gap(it) > max(1.0, step) } ?: return@repeat
                val place = snapped(next)
                out.add(place)
                known.add(place.latitude to place.longitude)
                left.remove(next)
            }
        }
        return out
    }

    /**
     * The same few places for everybody who looks at an area, so one answer of the server serves
     * them all. Lakes are modelled from the air, which is the same half a degree further.
     */
    private fun snapped(sample: Sample): Sample {
        val step = if (sample.isSalt) 0.25 else 0.5
        val latitude = floor(sample.latitude / step + 0.5) * step
        val longitude = (floor(sample.longitude / step + 0.5) * step).wrappedLongitude
        if (sample.isSalt && atlas?.let { it.reader(it.coarse).kind(latitude, longitude) } != WaterTiles.Kind.SALT) return sample
        return Sample(latitude, longitude, sample.isSalt)
    }

    private suspend fun temperature(place: Sample): Temperature {
        val found = service.waterEstimate(place.latitude, place.longitude, place.isSalt, forMap = true)
        // At sea only the satellite counts: the lake model is wrong there.
        return Temperature(place.latitude, place.longitude, place.isSalt, found?.takeIf { !place.isSalt || it.source == "sst" }?.tempC)
    }

    /** Which waters and which fish are in view. */
    private suspend fun surveyWater(atlas: WaterAtlas, region: MapRegion) {
        class Result(val survey: Survey, val samples: List<Sample>, val sea: Pair<Double, Double>?)
        val result = withContext(Dispatchers.Default) {
            val reader = atlas.reader(if (region.latitudeSpan < 1.5) atlas.best(region.latitude, region.longitude) else atlas.coarse)
            val grid = grid(region)
            val salt = HashSet<Species>()
            val fresh = HashSet<Species>()
            val seas = HashMap<String, Int>()
            val waters = HashMap<Triple<Int, Int, Boolean>, FishRanges.Water>()
            val near = HashMap<Triple<Double, Double, Boolean>, Pair<Double, Sample>>()
            var seen = 0
            var saltSeen = 0
            var unsure = 0
            var bestSea = 9.0
            var sea: Pair<Double, Double>? = null
            forEachPoint(region, 48, 1.0) { fx, fy, latitude, longitude ->
                val kind = reader.kind(latitude, longitude)
                if (kind == WaterTiles.Kind.LAND) return@forEachPoint
                val isSalt = kind == WaterTiles.Kind.SALT
                val up = (latitude - grid.south) / grid.step
                val right = (longitude - grid.west).wrappedLongitude / grid.step
                val row = floor(up + 0.5)
                val column = floor(right + 0.5)
                val off = hypot(up - row, right - column)
                val place = Triple(row, column, isSalt)
                if (off < (near[place]?.first ?: 9.0)) near[place] = off to Sample(latitude, longitude, isSalt)
                // The range is the same for a whole half-degree cell.
                val water = waters.getOrPut(Triple(floor(latitude * 2).toInt(), floor(longitude * 2).toInt(), isSalt)) {
                    FishRanges.water(latitude, longitude, isSalt).also { if (isSalt) salt += it.species else fresh += it.species }
                }
                seen += 1
                if (water.isUncertain) unsure += 1
                if (isSalt) {
                    saltSeen += 1
                    water.sea?.let { seas[it] = (seas[it] ?: 0) + 1 }
                    val d = hypot(fx, fy)
                    if (d < bestSea) { bestSea = d; sea = latitude to longitude }
                }
            }
            val order = Collator.getInstance()
            fun named(all: Set<Species>) = all.map { it to it.label(app) }.sortedWith { a, b -> order.compare(a.second, b.second) }.map { it.first }
            Result(
                Survey(seen > 0, saltSeen * 2 > seen, seen > 0 && unsure * 2 > seen, seas.maxByOrNull { it.value }?.key, named(salt), named(fresh)),
                near.values.map { it.second }, sea,
            )
        }
        survey = result.survey
        samples = result.samples
        centerSea = result.sea
        // A chosen fish stays chosen while the map moves, also where it does not live.
        rankFish()
        findBest()
    }

    // Scores

    private fun rescore() {
        scoreJob?.cancel()
        val grid = grid
        val region = region ?: return
        if (grid.rows == 0) return
        val fish = species
        val zone = zone
        val now = nowSeconds()
        val start = today
        val end = startOfDay(now, zone, DAYS.toLong())
        val all = grid.points.map { cells[it] }
        // With weather for some of the area, the rest has no colour rather than a score without it.
        val needsWeather = all.any { it?.forecast?.hours?.isNotEmpty() == true }
        val known = temperatures.values.toList()
        val isSalt = survey.isMostlySalt
        val station = tide?.second
        val longitude = region.longitude.wrappedLongitude
        scoreJob = viewModelScope.launch {
            val nearest = closestCell(region.latitude, longitude) ?: return@launch
            val (new, days, dark) = withContext(Dispatchers.Default) {
                suspend fun series(cell: Cell?, salt: Boolean): FloatArray {
                    coroutineContext.ensureActive()
                    if (cell == null || (needsWeather && cell.forecast.hours.isEmpty())) return FloatArray(0)
                    val context = SpotContext(
                        cell.latitude, cell.longitude, water(cell.latitude, salt), fish,
                        waterTempC = temperature(known, salt, cell.latitude, cell.longitude), tide = station.takeIf { salt },
                    )
                    return Forecaster.curve(context, cell.forecast.hours, start, end, fillMissingWeather = true).map { it.index.toFloat() }.toFloatArray()
                }
                val salt = all.map { async { series(it, true) } }
                val fresh = all.map { async { series(it, false) } }
                val context = SpotContext(
                    region.latitude, longitude, water(region.latitude, isSalt), fish,
                    waterTempC = temperature(known, isSalt, region.latitude, longitude), tide = station.takeIf { isSalt },
                )
                Triple(Scores(grid, start, salt.awaitAll(), fresh.awaitAll()), days(context, nearest.forecast.hours, zone), nightsIn(start..end, region.latitude, longitude))
            }
            scores = new
            centerDays = days
            centerNights = dark
            if (time < start) time = nowSeconds()
            field = new.field(time)
            answers += 1
            rankFish()
            findBest()
        }
    }

    /** The nearest forecast of the shown area; one without weather only when no other has any. */
    private fun closestCell(latitude: Double, longitude: Double, all: List<Cell> = grid.points.mapNotNull { cells[it] }): Cell? =
        all.filter { it.forecast.hours.isNotEmpty() }.ifEmpty { all }.minByOrNull { apart(it.latitude, it.longitude, latitude, longitude) }

    /** How well the shown hour suits each fish in view. */
    private fun rankFish() {
        val region = region ?: return
        val longitude = region.longitude.wrappedLongitude
        val near = closestCell(region.latitude, longitude) ?: cells.values.minByOrNull { apart(it.latitude, it.longitude, region.latitude, longitude) } ?: return
        val survey = survey
        val time = time
        val station = tide?.second
        val known = temperatures.values.toList()
        rankJob?.cancel()
        rankJob = viewModelScope.launch {
            ranked = withContext(Dispatchers.Default) {
                fun all(fish: List<Species>, salt: Boolean) =
                    rank(fish, region.latitude, longitude, salt, near.forecast.hours, temperature(known, salt, region.latitude, longitude), station.takeIf { salt }, time) { isActive }
                (all(survey.seaFish, true) + all(survey.freshFish, false)).groupBy { it.species }.mapValues { (_, r) -> r.maxOf { it.index } }
            }
        }
    }

    /** The water in view with the highest index at the shown hour where the chosen fish lives. */
    private fun findBest() {
        val atlas = atlas ?: return
        val region = region ?: return
        val field = field
        val fish = species
        bestJob?.cancel()
        bestJob = viewModelScope.launch {
            best = withContext(Dispatchers.Default) {
                val reader = atlas.reader(if (region.latitudeSpan < 1.5) atlas.best(region.latitude, region.longitude) else atlas.coarse)
                var found: Best? = null
                // The outer tenth lies under the controls.
                forEachPoint(region, 40, 0.8) { _, _, latitude, longitude ->
                    val kind = reader.kind(latitude, longitude)
                    if (kind == WaterTiles.Kind.LAND) return@forEachPoint
                    val isSalt = kind == WaterTiles.Kind.SALT
                    val value = field.value(latitude, longitude, isSalt)?.toDouble() ?: return@forEachPoint
                    if (value > (found?.index ?: 0.0) + 0.2 && (fish == Species.GENERAL || FishRanges.lives(fish, isSalt, latitude, longitude))) {
                        found = Best(latitude, longitude, isSalt, value)
                    }
                }
                found
            }
        }
    }

    /**
     * The index of each saved spot at the shown hour, with its own fish, water and bank as on the
     * Spots tab: from the forecast saved for it, else from the area's. Spots with neither are left out.
     */
    suspend fun indices(spots: List<Spot>, lastPrefetch: Double): Map<String, Double> {
        // The spots' forecasts were just loaded: what was read before is old.
        if (lastPrefetch != spotsReadFor) {
            spotForecasts.clear()
            spotsReadFor = lastPrefetch
        }
        val field = field
        val time = time
        val fish = species
        val near = grid.points.mapNotNull { cells[it] }
        val known = temperatures.values.toList()
        val station = tide?.second
        return withContext(Dispatchers.Default) {
            val out = HashMap<String, Double>()
            for (spot in spots) {
                ensureActive()
                val own = saved(spot)
                var hours = own.hours.near(time)
                var tide = own.tide
                // The nearest forecast of the shown area, for a spot inside it.
                val area = if (field.value(spot.latitude, spot.longitude, spot.isSalt) == null) null
                else closestCell(spot.latitude, spot.longitude, near)?.forecast
                val isAreaBetter = area != null && isAreaBetter(
                    hours.covers(time), own.fetchedAt, area.hours.covers(time), area.fetchedAt.takeIf { area.source == Forecast.Source.LIVE },
                )
                if (hours.isEmpty() || isAreaBetter) {
                    if (area == null) continue
                    hours = area.hours.near(time)
                    tide = station
                }
                var context = spot.context(service)
                if (fish != Species.GENERAL) context = context.copy(species = fish)
                if (context.waterTempC == null) context = context.copy(waterTempC = temperature(known, spot.isSalt, spot.latitude, spot.longitude))
                if (spot.isSalt) context = context.copy(tide = tide)
                Forecaster.curve(context, hours, time, time, fillMissingWeather = true).firstOrNull()?.let { out[spot.id] = it.index }
            }
            out
        }
    }

    private class SpotForecast(val hours: List<HourConditions>, val fetchedAt: Double?, val tide: TideStation?, val readAt: Double = nowSeconds())

    private var spotsReadFor = 0.0
    private val spotForecasts = java.util.concurrent.ConcurrentHashMap<Pair<Double, Double>, SpotForecast>()

    /** What is saved for the spot's own place; read again after a minute, not on every step of the hour. */
    private suspend fun saved(spot: Spot): SpotForecast {
        val key = spot.latitude to spot.longitude
        spotForecasts[key]?.takeIf { nowSeconds() - it.readAt < 60 }?.let { return it }
        val tide = if (spot.isSalt) service.cachedTideStation(spot.latitude, spot.longitude) else null
        val saved = service.saved(spot.latitude, spot.longitude)
        return SpotForecast(saved?.hours ?: emptyList(), saved?.fetchedAt, tide).also { spotForecasts[key] = it }
    }

    // Picking a water

    /** Close enough that a place on the map means one water. */
    val isClose: Boolean get() = region?.let { min(it.latitudeSpan, it.longitudeSpan) <= 2.3 } ?: false

    fun close() {
        // A water still loading must not come back after it was closed.
        pickJob?.cancel()
        show(null)
    }

    fun tapped(latitude: Double, longitude: Double, toleranceKilometers: Double) {
        val region = region ?: return
        pickJob?.cancel()
        pickJob = viewModelScope.launch {
            val water = withContext(Dispatchers.Default) { WaterAtlas.get(app).nearestWater(latitude, longitude, toleranceKilometers.coerceIn(0.2, 12.0)) }
            // Over a wide view a finger covers whole lakes: fine to look at, too coarse to save.
            val isPrecise = isClose
            if (water == null) show(Selection.Land(latitude, longitude.wrappedLongitude, isPrecise))
            else pick(water.latitude, water.longitude, water.isSalt, isPrecise = isPrecise)
        }
    }

    fun pickNearestWater(from: Selection.Land) {
        pickJob?.cancel()
        pickJob = viewModelScope.launch {
            val water = withContext(Dispatchers.Default) { WaterAtlas.get(app).nearestWater(from.latitude, from.longitude, 60.0) }
            if (water == null) show(from.copy(isFar = true))
            else {
                onMove?.invoke(water.latitude, water.longitude, NEAR_ZOOM)
                pick(water.latitude, water.longitude, water.isSalt)
            }
        }
    }

    fun open(spot: Spot) = pick(spot.latitude, spot.longitude, spot.isSalt, spot.name, spot = spot.context(service), zone = zone(spot))

    private fun zone(spot: Spot): ZoneId? = spot.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() }

    fun pick(latitude: Double, longitude: Double, isSalt: Boolean, name: String? = null, isPrecise: Boolean = true, spot: SpotContext? = null, zone: ZoneId? = null) {
        pickJob?.cancel()
        // Read off the main thread long before the first tap: the map asked for its own zone.
        val clock = zone ?: SpotTimeZone.waterZoneAt(app, latitude, longitude.wrappedLongitude)?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: areaZone
        val start = Picked(latitude, longitude, isSalt, name, zone = clock, isPrecise = isPrecise, spot = spot)
        show(Selection.Water(start))
        // The lake model costs three weather calls: a temperature known close by is as good.
        val known = if (isSalt || spot != null) null else temperatures.values
            .filter { !it.isSalt && it.isFresh && it.celsius != null && apart(it.latitude, it.longitude, latitude, longitude) < 1 }
            .minByOrNull { apart(it.latitude, it.longitude, latitude, longitude) }?.celsius
        pickJob = viewModelScope.launch {
            val forecast = async { service.forecast(latitude, longitude) }
            val warmth = async { known ?: service.waterEstimate(latitude, longitude, isSalt)?.tempC }
            val address: kotlinx.coroutines.Deferred<Address?> = async { address(app, latitude, longitude) }
            val station = async { if (isSalt) service.tideStation(latitude, longitude) else null }
            // What is saved shows at once: a slow server can take twenty seconds.
            var picked = start
            service.saved(latitude, longitude)?.let { old ->
                picked = scored(start.copy(
                    forecast = old, tide = if (isSalt) service.cachedTideStation(latitude, longitude) else null,
                    waterTemp = known ?: withContext(Dispatchers.IO) { service.cachedWaterEstimate(latitude, longitude, isSalt) }?.tempC,
                ))
                show(Selection.Water(picked))
            }
            val place = address.await()
            picked = picked.copy(
                regionCode = place?.countryCode, town = place?.let { it.locality ?: it.subAdminArea ?: it.adminArea },
                name = name ?: mapName?.invoke(latitude, longitude), isPlaced = true,
            )
            if (picked.days.isNotEmpty()) picked = scored(picked)
            show(Selection.Water(picked))
            finish(picked.copy(forecast = forecast.await(), waterTemp = warmth.await(), tide = station.await()))
        }
    }

    private fun pick(again: Picked) = pick(again.latitude, again.longitude, again.isSalt, again.name, again.isPrecise, again.spot, again.zone.takeIf { again.spot != null })

    private fun rescoreSelection() {
        val picked = (selection as? Selection.Water)?.water ?: return
        if (picked.isLoading) {
            // What is saved shows already: its score follows, and the download goes on.
            if (picked.days.isNotEmpty()) viewModelScope.launch {
                val done = scored(picked)
                if ((selection as? Selection.Water)?.water === picked) show(Selection.Water(done))
            }
            return
        }
        pickJob?.cancel()
        pickJob = viewModelScope.launch { finish(picked) }
    }

    private suspend fun finish(picked: Picked) {
        show(Selection.Water(scored(picked).copy(isLoading = false)))
        // Opening a spot can bring a newer forecast: its pin shows the same one.
        if (picked.spot != null && picked.hours.isNotEmpty()) {
            spotForecasts[picked.latitude to picked.longitude] = SpotForecast(picked.hours, picked.forecast?.fetchedAt, picked.tide)
            answers += 1
        }
    }

    /** The days of a water on its own clock, for the chosen fish. */
    private suspend fun scored(picked: Picked): Picked {
        // A saved spot keeps its own fish until one is chosen on the map.
        val fish = species
        val context = if (fish != Species.GENERAL || picked.spot == null) picked.context.copy(species = fish) else picked.context
        val (days, dark) = withContext(Dispatchers.Default) {
            val now = nowSeconds()
            days(context, picked.hours, picked.zone) to
                nightsIn(startOfDay(now, picked.zone)..startOfDay(now, picked.zone, DAYS.toLong()), picked.latitude, picked.longitude)
        }
        // Another fish in the meantime: once more.
        return if (fish != species) scored(picked) else picked.copy(days = days, nights = dark, scoredFor = context.species)
    }

    /** Saves a water as a spot, with the country's usual fish and the right time zone. Port of SpotSaver.swift. */
    fun save(water: Picked, name: String, replacing: List<String> = emptyList()) {
        val kind = water(water.latitude, water.isSalt)
        val country = water.regionCode ?: java.util.Locale.getDefault().country
        val spot = Spot(
            name = name.trim().take(60).ifEmpty { app.getString(R.string.spot_x, app.store.data.value.spots.count { it.id !in replacing } + 1) },
            latitude = water.latitude, longitude = water.longitude, waterRaw = kind.raw,
            speciesRaw = Species.defaultSpecies(country, kind, water.latitude, water.longitude).raw,
            timeZoneId = SpotTimeZone.waterZoneAt(app, water.latitude, water.longitude),
        )
        app.store.addSpot(spot, replacing)
        // From here on it is scored with the spot's own fish, like its pin and the Spots tab.
        val picked = (selection as? Selection.Water)?.water ?: return
        if (picked.latitude != water.latitude || picked.longitude != water.longitude) return
        // Still loading (again): that answer would come back without the spot.
        if (picked.isLoading) return pick(picked.latitude, picked.longitude, picked.isSalt, spot.name, picked.isPrecise, spot.context(service), zone(spot))
        show(Selection.Water(picked.copy(name = spot.name, spot = spot.context(service), zone = zone(spot) ?: picked.zone)))
        rescoreSelection()
    }

    companion object {
        const val DAYS = 7
        /** At most twelve places a view: the weather server's daily budget is shared. */
        private const val MAX_CELLS = 12
        /** About 0.8° over a phone. */
        const val NEAR_ZOOM = 9.0

        fun water(latitude: Double, isSalt: Boolean): WaterType =
            if (isSalt) WaterType.INSHORE_SALT else if (abs(latitude) >= 55) WaterType.COLD_FRESHWATER else WaterType.WARM_FRESHWATER

        private fun isSameClock(a: ZoneId, b: ZoneId): Boolean = listOf(0L, 8L).all {
            val at = Instant.now().plusSeconds(it * 86_400)
            a.rules.getOffset(at) == b.rules.getOffset(at)
        }

        private fun apart(latitude: Double, longitude: Double, latitude2: Double, longitude2: Double): Double =
            hypot(latitude - latitude2, (longitude - longitude2).wrappedLongitude * max(0.1, cos(Math.toRadians(latitude))))

        fun grid(region: MapRegion): Grid {
            var grid = Grid()
            for (step in listOf(1.0, 2.0, 4.0, 8.0, 16.0, 32.0)) {
                val r0 = floor(region.south / step)
                val c0 = floor(region.west / step)
                val rows = (kotlin.math.ceil(region.north / step) - r0).toInt() + 1
                val columns = (kotlin.math.ceil(region.east / step) - c0).toInt() + 1
                grid = Grid(r0 * step, c0 * step, step, rows, columns)
                if (rows * columns <= MAX_CELLS) break
            }
            return grid
        }

        /** `n` by `n` places over the middle `part` of a region, with their offset from its centre (-0.5...0.5). */
        private inline fun forEachPoint(region: MapRegion, n: Int, part: Double, visit: (Double, Double, Double, Double) -> Unit) {
            for (i in 0 until n) for (j in 0 until n) {
                val fy = ((i + 0.5) / n - 0.5) * part
                val fx = ((j + 0.5) / n - 0.5) * part
                val latitude = MapRect.latitude((region.rect.y0 + region.rect.y1) / 2 + fy * region.rect.height)
                visit(fx, fy, latitude, MapRect.longitude((region.rect.x0 + region.rect.x1) / 2 + fx * region.rect.width).wrappedLongitude)
            }
        }

        /** The closest known temperature of that kind of water, if any is near enough to mean something. */
        private fun temperature(known: Collection<Temperature>, isSalt: Boolean, latitude: Double, longitude: Double): Double? =
            known.filter { it.isSalt == isSalt && it.celsius != null }
                .map { apart(it.latitude, it.longitude, latitude, longitude) to it.celsius }
                .filter { it.first < 20 }.minByOrNull { it.first }?.second

        /** Only the hours the score looks at, so ranking many fish stays quick. */
        private fun List<HourConditions>.near(time: Double) = filter { abs(it.time - time) < 60 * 3600 }

        private fun List<HourConditions>.covers(time: Double) = any { abs(it.time - time) <= 3600 }

        /** Whether a spot is better scored from the area's forecast than from its own saved one: that
         *  one has no weather for the hour, or is hours older than a live answer for the area. */
        fun isAreaBetter(ownCovers: Boolean, ownFetchedAt: Double?, areaCovers: Boolean, areaFetchedAt: Double?): Boolean = when {
            !areaCovers -> false
            !ownCovers -> true
            areaFetchedAt == null -> false
            else -> areaFetchedAt - (ownFetchedAt ?: 0.0) > 3 * 3600
        }

        fun rank(
            fish: Collection<Species>, latitude: Double, longitude: Double, isSalt: Boolean, hours: List<HourConditions>,
            waterTemp: Double?, tide: TideStation?, time: Double, goOn: () -> Boolean = { true },
        ): List<Ranked> {
            val near = hours.near(time)
            val water = water(latitude, isSalt)
            return fish.mapNotNull { species ->
                if (!goOn()) return@mapNotNull null
                val context = SpotContext(latitude, longitude, water, species, waterTempC = waterTemp, tide = tide)
                Forecaster.curve(context, near, time, time, fillMissingWeather = true).firstOrNull()?.let { Ranked(species, it.index) }
            }.sortedByDescending { it.index }
        }

        fun days(context: SpotContext, hours: List<HourConditions>, zone: ZoneId, now: Double = nowSeconds()): List<ScoredDay> {
            val today = startOfDay(now, zone)
            val end = startOfDay(now, zone, DAYS.toLong())
            val points = Forecaster.curve(context, hours, today, end, fillMissingWeather = true).filter { it.time < end }.groupBy { startOfDay(it.time, zone) }
            return (0 until DAYS).map { offset ->
                val day = startOfDay(now, zone, offset.toLong())
                val own = points[day] ?: emptyList()
                ScoredDay(day, Forecaster.bestWindow(own, notBefore = if (offset == 0) now - 900 else null), own)
            }
        }
    }
}

/** The point of a curve at the shown moment. */
fun List<WaterMapModel.ScoredDay>.pointAt(time: Double): ScorePoint? =
    firstNotNullOfOrNull { day -> day.points.firstOrNull { abs(it.time - time) <= 450 } }
