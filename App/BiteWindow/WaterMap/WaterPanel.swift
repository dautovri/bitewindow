import BiteCore
import SwiftData
import SwiftUI

/// The details of one tapped water, beside the map on iPad and in a sheet on the phone.
struct WaterPanel: View {
    let model: WaterMapModel

    var body: some View {
        switch model.selection {
        case .water(let water): WaterDetails(model: model, water: water)
        case .land(let latitude, let longitude, let isPrecise): LandNotice(model: model, latitude: latitude, longitude: longitude, isPrecise: isPrecise).id("\(latitude),\(longitude)")
        case nil: Color.clear
        }
    }
}

private struct LandNotice: View {
    let model: WaterMapModel
    let latitude: Double
    let longitude: Double
    let isPrecise: Bool
    @State private var isFar = false

    var body: some View {
        ContentUnavailableView {
            Label("No water here", systemImage: "leaf")
        } description: {
            Text(verbatim: isFar ? String(localized: "There is no water within 60 km.").localDigits : String(localized: "BiteCurve rates water only."))
        } actions: {
            if !isFar {
                Button("Go to the nearest water") { isFar = !model.pickNearestWater(latitude: latitude, longitude: longitude) }
                    .buttonStyle(.borderedProminent)
            }
            // A pond too small for the map can still be a spot.
            Button("Use this point anyway") { model.pick(latitude: latitude, longitude: longitude, isSalt: false, isPrecise: isPrecise) }
            Button("Close") { model.selection = nil }
        }
    }
}

private struct WaterDetails: View {
    let model: WaterMapModel
    let water: WaterMapModel.Picked
    @State private var fish: [WaterMapModel.Ranked] = []
    @State private var showPaywall = false
    @Environment(EntitlementManager.self) private var entitlements

    private var point: ScorePoint? {
        water.days.lazy.flatMap(\.points).first { abs($0.time.timeIntervalSince(model.time)) <= 450 }
    }

    private var hasTide: Bool { water.isSalt && !FishRanges.isTideless(latitude: water.latitude, longitude: water.longitude) }

    private var living: FishRanges.Water {
        FishRanges.shared.water(latitude: water.latitude, longitude: water.longitude, salt: water.isSalt)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                header
                SpotActions(model: model, water: water)
                if let point {
                    if model.species != .general, !living.species.contains(model.species) {
                        Callout(symbol: "xmark.circle.fill", text: "\(model.species.localizedName) does not live in this water.")
                    } else {
                        Verdict(point: point, hasTide: hasTide)
                    }
                    let day = water.days.first { $0.date == model.dayStart }
                    Section(title: "This day") {
                        HourStrip(points: day?.points ?? [], nights: model.shownNights, window: day?.window, dayStart: model.dayStart,
                                  dayEnd: model.calendar.midnight(daysAfter: model.dayStart, 1) ?? model.dayStart.addingTimeInterval(86_400),
                                  time: model.time, timeZone: model.timeZone, unlock: entitlements.isPro ? nil : { showPaywall = true }) { model.setTime($0) }
                            .frame(height: 96)
                    }
                    Section(title: "This week") {
                        WeekColumns(days: water.days, freeDays: entitlements.isPro ? .max : EntitlementManager.freeDays, selected: model.dayStart, timeZone: model.timeZone) { offset, isLocked in
                            if isLocked { showPaywall = true } else { model.setDay(offset) }
                        }
                    }
                    FishHere(model: model, water: water, living: living, ranked: fish)
                    if entitlements.isPro {
                        FactorBreakdown(factors: factors(point))
                            .padding(14)
                            .background(Theme.card, in: .rect(cornerRadius: Theme.cardRadius))
                    }
                    if let note = sourceNote { Text(note).font(.footnote).foregroundStyle(.secondary) }
                    AppleWeatherAttribution()
                } else {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 160)
                }
            }
            .padding(16)
        }
        .countsForecastViewed(!water.isLoading && !water.hours.isEmpty)
        .sheet(isPresented: $showPaywall) { PaywallView() }
        .task(id: RankKey(water: water, time: model.time)) {
            guard !water.days.isEmpty else { return }
            // Dragging the hour changes it many times a second; rank when it rests.
            try? await Task.sleep(for: .milliseconds(200))
            guard !Task.isCancelled else { return }
            let list = Array(living.species), water = water, time = model.time
            let result = await Task.detached {
                WaterMapModel.rank(list, latitude: water.latitude, longitude: water.longitude, isSalt: water.isSalt, hours: water.hours,
                                   waterTemp: water.waterTemp, tide: water.tide, at: time)
            }.value
            if !Task.isCancelled { fish = result }
        }
    }

    private struct RankKey: Equatable {
        let water: WaterMapModel.Picked
        let time: Date
    }

    private var header: some View {
        HStack(alignment: .top, spacing: 14) {
            IndexGauge(index: point?.index, size: 68)
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: water.name ?? living.sea.map(FishRanges.seaName) ?? (water.isSalt ? String(localized: "Sea") : String(localized: "Freshwater")))
                    .font(.title3.bold())
                    .minimumScaleFactor(0.8)
                    .fixedSize(horizontal: false, vertical: true)
                SampleNote(water: water)
                Text(verbatim: details).font(.subheadline).foregroundStyle(.secondary)
                if let point {
                    Text(verbatim: BiteScale.label(point.index)).font(.subheadline.weight(.semibold))
                }
                // When to go, before anything else about this water.
                if let window = model.shownDay?.window, !water.days.isEmpty {
                    Button { model.setTime(window.start.addingTimeInterval(window.end.timeIntervalSince(window.start) / 2)) } label: {
                        Label {
                            Text("Best \("\(window.start.clock(in: model.timeZone))–\(window.end.clock(in: model.timeZone))") · \(window.meanIndex.formatted(.number.precision(.fractionLength(0))))")
                                .monospacedDigit()
                                .multilineTextAlignment(.leading)
                        } icon: {
                            Image(systemName: "clock.fill")
                        }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.accent)
                        .frame(minHeight: 32)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
            }
            Spacer(minLength: 0)
            Button("Close", systemImage: "xmark") { model.selection = nil }
                .labelStyle(.iconOnly)
                .font(.subheadline.weight(.bold))
                .foregroundStyle(.secondary)
                .frame(width: 44, height: 44)
                .background(Theme.well, in: .circle)
                .buttonStyle(.plain)
        }
    }

    private var details: String {
        // Not twice, when the water has no name.
        var parts = water.isSalt ? [String(localized: "Saltwater")] : water.name == nil ? [] : [String(localized: "Freshwater")]
        if let temp = water.waterTemp {
            parts.append("≈\u{00A0}" + Measurement(value: temp, unit: UnitTemperature.celsius)
                .formatted(.measurement(width: .abbreviated, usage: .weather, numberFormatStyle: .number.precision(.fractionLength(0)))))
        }
        // A saved spot is scored for its own fish, the colour around it for any: say which.
        if water.scoredFor != .general { parts.append(water.scoredFor.localizedName) }
        return parts.joined(separator: " · ")
    }

    private var sourceNote: LocalizedStringKey? {
        switch water.source {
        case .live, .sample: nil
        case .cached where water.isLoading && water.hours.isEmpty: nil
        case .cached where water.hours.isEmpty: "No forecast yet: this score counts light, moon and tide only."
        case .cached: "No fresh forecast. This one is from \(water.fetchedAt?.formatted(date: .abbreviated, time: .shortened) ?? "–")."
        }
    }

    private func factors(_ point: ScorePoint) -> [FactorBreakdown.Factor] {
        let c = point.contributions
        let hour = water.hours.min { abs($0.time.timeIntervalSince(point.time)) < abs($1.time.timeIntervalSince(point.time)) }
        var out: [FactorBreakdown.Factor] = [.init(name: String(localized: "Light"), value: c.light, symbol: "sun.horizon")]
        if water.waterTemp != nil { out.append(.init(name: String(localized: "Water temperature"), value: c.thermal, symbol: "thermometer.medium")) }
        if point.hasWeather {
            out.append(.init(name: String(localized: "Wind"), value: c.wind, symbol: "wind", reading: hour.map {
                Measurement(value: $0.windSpeedKmh, unit: UnitSpeed.kilometersPerHour).formatted(.measurement(width: .abbreviated, usage: .wind, numberFormatStyle: .number.precision(.fractionLength(0))))
            }))
            out.append(.init(name: String(localized: "Pressure trend"), value: c.pressure, symbol: "barometer"))
        }
        out.append(.init(name: String(localized: "Moon"), value: c.solunar, symbol: "moon"))
        if hasTide {
            out.append(.init(name: water.tide == nil ? String(localized: "Tide (moon-phase estimate)") : String(localized: "Tide"), value: c.tide, symbol: "water.waves"))
        }
        return out
    }
}

/// "Sample spot" under the name, while the open water is the welcome screen's untouched sample.
private struct SampleNote: View {
    let water: WaterMapModel.Picked
    @Query private var spots: [Spot]

    var body: some View {
        if spots.contains(where: { !$0.isGone && $0.isGuestSample && abs($0.latitude - water.latitude) < 0.0001 && abs($0.longitude - water.longitude) < 0.0001 }) {
            SampleSpotLabel()
        }
    }
}

/// Saves the water as a spot, or opens the spot already saved there.
private struct SpotActions: View {
    let model: WaterMapModel
    let water: WaterMapModel.Picked
    @Query private var spots: [Spot]
    @Environment(\.modelContext) private var modelContext
    @Environment(EntitlementManager.self) private var entitlements
    @Environment(AppRouter.self) private var router
    @State private var name = ""
    @State private var isNaming = false
    @State private var showZoomIn = false
    @State private var showPaywall = false

    private var saved: Spot? {
        spots.first { !$0.isGone && abs($0.latitude - water.latitude) < 0.0001 && abs($0.longitude - water.longitude) < 0.0001 }
    }
    /// The welcome screen's sample uses no free spot, and the first own water takes its place.
    private var adding: SampleSpotRule.Outcome {
        SampleSpotRule.addingOwnSpot(to: spots.filter { !$0.isGone }.map(\.sampleState), isUnlimited: entitlements.isPro,
                                     freeLimit: EntitlementManager.freeSpotLimit)
    }
    private var isFull: Bool { adding == .limitReached }

    var body: some View {
        Group {
            if let saved {
                Button {
                    model.selection = nil
                    router.openSpotID = saved.id
                    router.selectedTab = AppRouter.Tab.forecast
                } label: {
                    Label("Open spot", systemImage: "arrow.right.circle.fill").frame(maxWidth: .infinity)
                }
            } else {
                Button {
                    if isFull { showPaywall = true } else if !water.isPrecise { showZoomIn = true } else {
                        let sea = FishRanges.shared.water(latitude: water.latitude, longitude: water.longitude, salt: water.isSalt).sea
                        name = water.name ?? (water.isSalt ? sea.map(FishRanges.seaName) : nil) ?? ""
                        isNaming = true
                    }
                } label: {
                    Label("Save as spot", systemImage: "plus").frame(maxWidth: .infinity)
                }
                .disabled(water.isLoading && !water.isPlaced)
            }
        }
        .buttonStyle(.borderedProminent)
        .foregroundStyle(BiteScale.onSolid)
        .controlSize(.large)
        .font(.headline)
        .alert("Zoom in to your water first.", isPresented: $showZoomIn) {
            Button("OK", role: .cancel) {}
        }
        .alert("Name this spot", isPresented: $isNaming) {
            TextField("Name", text: $name)
            Button("Save") {
                // Counted again: the number of spots can change while the prompt is open.
                switch adding {
                case .limitReached: showPaywall = true
                case .add(let replacing):
                    let leaving = spots.filter { !$0.isGone && replacing.contains($0.id) }
                    model.saved(water, as: SpotSaver.save(water, name: name, count: spots.count - leaving.count, replacing: leaving, in: modelContext))
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .sheet(isPresented: $showPaywall) { PaywallView() }
    }
}

/// A titled card.
private struct Section<Content: View>: View {
    let title: LocalizedStringKey
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.headline).accessibilityAddTraits(.isHeader)
            content
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.card, in: .rect(cornerRadius: Theme.cardRadius))
    }
}

private struct Callout: View {
    let symbol: String
    let text: LocalizedStringKey

    var body: some View {
        Label { Text(text) } icon: { Image(systemName: symbol).foregroundStyle(Theme.accent) }
            .font(.subheadline.weight(.medium))
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Theme.well, in: .rect(cornerRadius: Theme.cardRadius))
    }
}

/// What helps and what holds the bite back at the shown hour, in one line each.
private struct Verdict: View {
    let point: ScorePoint
    let hasTide: Bool

    var body: some View {
        let c = point.contributions
        var all: [(String, Double)] = [
            (String(localized: "Light"), c.light), (String(localized: "Water temperature"), c.thermal), (String(localized: "Wind"), c.wind),
            (String(localized: "Pressure trend"), c.pressure), (String(localized: "Moon"), c.solunar),
        ]
        let _ = hasTide ? all.append((String(localized: "Tide"), c.tide)) : ()
        let worst = all.min { $0.1 < $1.1 }, best = all.max { $0.1 < $1.1 }
        VStack(spacing: 8) {
            if let best, best.1 > 0.02 { Callout(symbol: "arrow.up.circle.fill", text: "Helped most by: \(best.0)") }
            if let worst, worst.1 < -0.02 { Callout(symbol: "arrow.down.circle.fill", text: "Held back by: \(worst.0)") }
        }
    }
}

private struct WeekColumns: View {
    let days: [DayOutlooks.ScoredDay]
    let freeDays: Int
    let selected: Date
    let timeZone: TimeZone
    let onPick: (_ offset: Int, _ isLocked: Bool) -> Void

    var body: some View {
        HStack(alignment: .bottom, spacing: 4) {
            ForEach(Array(days.enumerated()), id: \.element.date) { offset, day in
                let isLocked = offset >= freeDays
                let index = isLocked ? nil : day.window?.meanIndex
                Button { onPick(offset, isLocked) } label: {
                    VStack(spacing: 5) {
                        if isLocked {
                            Image(systemName: "lock.fill").font(.caption).foregroundStyle(.secondary).accessibilityLabel(Text(verbatim: "Pro"))
                        } else {
                            Text(verbatim: index.map { Int($0.rounded()).localDigits } ?? "–").font(.caption.weight(.semibold)).monospacedDigit()
                        }
                        RoundedRectangle(cornerRadius: 5)
                            .fill(index.map { WaterRamp.color($0) } ?? .gray.opacity(0.3))
                            .frame(height: max(6, ((index ?? 15) - 15) * 0.9))
                        Text(verbatim: name(day.date)).font(.caption2.weight(day.date == selected ? .bold : .regular))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
                    .background(day.date == selected ? AnyShapeStyle(Theme.well) : AnyShapeStyle(.clear), in: .rect(cornerRadius: Theme.wellRadius))
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
            }
        }
        .frame(minHeight: 118, alignment: .bottom)
    }

    private func name(_ day: Date) -> String {
        var style = Date.FormatStyle.dateTime.weekday(.abbreviated)
        style.timeZone = timeZone
        return day.formatted(style)
    }
}

/// The fish that live in this water, best suited to the shown hour first.
private struct FishHere: View {
    let model: WaterMapModel
    let water: WaterMapModel.Picked
    let living: FishRanges.Water
    let ranked: [WaterMapModel.Ranked]
    @State private var showsAll = false

    var body: some View {
        Section(title: water.isSalt ? "Fish that live here: \(living.species.count)" : "Fish in this area: \(living.species.count)") {
            if living.species.isEmpty {
                Text("None of the fish BiteCurve knows is recorded here.").font(.subheadline).foregroundStyle(.secondary)
            }
            ForEach(showsAll ? ranked : Array(ranked.prefix(5))) { item in
                FishRow(species: item.species, index: item.index, isSelected: item.species == model.species) {
                    model.species = item.species == model.species ? .general : item.species
                }
            }
            if ranked.count > 5 {
                Button(showsAll ? "Show fewer" : "Show all \(ranked.count)") { withAnimation(.snappy) { showsAll.toggle() } }
                    .font(.subheadline.weight(.medium))
            }
            if !water.isSalt, !living.species.isEmpty {
                Text("Seen in lakes and rivers around here. Not every water holds all of them.").font(.footnote).foregroundStyle(.secondary)
            }
            if living.isUncertain { UncertainNote() }
        }
    }
}

private struct FishRow: View {
    let species: Species
    let index: Double?
    let isSelected: Bool
    let onPick: () -> Void

    var body: some View {
        Button(action: onPick) {
            HStack(spacing: 12) {
                SpeciesThumb(species: species)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: species.localizedName).font(.subheadline.weight(.semibold))
                    Text(verbatim: species.scientificName).font(.caption).italic().foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                if isSelected { Image(systemName: "checkmark.circle.fill").foregroundStyle(Theme.accent) }
                IndexGauge(index: index, size: 38)
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

private struct UncertainNote: View {
    var body: some View {
        Label("Few sightings are reported around here, so this list may miss fish.", systemImage: "questionmark.circle")
            .font(.footnote)
            .foregroundStyle(.secondary)
    }
}

/// The list behind the fish chip: only fish that live in the area on screen.
struct LivingFishView: View {
    let model: WaterMapModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                SwiftUI.Section {
                    Button { pick(.general) } label: {
                        HStack {
                            Label("All fish", systemImage: "fish.fill")
                            Spacer()
                            if model.species == .general { Image(systemName: "checkmark").foregroundStyle(Theme.accent) }
                        }
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
                fishSection(model.sea.map(FishRanges.seaName) ?? String(localized: "Sea"), model.seaFish)
                fishSection(String(localized: "Lakes and rivers"), model.freshFish)
                if model.fishCount == 0 {
                    Text("No water in view").foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Fish in this area")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
    }

    @ViewBuilder
    private func fishSection(_ title: String, _ fish: [Species]) -> some View {
        if !fish.isEmpty {
            let sorted = fish.sorted { (model.ranked[$0] ?? 0) > (model.ranked[$1] ?? 0) }
            SwiftUI.Section {
                ForEach(sorted, id: \.self) { species in
                    FishRow(species: species, index: model.ranked[species], isSelected: species == model.species) { pick(species) }
                }
                if model.isUncertain { UncertainNote() }
            } header: {
                HStack {
                    Text(verbatim: title)
                    Spacer()
                    Text(verbatim: fish.count.localDigits)
                }
            }
        }
    }

    private func pick(_ species: Species) {
        model.species = species
        dismiss()
    }
}
