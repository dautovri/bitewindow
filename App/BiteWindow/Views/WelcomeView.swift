import BiteCore
import Charts
import SwiftData
import SwiftUI

/// A real water used as the welcome screen's live sample, picked by the phone's region.
struct SampleWater: Equatable, Sendable {
    let name: String
    let latitude: Double
    let longitude: Double
    let water: WaterType
    let species: Species
    let timeZoneID: String

    var timeZone: TimeZone { TimeZone(identifier: timeZoneID) ?? .current }

    /// A water anglers in that part of the world know. Australia gets a bay: the app has no
    /// Australian freshwater fish, and at sea it scores without a species.
    static func forRegion(_ code: String? = Locale.current.region?.identifier) -> SampleWater {
        switch code?.uppercased() {
        case "US", "CA", "MX":
            return .init(name: "Lake Minnetonka", latitude: 44.933, longitude: -93.563,
                         water: .warmFreshwater, species: .walleye, timeZoneID: "America/Chicago")
        case "AU", "NZ":
            return .init(name: "Botany Bay", latitude: -34.0, longitude: 151.2,
                         water: .inshoreSalt, species: .general, timeZoneID: "Australia/Sydney")
        case "GB", "IE":
            return .init(name: "Loch Lomond", latitude: 56.08, longitude: -4.58,
                         water: .warmFreshwater, species: .northernPike, timeZoneID: "Europe/London")
        default:
            return .init(name: "Lake Constance", latitude: 47.62, longitude: 9.38,
                         water: .warmFreshwater, species: .europeanPerch, timeZoneID: "Europe/Berlin")
        }
    }

    /// Every water `forRegion` can give. Names and coordinates have not changed since the sample
    /// was first saved as a spot; if one ever does, keep the old one in `SampleSpotRule.KnownSample` form.
    static let all: [SampleWater] = ["US", "AU", "GB", nil].map { forRegion($0) }

    func makeSpot() -> Spot {
        let spot = Spot(name: name, latitude: latitude, longitude: longitude)
        spot.water = water
        spot.species = species
        spot.timeZoneID = timeZoneID
        spot.isSample = true
        return spot
    }

    /// UserDefaults flag: stores from before `Spot.isSample` were looked through.
    static let flaggedUnmarkedKey = "sampleSpotFlagChecked"

    /// Once after an update: flags the sample a version without `Spot.isSample` saved, so it stops
    /// using up a free spot (see `SampleSpotRule.unflaggedSamples` for how it is recognised).
    @MainActor
    static func flagUnmarked(in context: ModelContext, defaults: UserDefaults = .standard) {
        guard !defaults.bool(forKey: flaggedUnmarkedKey), let spots = try? context.fetch(FetchDescriptor<Spot>()) else { return }
        let ids = SampleSpotRule.unflaggedSamples(
            among: spots.filter { !$0.isSample }.map { .init(id: $0.id, name: $0.name, latitude: $0.latitude, longitude: $0.longitude) },
            rememberedID: defaults.string(forKey: WelcomeView.sampleSpotKey),
            known: all.map { .init(name: $0.name, latitude: $0.latitude, longitude: $0.longitude) })
        for spot in spots where ids.contains(spot.id) { spot.isSample = true }
        if !ids.isEmpty { try? context.save() }
        defaults.set(true, forKey: flaggedUnmarkedKey)
    }

    /// Today's curve from sun, moon and (at sea) the moon-phase tide only: worked out on the
    /// phone, so it shows with no network, and it never pretends to know the weather.
    func today(now: Date = Date()) -> (points: [ScorePoint], window: BiteWindow?, nights: [ClosedRange<Date>], span: ClosedRange<Date>) {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let start = calendar.startOfDay(for: now)
        let end = start.addingTimeInterval(86_400)
        let context = SpotContext(latitude: latitude, longitude: longitude, water: water, species: species)
        let points = Forecaster.curve(context: context, hours: [], from: start, to: end, fillMissingWeather: true)
        return (points, Forecaster.bestWindow(in: points), Daylight.nights(from: start, to: end, latitude: latitude, longitude: longitude), start...end)
    }
}

/// First launch, one screen: a live bite curve for a real water you can drag through, then
/// that water on the map, your own position, or a search. Nothing is asked or saved before
/// a choice is made.
struct WelcomeView: View {
    enum Choice { case sample(SampleWater), locate, search, skip }

    /// UserDefaults flag: offer the Pro trial once, after the first spot has a forecast.
    static let offerTrialKey = "offerTrialAfterFirstSpot"
    /// The spot the welcome screen's sample saved, so it is not mistaken for a water the person chose.
    static let sampleSpotKey = "welcomeSampleSpotID"

    /// The Pro trial is offered once, when the person has saved one water of their own. The welcome
    /// screen's sample does not count: with only that, they have not seen a forecast for their water yet.
    nonisolated static func trialOfferIsDue(spotIDs: [UUID], sampleSpotID: String?, isPro: Bool, isArmed: Bool) -> Bool {
        guard isArmed, !isPro else { return false }
        return spotIDs.filter { $0.uuidString != sampleSpotID }.count == 1
    }

    let onChoice: (Choice) -> Void

    private let sample = SampleWater.forRegion()

    var body: some View {
        GeometryReader { proxy in
            let wide = proxy.size.width > 700 && proxy.size.width > proxy.size.height * 0.9
            let large = proxy.size.width > 700
            ScrollView {
                Group {
                    if wide {
                        HStack(alignment: .center, spacing: 40) {
                            VStack(alignment: .leading, spacing: 24) { header(alignment: .leading); buttons }
                                .frame(maxWidth: 420)
                            SampleHero(sample: sample, chartHeight: 220).frame(maxWidth: 560)
                        }
                    } else {
                        VStack(spacing: 22) {
                            header(alignment: .center)
                            SampleHero(sample: sample, chartHeight: large ? 260 : 150)
                            buttons.frame(maxWidth: 520)
                        }
                        .frame(maxWidth: large ? 720 : 520)
                    }
                }
                .padding(.horizontal, 24)
                .padding(.bottom, 24)
                .frame(maxWidth: .infinity, minHeight: proxy.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .safeAreaInset(edge: .top) { topBar }
        .background(Theme.background.ignoresSafeArea())
    }

    private var topBar: some View {
        HStack {
            Label("Free · No account", systemImage: "checkmark.circle.fill")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Theme.accent)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(Theme.accent.opacity(0.12), in: .capsule)
            Spacer()
            Button("Skip") { onChoice(.skip) }
                .font(.body.weight(.semibold))
                .foregroundStyle(.secondary)
        }
        .padding(.horizontal, 24)
        .padding(.top, 8)
    }

    private func header(alignment: HorizontalAlignment) -> some View {
        VStack(alignment: alignment, spacing: 8) {
            Text("When do the fish bite today?")
                .font(.largeTitle.bold())
            Text(verbatim: String(localized: "A 0–100 bite index for your own lake, river or coast.").localDigits)
                .font(.title3)
                .foregroundStyle(.secondary)
        }
        .multilineTextAlignment(alignment == .center ? .center : .leading)
        .frame(maxWidth: .infinity, alignment: alignment == .center ? .center : .leading)
    }

    private var buttons: some View {
        VStack(spacing: 12) {
            Button {
                onChoice(.sample(sample))
            } label: {
                Label("Open \(sample.name) on the map", systemImage: "map.fill")
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
            }
            .buttonStyle(.borderedProminent)
            .foregroundStyle(BiteScale.onSolid)
            .buttonBorderShape(.capsule)
            .tint(Theme.accent)

            Button {
                onChoice(.locate)
            } label: {
                Label("Use my location", systemImage: "location.fill")
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
            .tint(Theme.accent)

            Button("Search for my water") { onChoice(.search) }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.accent)
                .padding(.top, 2)
        }
    }
}

/// The live sample: the dial follows a finger dragged along today's curve.
private struct SampleHero: View {
    let sample: SampleWater
    var chartHeight: CGFloat = 150

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var day: (points: [ScorePoint], window: BiteWindow?, nights: [ClosedRange<Date>], span: ClosedRange<Date>)?
    /// The instant the dial shows; nil = now (or the best window when now is outside the day).
    @State private var picked: Date?
    @State private var shown = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .center, spacing: 14) {
                IndexGauge(index: shown ? point?.index : 0, size: 76)
                    .animation(reduceMotion ? nil : .snappy, value: point?.index)
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: sample.name).font(.headline)
                    Text(verbatim: point.map { $0.time.clock(in: sample.timeZone) } ?? "")
                        .font(.subheadline.monospacedDigit())
                        .foregroundStyle(.secondary)
                    if let window = day?.window {
                        Text("Best \(window.start.clock(in: sample.timeZone)) – \(window.end.clock(in: sample.timeZone))")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(BiteScale.color(window.meanIndex))
                    }
                }
                Spacer(minLength: 0)
            }
            if let day {
                BiteCurveChart(points: day.points, window: day.window, nights: day.nights,
                               domain: day.span, timeZone: sample.timeZone)
                    .frame(height: chartHeight)
                    .chartOverlay { chart in
                        GeometryReader { geo in
                            Rectangle().fill(.clear).contentShape(.rect)
                                .gesture(DragGesture(minimumDistance: 0).onChanged { drag in
                                    guard let plot = chart.plotFrame else { return }
                                    let x = drag.location.x - geo[plot].origin.x
                                    if let t: Date = chart.value(atX: x) {
                                        picked = min(max(t, day.span.lowerBound), day.span.upperBound)
                                    }
                                })
                        }
                    }
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel("Bite index through the day")
                    .accessibilityValue(day.window.map { String(localized: "Best \($0.start.clock(in: sample.timeZone)) – \($0.end.clock(in: sample.timeZone))") } ?? "")
                    .accessibilityAdjustableAction { direction in
                        let step: TimeInterval = direction == .increment ? 3600 : -3600
                        let base = point?.time ?? Date()
                        picked = min(max(base.addingTimeInterval(step), day.span.lowerBound), day.span.upperBound)
                    }
            }
            Text("Drag along the curve. This preview uses sun and moon only.")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(16)
        .background(Theme.card, in: .rect(cornerRadius: Theme.cardRadius, style: .continuous))
        .task {
            day = sample.today()
            if reduceMotion { shown = true } else { withAnimation(.easeOut(duration: 0.8).delay(0.2)) { shown = true } }
        }
    }

    private var point: ScorePoint? {
        guard let day, !day.points.isEmpty else { return nil }
        let now = Date()
        let target = picked ?? (day.span.contains(now) ? now
            : day.window.map { $0.start.addingTimeInterval($0.end.timeIntervalSince($0.start) / 2) } ?? now)
        return day.points.min { abs($0.time.timeIntervalSince(target)) < abs($1.time.timeIntervalSince(target)) }
    }
}
