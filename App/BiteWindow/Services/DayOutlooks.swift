import BiteCore
import Foundation

/// One day at a spot: its best two-hour window, if the forecast still has one.
struct DayOutlook: Sendable, Identifiable, Equatable {
    /// Midnight at the spot.
    let date: Date
    let window: BiteWindow?
    var id: Date { date }
    var index: Double? { window?.meanIndex }
}

/// A spot's data in a form that can leave the main actor (the planner, alerts and widgets
/// score many days at once).
struct SpotSummaryInput: Sendable {
    let id: UUID
    let name: String
    let context: SpotContext
    let timeZone: TimeZone
    let hours: [HourConditions]

    var calendar: Calendar {
        var calendar = Calendar.current
        calendar.timeZone = timeZone
        return calendar
    }
}

extension Calendar {
    /// The start of the day `days` after `day`. Where the clocks change at midnight (Chile, Egypt)
    /// a day can begin at 01:00: adding days alone would keep that 01:00 for every later day.
    func midnight(daysAfter day: Date, _ days: Int) -> Date? {
        date(byAdding: .day, value: days, to: day).map { startOfDay(for: $0) }
    }
}

enum DayOutlooks {
    /// One scored day: its best window and the curve it came from.
    struct ScoredDay: Sendable {
        /// Midnight at the spot.
        let date: Date
        let window: BiteWindow?
        let points: [ScorePoint]
    }

    /// The one place that cuts a forecast into days. The next `days` days at a spot, today
    /// first; today's window starts no earlier than now (less one 15-minute step), later days
    /// use the whole day. Every screen, the planner, alerts and widgets score days through here,
    /// so they always agree. `pressure` replaces the forecast pressure (live barometer).
    static func days(context: SpotContext, hours: [HourConditions], calendar: Calendar, days: Int,
                     pressure: Terms.PressureSeries? = nil, now: Date = Date()) -> [ScoredDay] {
        let today = calendar.startOfDay(for: now)
        guard days > 0, let end = calendar.midnight(daysAfter: today, days) else { return [] }
        let points = Forecaster.curve(context: context, hours: hours, from: today, to: end,
                                      pressure: pressure, fillMissingWeather: true)
        let cutoff = now.addingTimeInterval(-900)
        let byDay = Dictionary(grouping: points.filter { $0.time < end }) { calendar.startOfDay(for: $0.time) }
        return (0..<days).compactMap { offset in
            guard let day = calendar.midnight(daysAfter: today, offset) else { return nil }
            let dayPoints = byDay[day] ?? []
            let window = Forecaster.bestWindow(in: dayPoints, notBefore: day == today ? cutoff : nil)
            return ScoredDay(date: day, window: window, points: dayPoints)
        }
    }

    /// The next `days` days at a spot as the planner, alerts and widgets need them.
    static func compute(context: SpotContext, hours: [HourConditions], calendar: Calendar, days: Int,
                        now: Date = Date()) -> [DayOutlook] {
        Self.days(context: context, hours: hours, calendar: calendar, days: days, now: now)
            .map { DayOutlook(date: $0.date, window: $0.window) }
    }

    /// Every saved spot with its saved forecast and tide (no network), ready to score off the
    /// main actor. Downloads happen in `OfflineStore.refresh` before this runs.
    @MainActor
    static func inputs(for spots: [Spot]) async -> [SpotSummaryInput] {
        var out: [SpotSummaryInput] = []
        // The caller may have waited since it fetched them, and one may be deleted by now.
        for spot in spots where !spot.isGone {
            let hours = ForecastService.shared.cached(latitude: spot.latitude, longitude: spot.longitude)?.hours ?? []
            var context = spot.context
            if spot.isSalt {
                context.tide = ForecastService.shared.cachedTideStation(latitude: spot.latitude, longitude: spot.longitude)
            }
            out.append(SpotSummaryInput(id: spot.id, name: spot.name, context: context, timeZone: spot.timeZone, hours: hours))
        }
        return out
    }

    /// `days` days for each spot, computed off the main actor.
    static func compute(_ inputs: [SpotSummaryInput], days: Int, now: Date = Date()) async -> [UUID: [DayOutlook]] {
        await Task.detached(priority: .userInitiated) {
            var out: [UUID: [DayOutlook]] = [:]
            for input in inputs {
                out[input.id] = compute(context: input.context, hours: input.hours, calendar: input.calendar, days: days, now: now)
            }
            return out
        }.value
    }
}
