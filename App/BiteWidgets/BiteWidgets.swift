import SwiftUI
import WidgetKit

@main
struct BiteWidgetsBundle: WidgetBundle {
    var body: some Widget {
        BiteForecastWidget()
    }
}

struct BiteEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
}

struct BiteProvider: TimelineProvider {
    func placeholder(in context: Context) -> BiteEntry {
        BiteEntry(date: Date(), snapshot: .sample())
    }

    func getSnapshot(in context: Context, completion: @escaping (BiteEntry) -> Void) {
        // The widget gallery shows a filled example; a placed widget shows the real thing.
        completion(BiteEntry(date: Date(), snapshot: context.isPreview ? (WidgetSnapshot.load() ?? .sample()) : WidgetSnapshot.load()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<BiteEntry>) -> Void) {
        let now = Date()
        let snapshot = WidgetSnapshot.load()
        let dates = snapshot?.refreshDates(from: now).prefix(40) ?? [now]
        let entries = dates.map { BiteEntry(date: $0, snapshot: snapshot) }
        // The app reloads the timeline whenever it scores new forecasts; this is the fallback.
        completion(Timeline(entries: entries, policy: .after(now.addingTimeInterval(6 * 3600))))
    }
}

struct BiteForecastWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetSnapshot.widgetKind, provider: BiteProvider()) { entry in
            BiteWidgetView(entry: entry)
                .containerBackground(for: .widget) { Color("WidgetBackground") }
        }
        .configurationDisplayName("Bite forecast")
        .description("Your best spot and its best window, today or the next good day.")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}

struct BiteWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: BiteEntry

    private var picks: [WidgetSnapshot.Pick] { entry.snapshot?.picks(at: entry.date) ?? [] }

    var body: some View {
        if let first = picks.first {
            switch family {
            case .systemMedium: MediumView(picks: Array(picks.prefix(3)), now: entry.date)
            case .accessoryCircular: CircularView(pick: first)
            case .accessoryRectangular: RectangularView(pick: first, now: entry.date)
            case .accessoryInline:
                Text(verbatim: "\(first.spot.name) \(Int(first.index.rounded()).localDigits) · \(clock(first.start, first.spot.timeZone))")
            default: SmallView(pick: first, now: entry.date)
            }
        } else {
            EmptyStateView(hasSpots: !(entry.snapshot?.spots.isEmpty ?? true), family: family)
        }
    }
}

/// The bite index is scored from WeatherKit forecasts, so the home screen widgets carry the
/// Apple Weather mark (guideline 5.2.5). WidgetKit allows a link only in the medium (and larger)
/// families, so the medium widget links the legal page (the app opens it, see `RootView`); the
/// small widget is one tap target that opens the app, where the mark and link are on every
/// weather screen. The Lock Screen families have no room for it and accept no links.
private struct WeatherMark: View {
    static let legalURL = URL(string: "https://weatherkit.apple.com/legal-attribution.html")!
    var linked = false

    var body: some View {
        let mark = Text(verbatim: "\u{F8FF}Weather")
            .font(.caption2)
            .foregroundStyle(.secondary)
            .accessibilityLabel(Text(verbatim: "Apple Weather"))
        if linked {
            Link(destination: Self.legalURL) { mark }
        } else {
            mark
        }
    }
}

private func clock(_ date: Date, _ timeZone: TimeZone) -> String {
    var style = Date.FormatStyle(date: .omitted, time: .shortened)
    style.timeZone = timeZone
    return date.formatted(style)
}

/// "Today" is left unsaid; a later day is named.
private func dayLabel(_ pick: WidgetSnapshot.Pick) -> String? {
    guard pick.isLater else { return nil }
    var style = Date.FormatStyle().weekday(.wide)
    style.timeZone = pick.spot.timeZone
    return pick.day.date.formatted(style)
}

/// The app's open 270° dial, with the tick at the top for the neutral 50.
private struct Ring: View {
    let index: Double
    var size: CGFloat = 58

    var body: some View {
        let width = max(4, size * 0.11)
        ZStack {
            Circle()
                .trim(from: 0, to: 0.75)
                .stroke(Color.secondary.opacity(0.2), style: StrokeStyle(lineWidth: width, lineCap: .round))
                .rotationEffect(.degrees(135))
            Circle()
                .trim(from: 0, to: 0.75 * CGFloat(max(0, min(100, index)) / 100))
                .stroke(WidgetPalette.color(index), style: StrokeStyle(lineWidth: width, lineCap: .round))
                .rotationEffect(.degrees(135))
            Capsule()
                .fill(Color.primary.opacity(0.7))
                .frame(width: max(1.5, size * 0.035), height: width + max(3, size * 0.06))
                .padding(.horizontal, max(1.5, size * 0.03))
                .background(Color(uiColor: .systemBackground), in: .capsule)
                .offset(y: -size / 2 + width / 2)
            Text(verbatim: Int(index.rounded()).localDigits)
                .font(.system(size: size * 0.36, weight: .bold, design: .rounded))
                .monospacedDigit()
                .offset(y: size * 0.03)
        }
        // Same dial in every language: in right-to-left the rotation would turn the other way.
        .environment(\.layoutDirection, .leftToRight)
        .frame(width: size, height: size)
    }
}

/// The day screen's words for the steps of the scale.
private func levelLabel(_ index: Double) -> String {
    switch index.rounded() {
    case 65...: return String(localized: "Strong bite")
    case 50..<65: return String(localized: "Above average")
    case 35..<50: return String(localized: "Below average")
    default: return String(localized: "Slow")
    }
}

/// "Thu" for a later day, so the level word keeps its room.
private func shortDayLabel(_ pick: WidgetSnapshot.Pick) -> String? {
    guard pick.isLater else { return nil }
    var style = Date.FormatStyle().weekday(.abbreviated)
    style.timeZone = pick.spot.timeZone
    return pick.day.date.formatted(style)
}

/// The best window in a recessed pill with a clock, as on the Spots list and the day screen.
private struct WindowPill: View {
    let pick: WidgetSnapshot.Pick
    var font: Font = .caption.weight(.semibold)

    var body: some View {
        HStack(spacing: 4) {
            Image(systemName: "clock.fill")
                .foregroundStyle(WidgetPalette.color(pick.index))
            Text(verbatim: "\(clock(pick.start, pick.spot.timeZone)) – \(clock(pick.end, pick.spot.timeZone))")
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .font(font)
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(WidgetPalette.well, in: .capsule)
    }
}

/// The level word in the bite colour, with the day when it is not today.
private struct LevelLine: View {
    let pick: WidgetSnapshot.Pick

    var body: some View {
        Text(verbatim: [shortDayLabel(pick), levelLabel(pick.index)].compactMap { $0 }.joined(separator: " · "))
            .font(.caption2.weight(.semibold))
            .foregroundStyle(WidgetPalette.color(pick.index))
            .lineLimit(1)
            .minimumScaleFactor(0.8)
    }
}

private struct SmallView: View {
    let pick: WidgetSnapshot.Pick
    let now: Date

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(alignment: .top) {
                Ring(index: pick.index, size: 54)
                Spacer(minLength: 0)
                WeatherMark()
            }
            Spacer(minLength: 0)
            Text(verbatim: pick.spot.name)
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            LevelLine(pick: pick)
            WindowPill(pick: pick)
        }
        .accessibilityElement(children: .combine)
    }
}

/// The best spot as on the day screen, then its next days as scored chips.
private struct MediumView: View {
    let picks: [WidgetSnapshot.Pick]
    let now: Date

    private var first: WidgetSnapshot.Pick { picks[0] }

    /// Today and the next days at the spot that carry a score, at most five.
    private var days: [WidgetSnapshot.Day] {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = first.spot.timeZone
        let today = calendar.startOfDay(for: now)
        return Array(first.spot.days.filter { $0.date >= today && $0.index != nil }.prefix(5))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .center, spacing: 12) {
                Ring(index: first.index, size: 50)
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: first.spot.name)
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    LevelLine(pick: first)
                    WindowPill(pick: first)
                }
                Spacer(minLength: 0)
            }
            // Clear of the Apple Weather mark in the top corner.
            .padding(.trailing, 64)
            .accessibilityElement(children: .combine)
            Spacer(minLength: 0)
            HStack(spacing: 6) {
                ForEach(days, id: \.date) { day in
                    DayChip(day: day, timeZone: first.spot.timeZone)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .overlay(alignment: .topTrailing) { WeatherMark(linked: true) }
    }
}

/// A weekday over its score, coloured like the day strip on the day screen.
private struct DayChip: View {
    let day: WidgetSnapshot.Day
    let timeZone: TimeZone

    var body: some View {
        let index = day.index ?? 0
        var style = Date.FormatStyle().weekday(.abbreviated)
        style.timeZone = timeZone
        var full = Date.FormatStyle().weekday(.wide)
        full.timeZone = timeZone
        return VStack(spacing: 2) {
            Text(verbatim: day.date.formatted(style).uppercased())
                .font(.system(size: 9, weight: .semibold))
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            Text(verbatim: Int(index.rounded()).localDigits)
                .font(.system(.caption, design: .rounded, weight: .bold))
                .monospacedDigit()
                .foregroundStyle(index.rounded() >= 50 ? WidgetPalette.onSolid : Color.primary)
                .frame(width: 40, height: 20)
                .background(index.rounded() >= 50 ? WidgetPalette.color(index) : WidgetPalette.well,
                            in: .rect(cornerRadius: 6, style: .continuous))
        }
        .frame(width: 40)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: "\(day.date.formatted(full)), \(Int(index.rounded()).localDigits), \(levelLabel(index))"))
    }
}

private struct CircularView: View {
    let pick: WidgetSnapshot.Pick

    var body: some View {
        Gauge(value: pick.index, in: 0...100) {
            Image(systemName: "fish.fill")
        } currentValueLabel: {
            Text(verbatim: Int(pick.index.rounded()).localDigits)
        }
        .gaugeStyle(.accessoryCircular)
        .accessibilityLabel(Text(verbatim: pick.spot.name))
    }
}

private struct RectangularView: View {
    let pick: WidgetSnapshot.Pick
    let now: Date

    var body: some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(verbatim: pick.spot.name)
                .font(.headline)
                .lineLimit(1)
                .widgetAccentable()
            Text(verbatim: [dayLabel(pick), "\(clock(pick.start, pick.spot.timeZone)) – \(clock(pick.end, pick.spot.timeZone))"]
                .compactMap { $0 }.joined(separator: " · "))
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text("Bite index \(Int(pick.index.rounded()))")
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct EmptyStateView: View {
    let hasSpots: Bool
    let family: WidgetFamily

    var body: some View {
        switch family {
        case .accessoryCircular:
            Image(systemName: "fish.fill")
        case .accessoryInline:
            Text(verbatim: "BiteCurve")
        default:
            VStack(alignment: .leading, spacing: 6) {
                Image(systemName: "fish.fill").foregroundStyle(WidgetPalette.accent)
                Text(hasSpots ? "Open BiteCurve to update the forecast." : "Add a spot in BiteCurve to see its bite forecast here.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }
}

extension WidgetSnapshot {
    /// Example data for the widget gallery.
    static func sample(now: Date = Date()) -> WidgetSnapshot {
        let today = Calendar.current.startOfDay(for: now)
        func spot(_ name: String, _ index: Double, _ hour: Double) -> Spot {
            let start = today.addingTimeInterval(hour * 3600)
            let late = max(start, now.addingTimeInterval(1800))
            // Five scored days, so the medium widget's day chips show in the gallery too.
            let later = [8.0, -14, 3, 11].enumerated().map { offset, delta in
                let date = Calendar.current.date(byAdding: .day, value: offset + 1, to: today) ?? today
                return Day(date: date, index: index + delta, start: date.addingTimeInterval(hour * 3600),
                           end: date.addingTimeInterval(hour * 3600 + 7200))
            }
            return Spot(id: UUID(), name: name, timeZoneID: TimeZone.current.identifier,
                        days: [Day(date: today, index: index, start: late, end: late.addingTimeInterval(7200))] + later)
        }
        return WidgetSnapshot(updated: now, spots: [spot("Lake Fork", 72, 16), spot("Mill Pond", 58, 17.5), spot("North Bay", 44, 6)])
    }
}
