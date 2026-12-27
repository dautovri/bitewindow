import BiteCore
import Charts
import SwiftUI

// MARK: Hour by hour

/// The day's weather hour by hour: sky, chance of rain, temperature, wind and gusts, with the
/// bite index of each hour for Pro. Everything comes from the forecast already downloaded for the score.
struct HourlyCard: View {
    let hours: [HourConditions]
    /// The day's score points; nil hides the index row (free plan).
    let points: [ScorePoint]?
    let nights: [ClosedRange<Date>]
    let timeZone: TimeZone
    /// The hour to start at: the current hour today, the first hour on other days.
    let now: Date?

    private func isNight(_ time: Date) -> Bool {
        // An hour that is mostly after sunrise shows the day's sky.
        nights.contains { $0.contains(time) && time < $0.upperBound.addingTimeInterval(-1800) }
    }

    private func skySymbol(_ hour: HourConditions) -> String {
        let night = isNight(hour.time)
        if let chance = hour.precipChance, chance >= 0.5 {
            return hour.precipIsSnow == true ? "cloud.snow.fill" : "cloud.rain.fill"
        }
        if hour.cloudCover < 0.25 { return night ? "moon.stars.fill" : "sun.max.fill" }
        if hour.cloudCover < 0.7 { return night ? "cloud.moon.fill" : "cloud.sun.fill" }
        return "cloud.fill"
    }

    private func temperature(_ hour: HourConditions) -> String {
        let unit = UnitTemperature(forLocale: .current, usage: .weather)
        let value = Measurement(value: hour.airTempC, unit: UnitTemperature.celsius).converted(to: unit).value.rounded() + 0
        return value.formatted(.number.precision(.fractionLength(0))) + "°"
    }

    /// The number only; the unit stands once in the card's heading.
    private func wind(_ hour: HourConditions) -> String {
        Measurement(value: hour.windSpeedKmh, unit: UnitSpeed.kilometersPerHour).converted(to: Self.windUnit).value
            .formatted(.number.precision(.fractionLength(0)))
    }

    /// Gusts worth showing: at least 8 km/h above the mean wind.
    private func gust(_ hour: HourConditions) -> String? {
        guard let g = hour.gustKmh, g >= hour.windSpeedKmh + 8 else { return nil }
        return Measurement(value: g, unit: UnitSpeed.kilometersPerHour).converted(to: Self.windUnit).value
            .formatted(.number.precision(.fractionLength(0)))
    }

    /// Chance of rain or snow, shown from 20 %.
    private func precip(_ hour: HourConditions) -> String? {
        guard let c = hour.precipChance, c >= 0.2 else { return nil }
        return ((c * 10).rounded() / 10).formatted(.percent.precision(.fractionLength(0)))
    }

    private var hasGusts: Bool { hours.contains { gust($0) != nil } }
    private var hasPrecip: Bool { hours.contains { precip($0) != nil } }

    private static var windUnit: UnitSpeed {
        switch Locale.current.measurementSystem {
        case .us, .uk: return .milesPerHour
        default: return .kilometersPerHour
        }
    }

    private func index(at time: Date) -> Double? {
        guard let points else { return nil }
        let inside = points.filter { $0.time >= time && $0.time < time.addingTimeInterval(3600) }
        guard !inside.isEmpty else { return nil }
        return inside.reduce(0) { $0 + $1.index } / Double(inside.count)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Hour by hour")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                Spacer()
                Label {
                    Text(verbatim: Self.windUnit.symbol)
                } icon: {
                    Image(systemName: "wind")
                }
                .font(.caption)
                .foregroundStyle(.secondary)
                if hasGusts {
                    Text("Gusts")
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(Theme.well, in: .capsule)
                }
            }
            ScrollViewReader { proxy in
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: 2) {
                        ForEach(hours, id: \.time) { hour in
                            column(hour)
                                .id(hour.time)
                        }
                    }
                }
                .scrollIndicators(.hidden)
                .onAppear {
                    if let now, let current = hours.last(where: { $0.time <= now }) {
                        proxy.scrollTo(current.time, anchor: .leading)
                    }
                }
            }
        }
        .card()
    }

    private func column(_ hour: HourConditions) -> some View {
        let past = now.map { hour.time.addingTimeInterval(3600) <= $0 } ?? false
        let score = index(at: hour.time)
        return VStack(spacing: 7) {
            Text(verbatim: hour.time.formatted(Date.FormatStyle(timeZone: timeZone).hour()))
                .font(.caption2.weight(.semibold))
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .fixedSize()
            if points != nil {
                Text(verbatim: score.map { Int($0.rounded()).localDigits } ?? "–")
                    .font(.footnote.weight(.bold))
                    .monospacedDigit()
                    .foregroundStyle((score ?? 0).rounded() >= 50 ? BiteScale.onSolid : Color.primary)
                    .frame(width: 34, height: 24)
                    .background((score ?? 0).rounded() >= 50 ? AnyShapeStyle(BiteScale.color(score)) : AnyShapeStyle(Theme.well),
                                in: .rect(cornerRadius: 7, style: .continuous))
            }
            Image(systemName: skySymbol(hour))
                .symbolRenderingMode(.hierarchical)
                .foregroundStyle(Theme.ink2)
                .frame(height: 20)
            if hasPrecip {
                Text(verbatim: precip(hour) ?? " ")
                    .font(.caption2.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(Theme.tide)
                    .lineLimit(1)
                    .fixedSize()
            }
            Text(verbatim: temperature(hour))
                .font(.subheadline.weight(.semibold))
                .monospacedDigit()
            VStack(spacing: 2) {
                Image(systemName: hour.windFromDeg == nil ? "wind" : "location.north.fill")
                    .font(.caption2)
                    .foregroundStyle(Theme.ink2)
                    // Points where the wind blows to; a bearing is the same in every language.
                    .rotationEffect(.degrees(hour.windFromDeg.map { $0 + 180 } ?? 0))
                    .environment(\.layoutDirection, .leftToRight)
                Text(verbatim: wind(hour))
                    .font(.caption.weight(.medium))
                    .monospacedDigit()
                if hasGusts {
                    Text(verbatim: gust(hour) ?? " ")
                        .font(.caption2.weight(.medium))
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 1)
                        .background(gust(hour) == nil ? Color.clear : Theme.well, in: .capsule)
                        .fixedSize()
                }
            }
        }
        .frame(minWidth: 46)
        .padding(.vertical, 6)
        .opacity(past ? 0.45 : 1)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: hour.time.clock(in: timeZone)))
        .accessibilityValue(Text(verbatim: [score.map { Int($0.rounded()).localDigits }, temperature(hour),
                                            wind(hour) + " " + Self.windUnit.symbol,
                                            gust(hour).map { String(localized: "Gusts \($0) \(Self.windUnit.symbol)") },
                                            precip(hour).map { String(localized: "Chance of rain or snow \($0)") }]
                                            .compactMap { $0 }.joined(separator: ", ")))
    }
}

// MARK: Solunar

/// The solunar periods of a day as anglers know them: a major period of two hours around the
/// moon passing overhead or underfoot, a minor period of one hour around moonrise and moonset.
/// The same moon events the score uses, shown as clock times.
struct SolunarDay {
    struct Period: Identifiable {
        enum Kind { case overhead, underfoot, moonrise, moonset }
        let kind: Kind
        let centre: Date
        var id: Date { centre }
        var isMajor: Bool { kind == .overhead || kind == .underfoot }
        var start: Date { centre.addingTimeInterval(isMajor ? -3600 : -1800) }
        var end: Date { centre.addingTimeInterval(isMajor ? 3600 : 1800) }

        var name: LocalizedStringKey {
            switch kind {
            case .overhead: return "Moon overhead"
            case .underfoot: return "Moon underfoot"
            case .moonrise: return "Moonrise"
            case .moonset: return "Moonset"
            }
        }

        var symbol: String {
            switch kind {
            case .overhead: return "arrow.up.to.line"
            case .underfoot: return "arrow.down.to.line"
            case .moonrise: return "moonrise.fill"
            case .moonset: return "moonset.fill"
            }
        }
    }

    let periods: [Period]
    let phaseAngle: Double
    let illumination: Double

    init(dayStart: Date, dayEnd: Date, latitude: Double, longitude: Double) {
        // An hour either side, so a period that crosses midnight still shows on this day.
        let moon = Astro.events(.moon, from: dayStart.addingTimeInterval(-3600), to: dayEnd.addingTimeInterval(3600),
                                latitude: latitude, longitude: longitude)
        periods = (moon.upperTransits.map { Period(kind: .overhead, centre: $0) }
            + moon.lowerTransits.map { Period(kind: .underfoot, centre: $0) }
            + moon.rises.map { Period(kind: .moonrise, centre: $0) }
            + moon.sets.map { Period(kind: .moonset, centre: $0) })
            .filter { $0.end > dayStart && $0.start < dayEnd }
            .sorted { $0.centre < $1.centre }
        let noon = dayStart.addingTimeInterval(dayEnd.timeIntervalSince(dayStart) / 2)
        phaseAngle = Astro.moonPhaseAngle(noon)
        illumination = Astro.moonIllumination(noon)
    }

    var phaseName: LocalizedStringKey {
        let names: [LocalizedStringKey] = ["New moon", "Waxing crescent", "First quarter", "Waxing gibbous",
                                           "Full moon", "Waning gibbous", "Last quarter", "Waning crescent"]
        let index = Int(((phaseAngle + 22.5).truncatingRemainder(dividingBy: 360)) / 45)
        return names[min(max(index, 0), 7)]
    }
}

struct SolunarCard: View {
    let solunar: SolunarDay
    let conditions: Conditions
    let timeZone: TimeZone
    /// Set on today, to mark the period that is running.
    let now: Date?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Text("Solunar times")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                Spacer()
                Image(systemName: conditions.moonSymbol)
                    .symbolRenderingMode(.hierarchical)
                    .foregroundStyle(Theme.ink2)
                    .accessibilityHidden(true)
                (Text(solunar.phaseName) + Text(verbatim: " · " + solunar.illumination.formatted(.percent.precision(.fractionLength(0)))))
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            if solunar.periods.isEmpty {
                Text("No moon events on this day.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            } else {
                VStack(spacing: 8) {
                    ForEach(solunar.periods) { period in
                        row(period)
                    }
                }
            }
            Text("Major periods: two hours around the moon overhead or underfoot. Minor periods: one hour around moonrise and moonset.")
                .font(.caption)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .card()
    }

    private func row(_ period: SolunarDay.Period) -> some View {
        let running = now.map { $0 >= period.start && $0 <= period.end } ?? false
        return HStack(spacing: 10) {
            Image(systemName: period.symbol)
                .symbolRenderingMode(.hierarchical)
                .foregroundStyle(period.isMajor ? Theme.accent : Theme.ink2)
                .frame(width: 24)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                HStack(spacing: 6) {
                    Group { if period.isMajor { Text("Major") } else { Text("Minor") } }
                        .font(.subheadline.weight(.semibold))
                    if running {
                        Text("Now")
                            .font(.caption2.weight(.bold))
                            .textCase(.uppercase)
                            .foregroundStyle(BiteScale.onSolid)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Theme.accent, in: .capsule)
                    }
                }
                Text(period.name)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Spacer(minLength: 8)
            Text(verbatim: "\(period.start.clock(in: timeZone)) – \(period.end.clock(in: timeZone))")
                .font(.subheadline.weight(period.isMajor ? .bold : .medium))
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .padding(.vertical, 8)
        .padding(.horizontal, 10)
        .background(period.isMajor ? Theme.accent.opacity(0.10) : Theme.well.opacity(0.6),
                    in: .rect(cornerRadius: Theme.wellRadius, style: .continuous))
        .accessibilityElement(children: .combine)
    }
}

// MARK: Tide

/// Tides at a saltwater spot as their own view: what the water does now, the day's curve with
/// its high and low waters, each with time and height, and whether the flow is strong or weak
/// this week.
struct TideCard: View {
    let station: TideStation
    let dayStart: Date
    let dayEnd: Date
    let timeZone: TimeZone
    /// Set on today.
    let now: Date?
    /// The curve is part of Pro; the times and heights are for everyone.
    let showsCurve: Bool
    var onUnlock: () -> Void = {}

    private var zoneCalendar: Calendar { var c = Calendar.current; c.timeZone = timeZone; return c }

    /// Feet where people measure in feet.
    private func height(_ metres: Double) -> String {
        let us = Locale.current.measurementSystem == .us
        let value = us ? metres * 3.28084 : metres
        let unit: UnitLength = us ? .feet : .meters
        return Measurement(value: value, unit: unit)
            .formatted(.measurement(width: .abbreviated, usage: .asProvided, numberFormatStyle: .number.precision(.fractionLength(1))))
    }

    /// Spring tides at new and full moon, neap tides at the quarters.
    private var strength: (text: LocalizedStringKey, symbol: String)? {
        let mid = dayStart.addingTimeInterval(dayEnd.timeIntervalSince(dayStart) / 2)
        let value = Terms.springTide(phaseAngle: Astro.moonPhaseAngle(mid))
        if value > 0.5 { return ("Spring tides: strong flow", "arrow.up.and.down") }
        if value < -0.5 { return ("Neap tides: weak flow", "equal") }
        return nil
    }

    var body: some View {
        let extremes = station.extremes(from: dayStart, to: dayEnd)
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Tides")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                Spacer()
                if let strength {
                    Label(strength.text, systemImage: strength.symbol)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)
                }
            }

            if let now {
                let rising = station.rate(at: now) > 0
                // The next turn may be after midnight.
                let next = station.extremes(from: now, to: now.addingTimeInterval(14 * 3600)).first
                HStack(spacing: 12) {
                    Image(systemName: rising ? "arrow.up.right.circle.fill" : "arrow.down.right.circle.fill")
                        .font(.largeTitle)
                        .symbolRenderingMode(.hierarchical)
                        .foregroundStyle(Theme.tide)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Group { if rising { Text("Rising") } else { Text("Falling") } }
                            .font(.title3.weight(.bold))
                        if let next {
                            Group {
                                if next.isHigh {
                                    Text("High water at \(next.time.clock(in: timeZone)) · \(height(next.height))")
                                } else {
                                    Text("Low water at \(next.time.clock(in: timeZone)) · \(height(next.height))")
                                }
                            }
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                        }
                    }
                }
                .accessibilityElement(children: .combine)
            }

            if showsCurve {
                curve(extremes)
                    .frame(height: 150)
            } else {
                Button(action: onUnlock) {
                    Label("Unlock the tide curve", systemImage: "lock.fill")
                        .font(.footnote.weight(.semibold))
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(Theme.well, in: .rect(cornerRadius: Theme.wellRadius, style: .continuous))
                }
                .buttonStyle(.plain)
            }

            if !extremes.isEmpty {
                // Two per row on narrow screens, all four in a row where there is room.
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 130), spacing: 8)], spacing: 8) {
                    ForEach(extremes, id: \.time) { extreme in
                        HStack(spacing: 8) {
                            Image(systemName: extreme.isHigh ? "arrowtriangle.up.fill" : "arrowtriangle.down.fill")
                                .font(.caption)
                                .foregroundStyle(Theme.tide)
                                .accessibilityHidden(true)
                            VStack(alignment: .leading, spacing: 0) {
                                Text(verbatim: extreme.time.clock(in: timeZone))
                                    .font(.subheadline.weight(.bold))
                                    .monospacedDigit()
                                (Text(extreme.isHigh ? "High" : "Low") + Text(verbatim: " · " + height(extreme.height)))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer(minLength: 0)
                        }
                        .padding(.vertical, 8)
                        .padding(.horizontal, 10)
                        .background(Theme.well.opacity(0.6), in: .rect(cornerRadius: Theme.wellRadius, style: .continuous))
                        .accessibilityElement(children: .combine)
                    }
                }
            }

            VStack(alignment: .leading, spacing: 2) {
                LabeledContent("Tide station", value: station.name)
                    .font(.footnote)
                Text("Tide predictions from NOAA harmonic constants. Not for navigation.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .card()
    }

    private func curve(_ extremes: [TideStation.Extreme]) -> some View {
        let samples = station.curve(from: dayStart, to: dayEnd)
        let low = samples.map(\.height).min() ?? 0, high = samples.map(\.height).max() ?? 1
        let pad = max(0.1, (high - low) * 0.22)
        return Chart {
            ForEach(samples, id: \.time) { sample in
                AreaMark(x: .value("Time", sample.time), yStart: .value("Floor", low - pad), yEnd: .value("Tide", sample.height))
                    .interpolationMethod(.catmullRom)
                    .foregroundStyle(LinearGradient(colors: [Theme.tide.opacity(0.32), Theme.tide.opacity(0.04)],
                                                    startPoint: .top, endPoint: .bottom))
                LineMark(x: .value("Time", sample.time), y: .value("Tide", sample.height))
                    .interpolationMethod(.catmullRom)
                    .lineStyle(StrokeStyle(lineWidth: 2.5, lineCap: .round))
                    .foregroundStyle(Theme.tide)
            }
            ForEach(extremes, id: \.time) { extreme in
                PointMark(x: .value("Time", extreme.time), y: .value("Tide", extreme.height))
                    .symbolSize(50)
                    .foregroundStyle(Theme.tide)
                    .annotation(position: extreme.isHigh ? .top : .bottom, spacing: 3) {
                        Text(verbatim: extreme.time.clock(in: timeZone))
                            .font(.caption2.weight(.semibold))
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
            }
            if let now, now >= dayStart, now <= dayEnd {
                RuleMark(x: .value("Now", now))
                    .lineStyle(StrokeStyle(lineWidth: 1.5))
                    .foregroundStyle(Color.primary.opacity(0.6))
            }
        }
        .chartYScale(domain: (low - pad)...(high + pad))
        .chartXScale(domain: dayStart...dayEnd)
        .chartYAxis(.hidden)
        .chartXAxis {
            AxisMarks(values: .stride(by: .hour, count: 6, calendar: zoneCalendar)) { _ in
                AxisGridLine()
                AxisValueLabel(format: Date.FormatStyle(timeZone: timeZone).hour())
            }
        }
        .accessibilityLabel("Tide height through the day")
    }
}

// MARK: Helps and hurts

/// The window's factors in words: what pushes the index up and what pulls it down, strongest
/// first. The bars with the sizes are in `FactorBreakdown` (Pro).
struct HelpsHurts: View {
    let factors: [FactorBreakdown.Factor]

    /// The same line `FactorBreakdown` draws between neutral and a push.
    private static let floor = 0.02

    var body: some View {
        let helps = factors.filter { $0.value > Self.floor }.sorted { $0.value > $1.value }.prefix(3)
        let hurts = factors.filter { $0.value < -Self.floor }.sorted { $0.value < $1.value }.prefix(3)
        if !helps.isEmpty || !hurts.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                if !helps.isEmpty { line("Helps", "arrow.up.circle.fill", WidgetPalette.color(70), Array(helps)) }
                if !hurts.isEmpty { line("Hurts", "arrow.down.circle.fill", Theme.ink2, Array(hurts)) }
            }
        }
    }

    private func line(_ title: LocalizedStringKey, _ symbol: String, _ color: Color, _ items: [FactorBreakdown.Factor]) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Image(systemName: symbol)
                .foregroundStyle(color)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(title)
                    .font(.caption2.weight(.bold))
                    .textCase(.uppercase)
                    .foregroundStyle(.secondary)
                Text(verbatim: items.map { item in item.reading.map { "\(item.name) (\($0))" } ?? item.name }.joined(separator: " · "))
                    .font(.subheadline)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
