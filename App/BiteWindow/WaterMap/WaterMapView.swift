import BiteCore
import CoreLocation
import MapKit
import SwiftData
import SwiftUI

/// The app's map: it opens on coloured water, the hour strip
/// repaints it, the fish chip lists only fish that live in view, and any water opens its details.
struct WaterMapView: View {
    @State private var model = WaterMapModel()
    @State private var location = LocationCenter()
    @State private var showFish = false
    @State private var search = PlaceSearchCompleter()
    /// The search text no place was found for.
    @State private var failedSearch: String?
    @State private var showLocationHelp = false
    @State private var showPaywall = false
    @State private var catches: [MapMark] = []
    @State private var spotMarks: [MapMark] = []
    @AppStorage(ForecastService.lastPrefetchKey) private var lastPrefetch = 0.0
    @AppStorage("mapSatellite") private var isSatellite = false
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityVoiceOverEnabled) private var hasVoiceOver
    @Environment(\.accessibilitySwitchControlEnabled) private var hasSwitchControl
    /// The Maps logo and Legal link sit above the bar with the days.
    @State private var barHeight: CGFloat = 0
    @FocusState private var searchFocused: Bool
    @Query private var spots: [Spot]
    @Query private var trips: [Trip]
    @Environment(\.modelContext) private var modelContext
    @Environment(EntitlementManager.self) private var entitlements
    @Environment(AppRouter.self) private var router
    @AppStorage("didOnboard") private var didOnboard = false
    /// Nil until it is known whether this install counts.
    @AppStorage(UsageCounts.key) private var sharesUsageCounts: Bool?

    /// The map is in front with nothing over it, and no trip is running.
    private var isReadyForCancelQuestion: Bool {
        didOnboard && !router.isWelcomeUp && router.selectedTab == AppRouter.Tab.map
            && !router.showSettings && router.guide == nil && router.mapRequest == nil
            && model.selection == nil && !showFish && !showPaywall && !showLocationHelp && !searchFocused
            && !trips.contains { !$0.isGone && $0.isActive }
    }

    var body: some View {
        GeometryReader { window in
            // Room for the details beside the map: iPad and the open iPhone Duo.
            let isWide = window.size.width >= 600 && window.size.height >= 500
            // An iPhone on its side.
            let isShort = window.size.height < 450
            HStack(spacing: 0) {
                ZStack {
                    WaterMapCanvas(look: model.look, pin: pinned, pinIndex: pinIndex, marks: spotMarks + catches, isSatellite: isSatellite, barHeight: barHeight, moves: model.moves, target: model.target,
                                   showsUser: location.isAuthorized,
                                   onRegion: { model.regionChanged($0) },
                                   onTap: {
                                       if searchFocused { searchFocused = false } else { model.tapped($0, tolerance: $1) }
                                   },
                                   onSpot: { id in if let spot = spots.first(where: { $0.id == id }) { open(spot) } },
                                   onUser: { location.seenByMap = $0 })
                        .ignoresSafeArea()
                    VStack(spacing: 0) {
                        HStack(spacing: 10) {
                            SearchBar(completer: search, isFocused: $searchFocused, onSubmitFirst: choose, onSubmitText: searchTyped)
                                .frame(maxWidth: 460)
                            Spacer(minLength: 0)
                            WaterButtons(isSatellite: $isSatellite, locate: { clearSheet(isWide, then: locate) }, useCentre: hasVoiceOver || hasSwitchControl ? useCentre : nil, settings: { clearSheet(isWide) { router.showSettings = true } })
                        }
                        .padding(.bottom, 10)
                        if let failedSearch {
                            Group {
                                if search.isOffline {
                                    ContentUnavailableView("Search needs a connection", systemImage: "wifi.slash")
                                } else {
                                    ContentUnavailableView.search(text: failedSearch)
                                }
                            }
                                .fixedSize(horizontal: false, vertical: true)
                                .background(.regularMaterial, in: .rect(cornerRadius: Theme.cardRadius))
                                .frame(maxWidth: 460)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        } else if searchFocused, !search.results.isEmpty {
                            SearchSuggestionsList(results: search.results, onSelect: choose)
                                .frame(maxWidth: 460)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        } else {
                            WaterPills(model: model, isRow: isShort, showFish: { clearSheet(isWide) { showFish = true } })
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        Spacer()
                        // Without a forecast for a view this wide there are no days to show.
                        if !searchFocused, (model.hasWater && !model.isTooWide) || !model.shownDays.isEmpty {
                        HourBar(model: model, isShort: isShort) { clearSheet(isWide) { showPaywall = true } }
                            .frame(maxWidth: isWide ? 620 : .infinity)
                            .onGeometryChange(for: CGFloat.self) { window.frame(in: .global).maxY - $0.frame(in: .global).minY } action: { barHeight = $0 + window.safeAreaInsets.bottom }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                    .padding(12)
                    // Controls over the map: larger still and there is no map left to see.
                    .dynamicTypeSize(...DynamicTypeSize.accessibility2)
                }
                if isWide, model.selection != nil {
                    WaterPanel(model: model)
                        .frame(width: min(420, max(320, window.size.width * 0.36)))
                        .background(Theme.background)
                        .transition(.move(edge: .trailing))
                }
            }
            .animation(.snappy, value: model.selection != nil)
            .onChange(of: isWide, initial: true) { model.isWide = isWide }
            .onChange(of: !isWide && model.selection != nil, initial: true) { _, isSheet in
                router.closeMapSheet = isSheet ? { model.selection = nil } : nil
            }
            // Unfolding takes the sheet away and must keep the water: that call still comes from
            // the narrow layout, so the width is read from the model.
            .sheet(isPresented: Binding { !isWide && model.selection != nil } set: { if !$0, !model.isWide { model.selection = nil } }) {
                WaterPanel(model: model)
                    .presentationDetents([.height(240), .medium, .large])
                    .presentationBackgroundInteraction(.enabled(upThrough: .medium))
            }
        }
        .sheet(isPresented: $showFish) { LivingFishView(model: model) }
        .sheet(isPresented: $showPaywall) { PaywallView() }
        .cancelQuestion(app: "bitecurve", isReady: isReadyForCancelQuestion,
                        countsShown: sharesUsageCounts == true)
        .onChange(of: trips.compactMap(\.catchDetailsData), initial: true) { catches = catchMarks() }
        .task(id: "\(lastPrefetch)\(spots.map { "\($0.isGone ? "" : $0.scoreKey)" })") {
            await model.readSpots(spots.filter { !$0.isGone }.map(\.context))
        }
        .onChange(of: SpotKey(look: model.look, time: model.shownTime, reads: model.spotReads, catches: trips.map(\.catchCount), spots: spots.filter { !$0.isGone }.map { "\($0.scoreKey)\($0.name)\($0.latitude)\($0.longitude)" }), initial: true) { spotMarks = scoredSpots() }
        .onChange(of: scenePhase) { model.activityChanged(isActive: scenePhase == .active) }
        .onChange(of: location.centerRequests) {
            if let here = location.position { model.move(to: here, span: 0.8) }
        }
        .onChange(of: search.query) { failedSearch = nil }
        .onChange(of: router.mapRequest, initial: true) { answerRequest() }
        .alert("Location is off for BiteCurve", isPresented: $showLocationHelp) {
            Button("Open Settings") {
                LocationSettings.open()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Allow location in Settings to centre the map on where you are. The app works without it.")
        }
        .task { await openFirstTime() }
        .task {
            #if DEBUG
            // `-BCWaterPick 43.18,27.95` opens that water's details, `-BCWaterFish YES` the fish list.
            if let raw = UserDefaults.standard.string(forKey: "BCWaterFishID"), let fish = Species(rawValue: raw) { model.species = fish }
            if let raw = UserDefaults.standard.string(forKey: "BCWaterPick") {
                let p = raw.split(separator: ",").compactMap { Double($0) }
                if p.count == 2 { model.tapped(.init(latitude: p[0], longitude: p[1]), tolerance: 1) }
            }
            if UserDefaults.standard.bool(forKey: "BCWaterFish") { showFish = true }
            if let hour = UserDefaults.standard.object(forKey: "BCWaterHour") {
                try? await Task.sleep(for: .seconds(3))
                model.setTime(model.dayStart.addingTimeInterval((Double("\(hour)") ?? 12) * 3600))
            }
            #endif
        }
    }

    private struct SpotKey: Equatable {
        let look: WaterRenderer.Look
        let time: Date
        let reads: Int
        let catches: [Int]
        let spots: [String]
    }

    /// Saved spots with the score of the shown hour, as the Spots tab would give it.
    private func scoredSpots() -> [MapMark] {
        spots.filter { !$0.isGone }.map { spot in
            MapMark(id: spot.id, kind: .spot, name: spot.name, latitude: spot.latitude, longitude: spot.longitude,
                    index: model.index(of: spot.context).map { Int($0.rounded()) }, catches: spot.totalCatches)
        }
    }

    /// Catches saved with their place. Decoded only when a trip changes.
    private func catchMarks() -> [MapMark] {
        trips.filter { $0.catchDetailsData != nil }.flatMap { trip in
            trip.catchDetails.compactMap { detail in
                detail.coordinate.map { MapMark(id: detail.id, kind: .grab, name: detail.caption ?? String(localized: "Catch"), latitude: $0.latitude, longitude: $0.longitude, index: nil) }
            }
        }
    }

    /// The way to a water without a touch on the map, for VoiceOver and Switch Control.
    private func useCentre() {
        model.tapped(model.region.center, tolerance: 1)
    }

    private func open(_ spot: Spot) {
        model.pick(latitude: spot.latitude, longitude: spot.longitude, isSalt: spot.isSalt, name: spot.name, spot: spot.context, zone: spot.timeZone)
    }

    /// On iPhone the details are a sheet, and a second sheet cannot open over it.
    private func clearSheet(_ isWide: Bool, then action: @escaping () -> Void) {
        guard !isWide, model.selection != nil else { return action() }
        model.selection = nil
        Task {
            try? await Task.sleep(for: .milliseconds(600))
            action()
        }
    }

    // MARK: Search and location

    private func choose(_ completion: MKLocalSearchCompletion) {
        find(completion.title) { await search.resolve(completion) }
    }

    private func searchTyped() {
        let typed = search.query.trimmingCharacters(in: .whitespaces)
        if !typed.isEmpty { find(typed) { await search.resolveTyped() } }
    }

    private func find(_ name: String, _ lookup: @escaping () async -> MKCoordinateRegion?) {
        searchFocused = false
        let asked = search.query
        Task {
            if var region = await lookup() {
                // A single address would show no water around it.
                region.span.latitudeDelta = max(region.span.latitudeDelta, 0.15)
                region.span.longitudeDelta = max(region.span.longitudeDelta, 0.15)
                model.selection = nil
                model.move(to: region)
            } else if search.query == asked {
                failedSearch = name
            }
        }
    }

    private func locate() {
        location.requestCenter()
        // Only when it was refused earlier; the first ask is the system's own prompt.
        showLocationHelp = location.isDenied
    }

    /// From the welcome screen.
    private func answerRequest() {
        guard let request = router.mapRequest else { return }
        router.mapRequest = nil
        switch request {
        case .locate: locate()
        case .search: searchFocused = true
        case .sample(let water): openSample(water)
        }
    }

    private func openSample(_ water: SampleWater) {
        UsageCounts.record(.sampleOpened)
        var spot = spots.first { abs($0.latitude - water.latitude) < 0.01 && abs($0.longitude - water.longitude) < 0.01 }
        // Never a paywall from the welcome screen: with the free spots used, nothing is saved.
        if spot == nil, SampleSpotRule.savesSample(with: spots.filter { !$0.isGone }.map(\.sampleState), isUnlimited: entitlements.isPro,
                                                   freeLimit: EntitlementManager.freeSpotLimit) {
            let new = water.makeSpot()
            modelContext.insert(new)
            try? modelContext.save()
            UserDefaults.standard.set(new.id.uuidString, forKey: WelcomeView.sampleSpotKey)
            spot = new
        }
        model.move(to: .init(latitude: water.latitude, longitude: water.longitude), span: 0.4)
        if let spot { open(spot) }
    }

    /// Where the map opens on a device that never moved it: at a saved spot, else the country.
    private func openFirstTime() async {
        guard model.needsFirstPlace else { return }
        model.needsFirstPlace = false
        if let spot = spots.first {
            model.move(to: .init(latitude: spot.latitude, longitude: spot.longitude), span: 0.8)
        } else if let code = Locale.current.region?.identifier, let country = Locale.current.localizedString(forRegionCode: code) {
            let before = model.moves
            guard let place = try? await CLGeocoder().geocodeAddressString(country).first, let area = place.region as? CLCircularRegion,
                  model.moves == before, router.mapRequest == nil else { return }
            let span = min(20, max(2, area.radius / 111_000))
            model.move(to: area.center, span: span)
        }
    }

    private var pinned: CLLocationCoordinate2D? {
        guard case .water(let water) = model.selection,
              // A saved spot has its own pin.
              !spots.contains(where: { abs($0.latitude - water.latitude) < 0.0001 && abs($0.longitude - water.longitude) < 0.0001 }) else { return nil }
        return .init(latitude: water.latitude, longitude: water.longitude)
    }

    private var pinIndex: Double? {
        guard case .water(let water) = model.selection else { return nil }
        return water.days.lazy.flatMap(\.points).first { abs($0.time.timeIntervalSince(model.time)) <= 450 }?.index
    }
}

// MARK: Glass

extension View {
    /// Liquid Glass over the map from iOS 26, a material before.
    @ViewBuilder
    func waterGlass(_ shape: some Shape, interactive: Bool = false) -> some View {
        if #available(iOS 26.0, *) {
            glassEffect(interactive ? .regular.interactive() : .regular, in: shape)
        } else {
            background(.regularMaterial, in: shape)
        }
    }
}

// MARK: Top left

private struct WaterPills: View {
    let model: WaterMapModel
    /// Beside each other on a short screen.
    let isRow: Bool
    let showFish: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize
    /// Worked out when the shown hour or the area changes, not on every redraw.
    @State private var best: (latitude: Double, longitude: Double, isSalt: Bool, index: Double)?

    var body: some View {
        // The largest texts would push the bar with the hours off the screen.
        if isRow || typeSize.isAccessibilitySize {
            ScrollView(.horizontal) { HStack(spacing: 8) { pills } }.scrollIndicators(.hidden).scrollClipDisabled()
        } else {
            VStack(alignment: .leading, spacing: 8) { pills }
        }
    }

    @ViewBuilder
    private var pills: some View {
        Group {
            Button(action: showFish) {
                HStack(spacing: 10) {
                    if model.species != .general {
                        SpeciesThumb(species: model.species, width: 52, height: 32)
                    } else {
                        Image(systemName: "fish.fill").foregroundStyle(Theme.accent)
                    }
                    VStack(alignment: .leading, spacing: 1) {
                        Text(verbatim: model.species == .general ? String(localized: "All fish") : model.species.localizedName)
                            .font(.headline)
                        Text(subtitle).font(.caption).foregroundStyle(.secondary)
                    }
                    Image(systemName: "chevron.down").font(.caption.weight(.bold)).foregroundStyle(.secondary)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 9)
                .contentShape(.capsule)
            }
            .buttonStyle(.plain)
            .waterGlass(.capsule, interactive: true)

            // An open water shows its own best hours: here it would not say whose they are.
            if !model.isWaterOpen, let day = model.shownDay, let window = day.window {
                Button { model.setTime(window.start.addingTimeInterval(window.end.timeIntervalSince(window.start) / 2)) } label: {
                    Label {
                        Text("Best \("\(window.start.formatted(clock))–\(window.end.formatted(clock))") · \(window.meanIndex.formatted(.number.precision(.fractionLength(0))))")
                            .monospacedDigit()
                    } icon: {
                        Image(systemName: "clock.fill").foregroundStyle(WaterRamp.color(window.meanIndex))
                    }
                    .pill()
                }
                .buttonStyle(.plain)
                .waterGlass(.capsule, interactive: true)
            }

            if let best {
                Button { model.pick(latitude: best.latitude, longitude: best.longitude, isSalt: best.isSalt, isPrecise: model.isClose) } label: {
                    Label {
                        Text("Best nearby · \(best.index.formatted(.number.precision(.fractionLength(0))))").monospacedDigit()
                    } icon: {
                        Image(systemName: "mappin.circle.fill").foregroundStyle(WaterRamp.color(best.index))
                    }
                    .pill()
                }
                .buttonStyle(.plain)
                .waterGlass(.capsule, interactive: true)
            }

            ForEach(Array(status.enumerated()), id: \.offset) { Text($1).pill().waterGlass(.capsule) }
        }
        .onChange(of: BestKey(look: model.look, surveys: model.surveys), initial: true) { best = model.bestNearby() }
    }

    private struct BestKey: Equatable {
        let look: WaterRenderer.Look
        let surveys: Int
    }

    private var clock: Date.FormatStyle {
        var style = Date.FormatStyle.dateTime.hour().minute()
        style.timeZone = model.timeZone
        return style
    }

    private var subtitle: LocalizedStringKey {
        guard model.hasWater else { return "No water in view" }
        if model.species != .general, !model.seaFish.contains(model.species), !model.freshFish.contains(model.species) { return "Does not live here" }
        return "Fish in this area: \(model.fishCount)"
    }

    private var status: [LocalizedStringKey] {
        if model.isTooWide { return ["Zoom in to see the forecast"] }
        if model.isLoading { return ["Loading weather…"] }
        if model.isWithoutWeather { return ["No forecast: light, moon and tide only"] }
        var out: [LocalizedStringKey] = model.isPartial ? ["Some areas have no forecast"] : []
        if let since = model.offlineSince { out.append("Saved forecast from \(since.formatted(date: .abbreviated, time: .shortened))") }
        return out
    }
}

private extension View {
    func pill() -> some View {
        font(.subheadline.weight(.medium))
            .padding(.horizontal, 14)
            .frame(minHeight: 40)
            .contentShape(.capsule)
    }
}

// MARK: Top right

private struct WaterButtons: View {
    @Binding var isSatellite: Bool
    let locate: () -> Void
    /// Shown only while an assistive technology runs that cannot tap a place on the map.
    let useCentre: (() -> Void)?
    let settings: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            if let useCentre {
                Button("Use the centre of the map", systemImage: "scope", action: useCentre).frame(width: 46, height: 46)
            }
            Button(isSatellite ? "Show the map" : "Show satellite", systemImage: isSatellite ? "map" : "globe.americas") { isSatellite.toggle() }
                .frame(width: 46, height: 46)
            Button("My location", systemImage: "location", action: locate).frame(width: 46, height: 46)
            Button("Settings", systemImage: "gearshape", action: settings).frame(width: 46, height: 46)
        }
        .labelStyle(.iconOnly)
        .font(.title3.weight(.medium))
        // The buttons are 46 points square: larger symbols would not fit.
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .tint(.primary)
        .waterGlass(.capsule, interactive: true)
    }
}

// MARK: Bottom: day and hour

private struct HourBar: View {
    let model: WaterMapModel
    /// No room for the graph.
    let isShort: Bool
    let showPaywall: () -> Void
    @Environment(EntitlementManager.self) private var entitlements
    @State private var showLegend = false
    /// Only the days stay, for more room on the map.
    @AppStorage("mapGraphFolded") private var isFoldedByUser = false
    private var isFolded: Bool { isFoldedByUser || isShort }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 4) {
                ScrollView(.horizontal) {
                    HStack(spacing: 6) {
                        ForEach(Array(model.shownDays.enumerated()), id: \.element.date) { offset, day in
                            let selected = day.date == model.dayStart
                            let isLocked = !entitlements.isPro && offset >= EntitlementManager.freeDays
                            Button {
                                if isLocked { showPaywall() } else { model.setDay(offset) }
                            } label: {
                                HStack(spacing: 6) {
                                    Text(verbatim: name(day.date))
                                    if isLocked {
                                        Image(systemName: "lock.fill").font(.caption2).foregroundStyle(.secondary).accessibilityLabel(Text(verbatim: "Pro"))
                                    } else if let index = day.window?.meanIndex {
                                        Circle().fill(WaterRamp.color(index)).frame(width: 9, height: 9)
                                    }
                                }
                                .font(.subheadline.weight(selected ? .semibold : .regular))
                                .padding(.horizontal, 12)
                                .frame(minHeight: 36)
                                .background(selected ? AnyShapeStyle(Theme.accent.opacity(0.22)) : AnyShapeStyle(.clear), in: .capsule)
                                .contentShape(.capsule)
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(selected ? .isSelected : [])
                        }
                    }
                }
                .scrollIndicators(.hidden)
                if !isShort {
                    Button(isFolded ? "Show the graph" : "Hide the graph", systemImage: "chevron.down") {
                        withAnimation(.snappy) { isFoldedByUser.toggle() }
                    }
                    .labelStyle(.iconOnly)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .rotationEffect(.degrees(isFolded ? 180 : 0))
                    .frame(width: 44, height: 44)
                    .contentShape(.rect)
                    .buttonStyle(.plain)
                }
            }

            if isFolded {
                // Apple's credit stays wherever its weather is shown.
                Text(verbatim: "\u{F8FF} Weather").font(.caption2).foregroundStyle(.secondary).padding(.top, -10)
            } else {
                HourStrip(points: model.shownDay?.points ?? [], nights: model.shownNights, window: model.shownDay?.window,
                          dayStart: model.dayStart, dayEnd: model.calendar.midnight(daysAfter: model.dayStart, 1) ?? model.dayStart.addingTimeInterval(86_400),
                          time: model.time, timeZone: model.timeZone, unlock: entitlements.isPro ? nil : showPaywall) { model.setTime($0) }
                    .frame(height: 78)

                HStack(spacing: 10) {
                    Text("Slow").font(.caption2).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.6)
                    WaterRamp.gradient.frame(width: 90, height: 6).clipShape(.capsule)
                    Text("Strong bite").font(.caption2).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.6)
                    Spacer(minLength: 0)
                    Text(verbatim: "\u{F8FF} Weather").font(.caption2).foregroundStyle(.secondary).fixedSize()
                    Button("About this map", systemImage: "info.circle") { showLegend = true }
                        .labelStyle(.iconOnly)
                        .buttonStyle(.plain)
                        .foregroundStyle(.secondary)
                        .frame(width: 32, height: 28)
                        .contentShape(.rect)
                        .popover(isPresented: $showLegend) { MapNotes() }
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, isFolded ? 6 : 12)
        .waterGlass(.rect(cornerRadius: Theme.cardRadius))
        // Larger, the hours under the curve run into each other.
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    }

    private func name(_ day: Date) -> String {
        if day == model.today { return String(localized: "Today") }
        var style = Date.FormatStyle.dateTime.weekday(.abbreviated).day()
        style.timeZone = model.timeZone
        return day.formatted(style)
    }
}

private struct MapNotes: View {
    var body: some View {
        ScrollView {
        VStack(alignment: .leading, spacing: 10) {
            Text("The colour is the bite index at the chosen hour: light, water temperature, wind, pressure trend, moon and tide. Drag the curve to change the hour.")
            Text("Grey water: the chosen fish does not live there.")
            Text("Water: © ESA WorldCover 2021, contains modified Copernicus data (CC BY 4.0). Seas: Natural Earth. Fish ranges: made from GBIF.org sightings (CC0, CC BY).")
                .font(.footnote)
                .foregroundStyle(.secondary)
            AppleWeatherAttribution()
        }
        .font(.subheadline)
        .padding(18)
        }
        .scrollBounceBehavior(.basedOnSize)
        .frame(width: 330)
        .presentationCompactAdaptation(.popover)
    }
}

/// The day's bite curve; dragging along it picks the hour.
struct HourStrip: View {
    let points: [ScorePoint]
    let nights: [ClosedRange<Date>]
    let window: BiteWindow?
    let dayStart: Date
    let dayEnd: Date
    let time: Date
    let timeZone: TimeZone
    /// Set for free users: the day with its nights and best time shows, the curve is Pro.
    var unlock: (() -> Void)?
    let onPick: (Date) -> Void

    private var clock: Date.FormatStyle {
        var style = Date.FormatStyle.dateTime.hour().minute()
        style.timeZone = timeZone
        return style
    }

    private var index: Double? { points.first { abs($0.time.timeIntervalSince(time)) <= 450 }?.index }

    var body: some View {
        GeometryReader { box in
            let width = box.size.width, height = box.size.height - 16
            let length = dayEnd.timeIntervalSince(dayStart)
            let x: (Date) -> Double = { min(width, max(0, $0.timeIntervalSince(dayStart) / length * width)) }
            let y: (Double) -> Double = { height - (min(90, max(15, $0)) - 15) / 75 * (height - 14) }
            ZStack(alignment: .topLeading) {
                Canvas { context, _ in
                    for night in nights where night.upperBound > dayStart && night.lowerBound < dayEnd {
                        context.fill(Path(CGRect(x: x(night.lowerBound), y: 0, width: x(night.upperBound) - x(night.lowerBound), height: height)), with: .color(.primary.opacity(0.07)))
                    }
                    if unlock != nil, let window {
                        context.fill(Path(CGRect(x: x(window.start), y: 0, width: x(window.end) - x(window.start), height: height)), with: .color(WaterRamp.color(window.meanIndex).opacity(0.45)))
                    }
                    let slot = width / Double(max(1, points.count))
                    for point in points where unlock == nil && point.time < dayEnd {
                        let top = y(point.index)
                        let isBest = window.map { point.time >= $0.start && point.time <= $0.end } ?? false
                        context.fill(Path(CGRect(x: x(point.time), y: top, width: slot + 0.5, height: height - top)),
                                     with: .color(WaterRamp.color(point.index).opacity(isBest ? 1 : 0.55)))
                    }
                    for hour in stride(from: 0, through: 24, by: 6) {
                        let date = dayStart.addingTimeInterval(Double(hour) * 3600)
                        var style = Date.FormatStyle.dateTime.hour()
                        style.timeZone = timeZone
                        let label = context.resolve(Text(verbatim: date.formatted(style)).font(.caption2).foregroundStyle(.secondary))
                        let w = label.measure(in: CGSize(width: 80, height: 20)).width
                        context.draw(label, at: CGPoint(x: min(width - w / 2, max(w / 2, x(date))), y: height + 9))
                    }
                }
                Rectangle()
                    .fill(.primary)
                    .frame(width: 2, height: height)
                    .overlay(alignment: .top) {
                        Text(verbatim: "\(time.formatted(clock))\(index.map { " · \(Int($0.rounded()).localDigits)" } ?? "")")
                            .font(.caption.weight(.semibold))
                            .monospacedDigit()
                            .fixedSize()
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(.background, in: .capsule)
                            .offset(x: min(0, width - x(time) - 46) + max(0, 46 - x(time)))
                    }
                    .offset(x: x(time) - 1)
            }
            .contentShape(.rect)
            .overlay {
                if let unlock {
                    Button(action: unlock) {
                        Label("Unlock the hourly curve", systemImage: "lock.fill")
                            .font(.footnote.weight(.semibold))
                            .padding(.vertical, 7)
                            .padding(.horizontal, 12)
                            .background(.regularMaterial, in: .capsule)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
            }
            .gesture(DragGesture(minimumDistance: 0).onChanged { drag in
                guard unlock == nil else { return }
                let raw = min(1, max(0, drag.location.x / width)) * length
                onPick(dayStart.addingTimeInterval((raw / 900).rounded() * 900))
            })
        }
        // Time runs left to right in every language, like the drag.
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityElement()
        .accessibilityLabel(unlock == nil ? "Hour" : "Unlock the hourly curve")
        .accessibilityValue(Text(verbatim: "\(time.formatted(clock)), \(index.map { BiteScale.label($0) } ?? "")"))
        .accessibilityAction { unlock?() }
        .accessibilityAdjustableAction { direction in
            guard unlock == nil else { return }
            onPick(time.addingTimeInterval(direction == .increment ? 3600 : -3600))
        }
    }
}
