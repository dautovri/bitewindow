import BiteCore
import CoreLocation
import MapKit
import Observation

/// The state behind the water map: weather for a coarse grid under the visible area, the bite
/// index of every grid point for the coming days, and the water the angler tapped.
@MainActor
@Observable
final class WaterMapModel {
    /// Weather and water temperature at one grid point.
    struct Cell: Sendable {
        let latitude: Double
        let longitude: Double
        let hours: [HourConditions]
        let source: Forecast.Source
        let fetchedAt: Date?
        var loadedAt = Date()

        /// The colours of the map need no newer forecast than three hours; a missing or saved one
        /// is asked for again after a minute.
        var isFresh: Bool {
            let age = -loadedAt.timeIntervalSinceNow
            switch source {
            case .live: return age < 900 || -(fetchedAt ?? loadedAt).timeIntervalSinceNow < 3 * 3600
            case .sample: return age < 3600
            case .cached: return age < 60
            }
        }
    }

    /// The water temperature at one place; nil when nothing is known there.
    struct Temperature: Sendable {
        let latitude: Double
        let longitude: Double
        let isSalt: Bool
        let celsius: Double?
        var loadedAt = Date()
        var isFresh: Bool { -loadedAt.timeIntervalSinceNow < (celsius == nil ? 300 : 12 * 3600) }
    }

    struct SpotForecast: Sendable {
        let hours: [HourConditions]
        let fetchedAt: Date?
        let tide: TideStation?
    }

    struct Grid: Equatable, Sendable { let south: Double, west: Double, step: Double, rows: Int, columns: Int }

    /// The index of every grid point from midnight on, every 15 minutes.
    struct Scores: Sendable {
        var grid = Grid(south: 0, west: 0, step: 1, rows: 0, columns: 0)
        var start = Date.distantPast
        var salt: [[Float]] = []
        var fresh: [[Float]] = []

        func field(at time: Date) -> ScoreField {
            let i = Int((time.timeIntervalSince(start) / 900).rounded())
            func pick(_ all: [[Float]]) -> [Float] { all.map { $0.indices.contains(i) ? $0[i] : .nan } }
            return ScoreField(south: grid.south, west: grid.west, step: grid.step, rows: grid.rows, columns: grid.columns,
                              salt: pick(salt), fresh: pick(fresh))
        }
    }

    struct Ranked: Identifiable, Equatable, Sendable {
        let species: Species
        let index: Double
        var id: Species { species }
    }

    struct Picked: Equatable {
        var latitude: Double
        var longitude: Double
        var isSalt: Bool
        var name: String?
        /// The clock of the days and hours shown while this water is open.
        var zone = TimeZone.current
        /// What the geocoder said about the point: country and time zone for a saved spot.
        var place = SpotSuggestion()
        var isLoading = true
        /// The geocoder answered or gave up: all there is to know for saving a spot.
        var isPlaced = false
        /// Picked on a map close enough to mean this very water, not somewhere in the country.
        var isPrecise = true
        /// The saved spot this is: scored as on the Spots tab.
        var spot: SpotContext?
        var waterTemp: Double?
        var hours: [HourConditions] = []
        var tide: TideStation?
        var days: [DayOutlooks.ScoredDay] = []
        /// The dark hours at the water, for the same days.
        var nights: [ClosedRange<Date>] = []
        var source: Forecast.Source = .live
        var fetchedAt: Date?
        /// The fish `days` was scored for.
        var scoredFor = Species.general

        static func == (a: Picked, b: Picked) -> Bool {
            a.latitude == b.latitude && a.longitude == b.longitude && a.isLoading == b.isLoading && a.isPlaced == b.isPlaced && a.zone == b.zone && a.fetchedAt == b.fetchedAt && a.waterTemp == b.waterTemp && a.name == b.name && a.days.first?.date == b.days.first?.date && a.days.count == b.days.count && a.scoredFor == b.scoredFor && (a.spot == nil) == (b.spot == nil)
        }

        var context: SpotContext {
            if var spot {
                if spot.waterTempC == nil { spot.waterTempC = waterTemp }
                if isSalt { spot.tide = tide }
                return spot
            }
            return SpotContext(latitude: latitude, longitude: longitude, water: WaterMapModel.water(latitude: latitude, isSalt: isSalt),
                               species: .general, waterTempC: waterTemp, tide: tide)
        }
    }

    enum Selection: Equatable {
        case water(Picked)
        /// `isPrecise` as in `Picked`.
        case land(latitude: Double, longitude: Double, isPrecise: Bool)
    }

    private(set) var region: MKCoordinateRegion
    private(set) var target: MKCoordinateRegion
    private(set) var moves = 0
    var species = Species.general { didSet { if species != oldValue { rescore(); refreshSelection() } } }
    /// The moment the map shows.
    private(set) var time: Date
    /// The hour the map was last painted for: follows `time` a few times a second while it is dragged.
    private(set) var shownTime: Date
    private var areaZone = TimeZone.current
    /// The clock on screen: the open water's, else that of the middle of the map.
    var timeZone: TimeZone { Self.zone(of: selection) ?? areaZone }
    private(set) var scores = Scores()
    private(set) var field = ScoreField()
    private(set) var isLoading = false
    private(set) var hasWater = true
    /// The days of the area, for the kind of water that fills most of the view.
    private(set) var centerDays: [DayOutlooks.ScoredDay] = []
    private(set) var centerNights: [ClosedRange<Date>] = []
    private(set) var centerIsSalt = false
    private(set) var seaFish: [Species] = []
    private(set) var freshFish: [Species] = []
    private(set) var ranked: [Species: Double] = [:]
    private(set) var isUncertain = false
    private(set) var sea: String?
    private(set) var offlineSince: Date?
    /// No forecast at all, not even a saved one: light, moon and tide still count.
    private(set) var isWithoutWeather = false
    /// Part of the area has no forecast and stays without colour.
    private(set) var isPartial = false
    /// The view is so wide that no forecast is loaded for it.
    private(set) var isTooWide = false
    /// Counts up whenever the area on screen was looked at anew.
    private(set) var surveys = 0
    /// Counts up when the saved spots' own forecasts were read again.
    private(set) var spotReads = 0
    /// Whether the open water shows beside the map and not in a sheet.
    @ObservationIgnored var isWide = false
    var selection: Selection? {
        didSet {
            // A water still loading must not come back after it was closed or replaced.
            if case .water = selection {} else { pickTask?.cancel() }
            // The chosen hour can lie outside the seven days that start with today over there.
            if !Self.isSameClock(Self.zone(of: oldValue) ?? areaZone, timeZone) {
                setTime(time)
                rescore()
            }
        }
    }

    private static func zone(of selection: Selection?) -> TimeZone? {
        guard case .water(let water) = selection else { return nil }
        return water.zone
    }

    private static func isSameClock(_ a: TimeZone, _ b: TimeZone) -> Bool {
        let now = Date(), later = now.addingTimeInterval(8 * 86_400)
        return a.secondsFromGMT(for: now) == b.secondsFromGMT(for: now) && a.secondsFromGMT(for: later) == b.secondsFromGMT(for: later)
    }

    @ObservationIgnored private var cells: [String: Cell] = [:]
    @ObservationIgnored private var temperatures: [String: Temperature] = [:]
    /// What is saved for each spot's own place: its pin shows it with no signal and in any view.
    @ObservationIgnored private var spotForecasts: [String: SpotForecast] = [:]
    /// One point on each kind of water near each grid point in view.
    @ObservationIgnored private var samples: [Sample] = []
    @ObservationIgnored private var retries = 0
    /// Live weather came in and the open water has not used it yet, also when a pan stops the load that brought it.
    @ObservationIgnored private var hasNews = false
    @ObservationIgnored private var askedAgain = Date.distantPast
    @ObservationIgnored private var leftAt: Date?
    @ObservationIgnored private var grid = Grid(south: 0, west: 0, step: 1, rows: 0, columns: 0)
    @ObservationIgnored private var loadTask: Task<Void, Never>?
    @ObservationIgnored private var scoreTask: Task<Void, Never>?
    @ObservationIgnored private var fieldTask: Task<Void, Never>?
    @ObservationIgnored private var pickTask: Task<Void, Never>?
    /// The tide at the sea closest to the middle of the map, for the whole view.
    @ObservationIgnored private var tide: (key: String, station: TideStation?)?
    @ObservationIgnored private var centerSea: (latitude: Double, longitude: Double)?

    nonisolated static let dayCount = 7

    init() {
        // It opens where it was left; the first time the view moves it to a spot or the country.
        var start = MKCoordinateRegion(center: .init(latitude: 30, longitude: 10), span: .init(latitudeDelta: 90, longitudeDelta: 90))
        if let saved = UserDefaults.standard.array(forKey: "waterMapRegion") as? [Double], saved.count == 4 {
            start = MKCoordinateRegion(center: .init(latitude: saved[0], longitude: saved[1]), span: .init(latitudeDelta: saved[2], longitudeDelta: saved[3]))
        }
        #if DEBUG
        // `-BCWater 54.4,10.3,1.2` opens the map there (screenshots).
        if let raw = UserDefaults.standard.string(forKey: "BCWater") {
            let p = raw.split(separator: ",").compactMap { Double($0) }
            if p.count == 3 { start = MKCoordinateRegion(center: .init(latitude: p[0], longitude: p[1]), span: .init(latitudeDelta: p[2], longitudeDelta: p[2] * 1.4)) }
        }
        #endif
        region = start
        target = start
        let now = Date()
        time = now
        shownTime = now
    }

    nonisolated static func water(latitude: Double, isSalt: Bool) -> WaterType {
        isSalt ? .inshoreSalt : (abs(latitude) >= ColdWaterHint.coldLatitude ? .coldFreshwater : .warmFreshwater)
    }

    var calendar: Calendar {
        var calendar = Calendar.current
        calendar.timeZone = timeZone
        return calendar
    }

    var today: Date { calendar.startOfDay(for: Date()) }
    var dayStart: Date { calendar.startOfDay(for: time) }
    var dayOffset: Int { calendar.dateComponents([.day], from: today, to: dayStart).day ?? 0 }
    var fishCount: Int { Set(seaFish).union(freshFish).count }
    /// The days the bottom bar shows: the tapped water's, else those of the area.
    var isWaterOpen: Bool { if case .water = selection { true } else { false } }
    var shownDays: [DayOutlooks.ScoredDay] {
        if case .water(let water) = selection, !water.days.isEmpty { return water.days }
        return centerDays
    }
    /// The dark hours that belong to `shownDays`: the open water's, not those where the map is.
    var shownNights: [ClosedRange<Date>] {
        if case .water(let water) = selection, !water.days.isEmpty { return water.nights }
        return centerNights
    }
    var shownDay: DayOutlooks.ScoredDay? { shownDays.first { $0.date == dayStart } }
    var look: WaterRenderer.Look { .init(field: field, species: species) }

    /// The map was never moved on this device, and has not been placed yet.
    @ObservationIgnored var needsFirstPlace = UserDefaults.standard.array(forKey: "waterMapRegion") == nil

    // MARK: Moving

    func move(to region: MKCoordinateRegion) {
        target = region
        moves += 1
    }

    func move(to center: CLLocationCoordinate2D, span: Double) {
        target = MKCoordinateRegion(center: center, span: .init(latitudeDelta: span, longitudeDelta: span * 1.3))
        moves += 1
    }

    func regionChanged(_ new: MKCoordinateRegion) {
        region = new
        // Not the world it opens on before the first place is known: offline that would stick.
        if new.span.latitudeDelta < 60 { UserDefaults.standard.set([new.center.latitude, new.center.longitude, new.span.latitudeDelta, new.span.longitudeDelta], forKey: "waterMapRegion") }
        retries = 0
        load(after: .milliseconds(350))
    }

    private func load(after delay: Duration) {
        loadTask?.cancel()
        loadTask = Task {
            try? await Task.sleep(for: delay)
            guard !Task.isCancelled else { return }
            await load()
        }
    }

    /// The app went to the background or came back.
    func activityChanged(isActive: Bool) {
        guard isActive else {
            leftAt = leftAt ?? Date()
            return
        }
        guard let away = leftAt.map({ -$0.timeIntervalSinceNow }) else { return }
        leftAt = nil
        // Back after a while: the hour that was shown is history.
        if away > 1800 || time < today { time = Date() }
        retries = 0
        load(after: .zero)
        if case .water(let water) = selection, !water.isLoading, away > 1800 { pick(again: water) }
    }

    func setTime(_ new: Date) {
        let end = calendar.midnight(daysAfter: today, Self.dayCount) ?? new
        time = min(max(new, today), end.addingTimeInterval(-900))
        // The map repaints at most about seven times a second while the hour is dragged.
        guard fieldTask == nil else { return }
        fieldTask = Task {
            try? await Task.sleep(for: .milliseconds(140))
            fieldTask = nil
            field = scores.field(at: time)
            shownTime = time
            rankFish()
        }
    }

    func setDay(_ offset: Int) {
        guard let day = calendar.midnight(daysAfter: today, offset) else { return }
        // The same clock time on the other day.
        let clock = calendar.dateComponents([.hour, .minute], from: time)
        setTime(calendar.date(bySettingHour: clock.hour ?? 12, minute: clock.minute ?? 0, second: 0, of: day) ?? day)
    }

    // MARK: Weather under the visible area

    private static func grid(for region: MKCoordinateRegion) -> Grid {
        let south = region.center.latitude - region.span.latitudeDelta / 2, north = south + region.span.latitudeDelta
        let west = region.center.longitude - region.span.longitudeDelta / 2, east = west + region.span.longitudeDelta
        for step in [1.0, 2, 4, 8, 16, 32] {
            let r0 = (south / step).rounded(.down), r1 = (north / step).rounded(.up)
            let c0 = (west / step).rounded(.down), c1 = (east / step).rounded(.up)
            let rows = Int(r1 - r0) + 1, columns = Int(c1 - c0) + 1
            // At most twelve places a view: the weather server's daily budget is shared.
            if rows * columns <= 12 || step == 32 { return Grid(south: r0 * step, west: c0 * step, step: step, rows: rows, columns: columns) }
        }
        return Grid(south: south, west: west, step: 1, rows: 0, columns: 0)
    }

    private func load() async {
        surveyWater()
        findTimeZone()
        let new = Self.grid(for: region)
        isTooWide = new.rows * new.columns > 12
        guard !isTooWide else {
            // The colours of the last close view say nothing about a continent.
            clearForecast()
            return
        }
        // Nor do the days of the last place about one with no water on the map.
        guard hasWater else {
            clearForecast()
            return
        }
        grid = new
        let wanted = Self.points(of: new)
        let missing = wanted.filter { cells[Self.key($0.latitude, $0.longitude)]?.isFresh != true }
        let water = temperaturePlaces(step: new.step)
        isLoading = !missing.isEmpty
        if !missing.isEmpty || !water.isEmpty {
            await showSaved(missing, water)
            guard !Task.isCancelled else { return }
            async let warmth = Self.temperatures(at: water)
            await withTaskGroup(of: Cell.self) { group in
                for point in missing { group.addTask { await Self.fetch(latitude: point.latitude, longitude: point.longitude) } }
                for await cell in group {
                    let key = Self.key(cell.latitude, cell.longitude)
                    // An answer without weather never replaces a forecast.
                    if cell.hours.isEmpty, let old = cells[key], !old.hours.isEmpty { continue }
                    cells[key] = cell
                    if cell.source == .live { hasNews = true }
                }
            }
            for found in await warmth { temperatures[Self.key(found)] = found }
        }
        guard !Task.isCancelled else { return }
        let used = wanted.compactMap { cells[Self.key($0.latitude, $0.longitude)] }
        await loadTide()
        guard !Task.isCancelled else { return }
        isLoading = false
        isWithoutWeather = !used.isEmpty && used.allSatisfy { $0.hours.isEmpty }
        isPartial = !isWithoutWeather && used.contains { $0.hours.isEmpty }
        offlineSince = used.filter { $0.source == .cached && !$0.hours.isEmpty }.compactMap(\.fetchedAt).min()
        rescore()
        // Offline or a busy server: ask again by itself, less and less often.
        if used.contains(where: { $0.source == .cached }) {
            retries = min(retries + 1, 5)
            load(after: .seconds(45 * (1 << retries)))
        } else {
            retries = 0
            // Signal again: the open water gets its fresh forecast too. When only its own request
            // failed, it is asked for again at most once a minute.
            if case .water(let water) = selection, !water.isLoading, water.source == .cached, hasNews || askedAgain.timeIntervalSinceNow < -60 {
                askedAgain = .now
                pick(again: water)
            }
            hasNews = false
        }
    }

    /// What is saved on the phone colours the map at once: a slow server can take twenty seconds.
    private func showSaved(_ places: [(latitude: Double, longitude: Double)], _ waters: [Sample]) async {
        let places = places.filter { cells[Self.key($0.latitude, $0.longitude)] == nil }
        let sea = centerSea.flatMap { region.span.latitudeDelta < 6 && tide == nil ? $0 : nil }
        let (saved, warmth, station) = await Task.detached(priority: .userInitiated) { () -> ([Cell], [Temperature], TideStation?) in
            let service = ForecastService.shared
            return (places.compactMap { place in
                service.cached(latitude: place.latitude, longitude: place.longitude).map {
                    Cell(latitude: place.latitude, longitude: place.longitude, hours: $0.hours, source: .cached, fetchedAt: $0.fetchedAt, loadedAt: .distantPast)
                }
            }, waters.compactMap { place in
                guard let found = service.cachedWaterEstimate(latitude: place.latitude, longitude: place.longitude, isSalt: place.isSalt),
                      !place.isSalt || found.source == .sst else { return nil }
                return Temperature(latitude: place.latitude, longitude: place.longitude, isSalt: place.isSalt, celsius: found.tempC, loadedAt: .distantPast)
            }, sea.flatMap { service.cachedTideStation(latitude: $0.latitude, longitude: $0.longitude) })
        }.value
        guard !Task.isCancelled else { return }
        for cell in saved { cells[Self.key(cell.latitude, cell.longitude)] = cell }
        for found in warmth where temperatures[Self.key(found)] == nil { temperatures[Self.key(found)] = found }
        // Asked for again below: the empty key is no answer.
        if let station { tide = ("", station) }
        if Self.points(of: grid).contains(where: { cells[Self.key($0.latitude, $0.longitude)]?.hours.isEmpty == false }) { rescore() }
    }

    private func clearForecast() {
        scoreTask?.cancel()
        grid = Grid(south: 0, west: 0, step: 1, rows: 0, columns: 0)
        scores = Scores()
        field = ScoreField()
        shownTime = time
        centerDays = []
        isLoading = false
        isPartial = false
        isWithoutWeather = false
        offlineSince = nil
    }

    private func loadTide() async {
        // Over a wide view one station would be wrong for most of it.
        guard let sea = centerSea, region.span.latitudeDelta < 6 else { tide = nil; return }
        let key = "\((sea.latitude * 2).rounded()),\((sea.longitude * 2).rounded())"
        guard tide?.key != key else { return }
        let station = await ForecastService.shared.tideStation(latitude: sea.latitude, longitude: sea.longitude)
        guard !Task.isCancelled else { return }
        // No answer is not "no station": asked again with the next look at the area.
        let isAnswered = station != nil || ForecastService.shared.hasTideAnswer(latitude: sea.latitude, longitude: sea.longitude)
        tide = (isAnswered ? key : "", station)
    }

    private nonisolated static func key(_ latitude: Double, _ longitude: Double) -> String { "\(latitude),\(longitude)" }
    private static func key(_ t: Temperature) -> String { "\(t.isSalt)\(key(t.latitude, t.longitude))" }

    private static func points(of grid: Grid) -> [(latitude: Double, longitude: Double)] {
        (0..<grid.rows).flatMap { r in (0..<grid.columns).map { c in
            (min(89, max(-89, grid.south + Double(r) * grid.step)), (grid.west + Double(c) * grid.step).wrappedLongitude)
        } }
    }

    private struct Sample { let latitude: Double, longitude: Double, isSalt: Bool }

    private nonisolated static func apart(_ a: (Double, Double), _ b: (Double, Double)) -> Double {
        hypot(a.0 - b.0, (a.1 - b.1).wrappedLongitude * max(0.1, cos(a.0 * .pi / 180)))
    }

    /// Where to ask for water temperatures: a few waters in view, far from each other. Each fresh
    /// one costs the weather server three calls, and water differs little over a small area.
    private func temperaturePlaces(step: Double) -> [Sample] {
        var out: [Sample] = []
        for (isSalt, limit) in [(true, step < 2 ? 2 : 4), (false, step < 2 ? 1 : step < 8 ? 2 : 3)] {
            var known = temperatures.values.filter { $0.isSalt == isSalt && $0.isFresh }.map { ($0.latitude, $0.longitude) }
            let center = (region.center.latitude, region.center.longitude)
            var left = samples.filter { $0.isSalt == isSalt }.sorted { Self.apart(($0.latitude, $0.longitude), center) < Self.apart(($1.latitude, $1.longitude), center) }
            // The water in the middle first, then whatever is furthest from all known ones.
            for _ in 0..<limit {
                guard let next = known.isEmpty ? left.first : left.max(by: { a, b in
                    (known.map { Self.apart($0, (a.latitude, a.longitude)) }.min() ?? 0) < (known.map { Self.apart($0, (b.latitude, b.longitude)) }.min() ?? 0)
                }) else { break }
                let gap = known.map { Self.apart($0, (next.latitude, next.longitude)) }.min() ?? .infinity
                guard gap > max(1, step) else { break }
                let place = Self.snapped(next)
                out.append(place)
                known.append((place.latitude, place.longitude))
                left.removeAll { $0.latitude == next.latitude && $0.longitude == next.longitude }
            }
        }
        return out
    }

    /// The same few places for everybody who looks at an area, so one answer of the server serves
    /// them all. Lakes are modelled from the air, which is the same half a degree further.
    private static func snapped(_ sample: Sample) -> Sample {
        let step = sample.isSalt ? 0.25 : 0.5
        let latitude = (sample.latitude / step).rounded() * step, longitude = ((sample.longitude / step).rounded() * step).wrappedLongitude
        if sample.isSalt {
            var reader = WaterTiles.Reader(.coarse)
            guard reader.kind(latitude: latitude, longitude: longitude) == .salt else { return sample }
        }
        return Sample(latitude: latitude, longitude: longitude, isSalt: sample.isSalt)
    }

    private nonisolated static func temperatures(at places: [Sample]) async -> [Temperature] {
        await withTaskGroup(of: Temperature.self) { group in
            for place in places {
                group.addTask {
                    let found = await ForecastService.shared.waterEstimate(latitude: place.latitude, longitude: place.longitude, isSalt: place.isSalt, forMap: true)
                    // At sea only the satellite counts: the lake model is wrong there.
                    let isUsable = !place.isSalt || found?.source == .sst
                    return Temperature(latitude: place.latitude, longitude: place.longitude, isSalt: place.isSalt, celsius: isUsable ? found?.tempC : nil)
                }
            }
            return await group.reduce(into: []) { $0.append($1) }
        }
    }

    /// The closest known temperature of that kind of water, if any is near enough to mean something.
    private nonisolated static func temperature(_ known: [Temperature], isSalt: Bool, latitude: Double, longitude: Double) -> Double? {
        known.lazy.filter { $0.isSalt == isSalt && $0.celsius != nil }
            .map { (apart(($0.latitude, $0.longitude), (latitude, longitude)), $0.celsius) }
            .filter { $0.0 < 20 }
            .min { $0.0 < $1.0 }?.1
    }

    private static func fetch(latitude: Double, longitude: Double) async -> Cell {
        let weather = await ForecastService.shared.forecast(latitude: latitude, longitude: longitude, forMap: true)
        return Cell(latitude: latitude, longitude: longitude, hours: weather.hours, source: weather.source, fetchedAt: weather.fetchedAt)
    }

    /// From the table in the app: no network, and nobody is told where the map looks.
    private func findTimeZone() {
        let latitude = region.center.latitude, longitude = region.center.longitude.wrappedLongitude
        let zone = TzLookup.waterZone(latitude: latitude, longitude: longitude)
            ?? TimeZone(secondsFromGMT: Int((longitude / 15).rounded()) * 3600) ?? areaZone
        guard zone != areaZone else { return }
        let before = timeZone
        // Those days were cut at the old zone's midnight.
        if !Self.isSameClock(areaZone, zone) { centerDays = [] }
        areaZone = zone
        if !Self.isSameClock(before, timeZone) { setTime(time) }
    }

    /// Which waters and which fish are in view, from the bundled maps: works with no signal.
    private func surveyWater() {
        var reader = WaterTiles.Reader(region.span.latitudeDelta < 1.5 ? .best(latitude: region.center.latitude, longitude: region.center.longitude) : .coarse)
        var salt = Set<Species>(), fresh = Set<Species>(), seas: [String: Int] = [:], unsure = 0, seen = 0, saltSeen = 0
        var bestSea: (d: Double, latitude: Double, longitude: Double)?
        let grid = Self.grid(for: region)
        var near: [String: (d: Double, sample: Sample)] = [:]
        let n = 48
        for i in 0..<n {
            for j in 0..<n {
                let fy = (Double(i) + 0.5) / Double(n) - 0.5, fx = (Double(j) + 0.5) / Double(n) - 0.5
                let latitude = region.center.latitude + fy * region.span.latitudeDelta
                let longitude = (region.center.longitude + fx * region.span.longitudeDelta).wrappedLongitude
                guard abs(latitude) < 89 else { continue }
                let kind = reader.kind(latitude: latitude, longitude: longitude)
                guard kind != .land else { continue }
                let isSalt = kind == .salt
                let row = ((latitude - grid.south) / grid.step).rounded(), column = ((longitude - grid.west).wrappedLongitude / grid.step).rounded()
                let place = "\(isSalt),\(row),\(column)"
                let off = hypot((latitude - grid.south) / grid.step - row, (longitude - grid.west).wrappedLongitude / grid.step - column)
                if off < near[place]?.d ?? 9 { near[place] = (off, Sample(latitude: latitude, longitude: longitude, isSalt: isSalt)) }
                let water = FishRanges.shared.water(latitude: latitude, longitude: longitude, salt: isSalt)
                if isSalt { salt.formUnion(water.species) } else { fresh.formUnion(water.species) }
                if isSalt, let name = water.sea { seas[name, default: 0] += 1 }
                seen += 1
                if water.isUncertain { unsure += 1 }
                let d = hypot(fx, fy)
                if isSalt { saltSeen += 1 }
                if isSalt, d < bestSea?.d ?? 9 { bestSea = (d, latitude, longitude) }
            }
        }
        hasWater = seen > 0
        samples = near.values.map(\.sample)
        surveys += 1
        centerIsSalt = saltSeen * 2 > seen
        centerSea = bestSea.map { ($0.latitude, $0.longitude) }
        isUncertain = seen > 0 && unsure * 2 > seen
        sea = seas.max { $0.value < $1.value }?.key
        let byName: (Species, Species) -> Bool = { $0.localizedName.localizedStandardCompare($1.localizedName) == .orderedAscending }
        seaFish = salt.sorted(by: byName)
        freshFish = fresh.sorted(by: byName)
        // A chosen fish stays chosen while the map moves, also where it does not live.
        rankFish()
    }

    // MARK: Scores

    private func rescore() {
        scoreTask?.cancel()
        let grid = grid, species = species, start = today, days = Self.dayCount, calendar = calendar
        guard grid.rows > 0 else { return }
        let all = Self.points(of: grid).map { cells[Self.key($0.latitude, $0.longitude)] }
        // With weather for some of the area, the rest has no colour rather than a score without it.
        let needsWeather = all.contains { $0?.hours.isEmpty == false }
        let near = closestCell(latitude: region.center.latitude, longitude: region.center.longitude)
        let known = Array(temperatures.values)
        let center = region.center, isSalt = centerIsSalt, tide = tide?.station
        scoreTask = Task {
            let work = Task.detached(priority: .userInitiated) { () -> (Scores, [DayOutlooks.ScoredDay], [ClosedRange<Date>])? in
                let end = calendar.midnight(daysAfter: start, days) ?? start.addingTimeInterval(Double(days) * 86_400)
                func series(_ cell: Cell?, salt: Bool) -> [Float] {
                    guard let cell, !cell.hours.isEmpty || !needsWeather, !Task.isCancelled else { return [] }
                    let context = SpotContext(latitude: cell.latitude, longitude: cell.longitude, water: WaterMapModel.water(latitude: cell.latitude, isSalt: salt),
                                              species: species, waterTempC: WaterMapModel.temperature(known, isSalt: salt, latitude: cell.latitude, longitude: cell.longitude), tide: salt ? tide : nil)
                    return WaterMapModel.curve(context, hours: cell.hours, from: start, to: end).map { Float($0.index) }
                }
                var scores = Scores(grid: grid, start: start)
                scores.salt = all.map { series($0, salt: true) }
                scores.fresh = all.map { series($0, salt: false) }
                guard !Task.isCancelled, let near else { return nil }
                let context = SpotContext(latitude: center.latitude, longitude: center.longitude, water: WaterMapModel.water(latitude: center.latitude, isSalt: isSalt),
                                          species: species, waterTempC: WaterMapModel.temperature(known, isSalt: isSalt, latitude: center.latitude, longitude: center.longitude), tide: isSalt ? tide : nil)
                let scored = WaterMapModel.days(context, hours: near.hours, calendar: calendar)
                return (scores, scored, Daylight.nights(from: start, to: end, latitude: center.latitude, longitude: center.longitude))
            }
            guard let result = await withTaskCancellationHandler(operation: { await work.value }, onCancel: { work.cancel() }), !Task.isCancelled else { return }
            scores = result.0
            centerDays = result.1
            centerNights = result.2
            if time < start { time = Date() }
            field = scores.field(at: time)
            shownTime = time
            rankFish()
        }
    }

    @ObservationIgnored private var rankTask: Task<Void, Never>?

    /// How well the shown hour suits each fish in view.
    private func rankFish() {
        guard let near = closestCell(latitude: region.center.latitude, longitude: region.center.longitude) ?? cells.values.min(by: { distance($0) < distance($1) }) else { return }
        let sea = seaFish, fresh = freshFish, time = time, center = region.center, tide = tide?.station
        let known = Array(temperatures.values)
        let saltTemp = Self.temperature(known, isSalt: true, latitude: center.latitude, longitude: center.longitude)
        let freshTemp = Self.temperature(known, isSalt: false, latitude: center.latitude, longitude: center.longitude)
        rankTask?.cancel()
        rankTask = Task {
            let work = Task.detached(priority: .utility) {
                let salt = Self.rank(sea, latitude: center.latitude, longitude: center.longitude, isSalt: true, hours: near.hours, waterTemp: saltTemp, tide: tide, at: time)
                let sweet = Self.rank(fresh, latitude: center.latitude, longitude: center.longitude, isSalt: false, hours: near.hours, waterTemp: freshTemp, tide: nil, at: time)
                return Dictionary((salt + sweet).map { ($0.species, $0.index) }, uniquingKeysWith: max)
            }
            let result = await withTaskCancellationHandler { await work.value } onCancel: { work.cancel() }
            if !Task.isCancelled { ranked = result }
        }
    }

    /// The nearest forecast of the shown area; one without weather only when no other has any.
    private func closestCell(latitude: Double, longitude: Double) -> Cell? {
        let all = Self.points(of: grid).compactMap { cells[Self.key($0.latitude, $0.longitude)] }
        let known = all.filter { !$0.hours.isEmpty }
        return (known.isEmpty ? all : known).min {
            Self.apart(($0.latitude, $0.longitude), (latitude, longitude)) < Self.apart(($1.latitude, $1.longitude), (latitude, longitude))
        }
    }

    private func distance(_ cell: Cell) -> Double {
        Self.apart((cell.latitude, cell.longitude), (region.center.latitude, region.center.longitude))
    }

    nonisolated static func rank(_ fish: [Species], latitude: Double, longitude: Double, isSalt: Bool, hours: [HourConditions],
                                 waterTemp: Double?, tide: TideStation?, at time: Date) -> [Ranked] {
        // Only the hours the score looks at, so ranking twenty fish stays quick.
        let near = hours.filter { abs($0.time.timeIntervalSince(time)) < 60 * 3600 }
        let water: WaterType = isSalt ? .inshoreSalt : (abs(latitude) >= 55 ? .coldFreshwater : .warmFreshwater)
        return fish.compactMap { species -> Ranked? in
            guard !Task.isCancelled else { return nil }
            let context = SpotContext(latitude: latitude, longitude: longitude, water: water, species: species, waterTempC: waterTemp, tide: tide)
            return curve(context, hours: near, from: time, to: time).first.map { Ranked(species: species, index: $0.index) }
        }
        .sorted { $0.index > $1.index }
    }

    private nonisolated static func shown(_ hours: [HourConditions], at time: Date) -> [HourConditions] {
        hours.filter { abs($0.time.timeIntervalSince(time)) < 60 * 3600 }
    }

    /// Reads the forecasts saved for the spots. No network.
    func readSpots(_ spots: [SpotContext]) async {
        let read = await Task.detached(priority: .userInitiated) {
            Dictionary(spots.map { spot -> (String, SpotForecast) in
                let service = ForecastService.shared
                let saved = service.cached(latitude: spot.latitude, longitude: spot.longitude)
                return (WaterMapModel.key(spot.latitude, spot.longitude),
                        SpotForecast(hours: saved?.hours ?? [], fetchedAt: saved?.fetchedAt,
                                     tide: spot.water.isSalt ? service.cachedTideStation(latitude: spot.latitude, longitude: spot.longitude) : nil))
            }, uniquingKeysWith: { a, _ in a })
        }.value
        guard !Task.isCancelled else { return }
        spotForecasts = read
        spotReads += 1
    }

    /// The index of a saved spot at the shown hour, with its own fish, water and bank as on the
    /// Spots tab: from the forecast saved for it, or from the area's where that knows more.
    /// Nil with neither.
    func index(of spot: SpotContext) -> Double? {
        let time = shownTime
        let own = spotForecasts[Self.key(spot.latitude, spot.longitude)], area = areaCell(at: spot)
        if let own {
            let hours = Self.shown(own.hours, at: time)
            let isAreaBetter = area.map {
                Self.isAreaBetter(ownCovers: Self.covers(hours, time), ownFetchedAt: own.fetchedAt,
                                  areaCovers: Self.covers($0.hours, time), areaFetchedAt: $0.source == .live ? $0.fetchedAt : nil)
            } ?? false
            if !hours.isEmpty, !isAreaBetter { return index(of: spot, hours: hours, tide: own.tide) }
        }
        guard let area else { return nil }
        return index(of: spot, hours: Self.shown(area.hours, at: time), tide: tide?.station)
    }

    /// Whether a spot is better scored from the area's forecast than from its own saved one: that
    /// one has no weather for the hour, or is hours older than a live answer for the area.
    nonisolated static func isAreaBetter(ownCovers: Bool, ownFetchedAt: Date?, areaCovers: Bool, areaFetchedAt: Date?) -> Bool {
        guard areaCovers else { return false }
        guard ownCovers else { return true }
        guard let areaFetchedAt else { return false }
        return areaFetchedAt.timeIntervalSince(ownFetchedAt ?? .distantPast) > 3 * 3600
    }

    private nonisolated static func covers(_ hours: [HourConditions], _ time: Date) -> Bool {
        hours.contains { abs($0.time.timeIntervalSince(time)) <= 3600 }
    }

    /// The nearest forecast of the shown area, for a spot inside it.
    private func areaCell(at spot: SpotContext) -> Cell? {
        guard grid.rows > 0, field.value(latitude: spot.latitude, longitude: spot.longitude, isSalt: spot.water.isSalt) != nil else { return nil }
        return closestCell(latitude: spot.latitude, longitude: spot.longitude)
    }

    private func index(of spot: SpotContext, hours: [HourConditions], tide: TideStation?) -> Double? {
        var context = spot
        if species != .general { context.species = species }
        if context.waterTempC == nil {
            context.waterTempC = Self.temperature(Array(temperatures.values), isSalt: spot.water.isSalt, latitude: spot.latitude, longitude: spot.longitude)
        }
        if spot.water.isSalt { context.tide = tide }
        return Self.curve(context, hours: hours, from: shownTime, to: shownTime).first?.index
    }

    // MARK: Tideless seas

    nonisolated static func withoutTide(_ point: ScorePoint) -> ScorePoint {
        var c = point.contributions
        c.tide = 0
        return ScorePoint(time: point.time, index: Forecaster.index(for: c), contributions: c, hasWeather: point.hasWeather)
    }

    /// `Forecaster.curve`, without a tide where the sea has none.
    nonisolated static func curve(_ context: SpotContext, hours: [HourConditions], from: Date, to: Date) -> [ScorePoint] {
        let points = Forecaster.curve(context: context, hours: hours, from: from, to: to, fillMissingWeather: true)
        guard context.water.isSalt, FishRanges.isTideless(latitude: context.latitude, longitude: context.longitude) else { return points }
        return points.map(withoutTide)
    }

    nonisolated static func days(_ context: SpotContext, hours: [HourConditions], calendar: Calendar) -> [DayOutlooks.ScoredDay] {
        let days = DayOutlooks.days(context: context, hours: hours, calendar: calendar, days: dayCount)
        guard context.water.isSalt, FishRanges.isTideless(latitude: context.latitude, longitude: context.longitude) else { return days }
        let now = Date()
        return days.map { day in
            let points = day.points.map(withoutTide)
            let isToday = calendar.isDate(day.date, inSameDayAs: now)
            return .init(date: day.date, window: Forecaster.bestWindow(in: points, notBefore: isToday ? now.addingTimeInterval(-900) : nil), points: points)
        }
    }

    // MARK: Picking a water

    /// Close enough that a place on the map means one water.
    var isClose: Bool { min(region.span.latitudeDelta, region.span.longitudeDelta) <= 2.3 }

    func tapped(_ coordinate: CLLocationCoordinate2D, tolerance: Double) {
        if let water = WaterTiles.nearestWater(latitude: coordinate.latitude, longitude: coordinate.longitude, kilometers: max(0.2, min(tolerance, 12))) {
            // Over a wide view a finger covers whole lakes: fine to look at, too coarse to save.
            pick(latitude: water.latitude, longitude: water.longitude, isSalt: water.kind == .salt, isPrecise: isClose)
        } else {
            selection = .land(latitude: coordinate.latitude, longitude: coordinate.longitude, isPrecise: isClose)
        }
    }

    /// False when there is no water within 60 km.
    func pickNearestWater(latitude: Double, longitude: Double) -> Bool {
        guard let water = WaterTiles.nearestWater(latitude: latitude, longitude: longitude, kilometers: 60) else { return false }
        pick(latitude: water.latitude, longitude: water.longitude, isSalt: water.kind == .salt)
        move(to: .init(latitude: water.latitude, longitude: water.longitude), span: min(region.span.latitudeDelta, 0.8))
        return true
    }

    /// The water in view with the highest index at the shown hour where the chosen fish lives.
    func bestNearby() -> (latitude: Double, longitude: Double, isSalt: Bool, index: Double)? {
        var reader = WaterTiles.Reader(region.span.latitudeDelta < 1.5 ? .best(latitude: region.center.latitude, longitude: region.center.longitude) : .coarse)
        var best: (Double, Double, Bool, Double)?
        let n = 40
        for i in 0..<n {
            for j in 0..<n {
                // The outer tenth lies under the controls.
                let latitude = region.center.latitude + ((Double(i) + 0.5) / Double(n) - 0.5) * region.span.latitudeDelta * 0.8
                let longitude = (region.center.longitude + ((Double(j) + 0.5) / Double(n) - 0.5) * region.span.longitudeDelta * 0.8).wrappedLongitude
                let kind = reader.kind(latitude: latitude, longitude: longitude)
                guard kind != .land, let value = field.value(latitude: latitude, longitude: longitude, isSalt: kind == .salt),
                      Double(value) > (best?.3 ?? 0) + 0.2,
                      FishRanges.shared.lives(species, latitude: latitude, longitude: longitude, salt: kind == .salt) else { continue }
                best = (latitude, longitude, kind == .salt, Double(value))
            }
        }
        return best.map { ($0.0, $0.1, $0.2, $0.3) }
    }

    private func pick(again water: Picked) {
        pick(latitude: water.latitude, longitude: water.longitude, isSalt: water.isSalt, name: water.name, isPrecise: water.isPrecise, spot: water.spot, zone: water.spot == nil ? nil : water.zone)
    }

    /// `zone`: the saved spot's own time zone.
    func pick(latitude: Double, longitude: Double, isSalt: Bool, name: String? = nil, isPrecise: Bool = true, spot: SpotContext? = nil, zone: TimeZone? = nil) {
        pickTask?.cancel()
        let start = Picked(latitude: latitude, longitude: longitude, isSalt: isSalt, name: name, zone: zone ?? TzLookup.waterZone(latitude: latitude, longitude: longitude) ?? areaZone,
                           isPrecise: isPrecise, spot: spot)
        selection = .water(start)
        // The lake model costs three weather calls: a temperature known close by is as good.
        let known = isSalt || spot != nil ? nil : temperatures.values
            .filter { !$0.isSalt && $0.isFresh && $0.celsius != nil && Self.apart(($0.latitude, $0.longitude), (latitude, longitude)) < 1 }
            .min { Self.apart(($0.latitude, $0.longitude), (latitude, longitude)) < Self.apart(($1.latitude, $1.longitude), (latitude, longitude)) }?.celsius
        pickTask = Task {
            async let forecast = ForecastService.shared.forecast(latitude: latitude, longitude: longitude)
            async let water = known == nil ? ForecastService.shared.waterEstimate(latitude: latitude, longitude: longitude, isSalt: isSalt) : nil
            async let place = SpotSuggestion.lookup(latitude: latitude, longitude: longitude)
            async let station = isSalt ? ForecastService.shared.tideStation(latitude: latitude, longitude: longitude) : nil
            var picked = start
            // What is saved shows at once: a slow server can take twenty seconds.
            let saved = await Task.detached(priority: .userInitiated) {
                let service = ForecastService.shared
                return (forecast: service.cached(latitude: latitude, longitude: longitude), water: service.cachedWaterEstimate(latitude: latitude, longitude: longitude, isSalt: isSalt),
                        tide: isSalt ? service.cachedTideStation(latitude: latitude, longitude: longitude) : nil)
            }.value
            if let old = saved.forecast {
                picked.hours = old.hours
                picked.source = .cached
                picked.fetchedAt = old.fetchedAt
                picked.waterTemp = known ?? saved.water?.tempC
                picked.tide = saved.tide
                await score(&picked)
                guard !Task.isCancelled else { return }
                selection = .water(picked)
            }
            picked.place = await place
            picked.name = name ?? picked.place.waterName
            picked.isPlaced = true
            if zone == nil, let known = picked.place.timeZoneID.flatMap(TimeZone.init(identifier:)), known != picked.zone {
                picked.zone = known
            }
            if !picked.days.isEmpty { await score(&picked) }
            guard !Task.isCancelled else { return }
            selection = .water(picked)
            let weather = await forecast
            picked.hours = weather.hours
            picked.source = weather.source
            picked.fetchedAt = weather.fetchedAt
            let estimate = await water
            picked.waterTemp = known ?? estimate?.tempC
            picked.tide = await station
            guard !Task.isCancelled else { return }
            await finish(picked)
        }
    }

    /// From here on the water is scored with the spot's own fish, like its pin and the Spots tab.
    func saved(_ water: Picked, as spot: Spot) {
        guard case .water(var picked) = selection, picked.latitude == water.latitude, picked.longitude == water.longitude else { return }
        // Still loading (again): that answer would come back without the spot.
        if picked.isLoading {
            return pick(latitude: picked.latitude, longitude: picked.longitude, isSalt: picked.isSalt, name: spot.name, isPrecise: picked.isPrecise, spot: spot.context, zone: spot.timeZoneID == nil ? picked.zone : spot.timeZone)
        }
        picked.name = spot.name
        picked.spot = spot.context
        selection = .water(picked)
        refreshSelection()
    }

    private func refreshSelection() {
        guard case .water(let picked) = selection else { return }
        guard !picked.isLoading else {
            // What is saved shows already: its score follows, and the download goes on.
            if picked.days.isEmpty { return }
            Task {
                var done = picked
                await score(&done)
                if case .water(let now) = selection, now == picked { selection = .water(done) }
            }
            return
        }
        pickTask?.cancel()
        pickTask = Task { await finish(picked) }
    }

    private func finish(_ picked: Picked) async {
        var done = picked
        await score(&done)
        guard !Task.isCancelled else { return }
        done.isLoading = false
        selection = .water(done)
        // Opening a spot can bring a newer forecast: its pin shows the same one.
        if done.spot != nil, !done.hours.isEmpty {
            spotForecasts[Self.key(done.latitude, done.longitude)] = SpotForecast(hours: done.hours, fetchedAt: done.fetchedAt, tide: done.tide)
            spotReads += 1
        }
    }

    /// The days of a water on its own clock, for the chosen fish.
    private func score(_ picked: inout Picked) async {
        var calendar = Calendar.current
        calendar.timeZone = picked.zone
        let hours = picked.hours, clock = calendar
        var fish: Species
        repeat {
            fish = species
            var context = picked.context
            // A saved spot keeps its own fish until one is chosen on the map.
            if fish != .general || picked.spot == nil { context.species = fish }
            let scored = context
            picked.scoredFor = scored.species
            (picked.days, picked.nights) = await Task.detached(priority: .userInitiated) {
                let start = clock.startOfDay(for: Date())
                let end = clock.midnight(daysAfter: start, WaterMapModel.dayCount) ?? start.addingTimeInterval(Double(WaterMapModel.dayCount) * 86_400)
                return (WaterMapModel.days(scored, hours: hours, calendar: clock),
                        Daylight.nights(from: start, to: end, latitude: scored.latitude, longitude: scored.longitude))
            }.value
            // Another fish in the meantime: once more.
        } while fish != species && !Task.isCancelled
    }
}
