import BiteCore
import CoreLocation
import Foundation
import WeatherKit
import os

/// Apple Weather asked from the phone itself, for when the weather server cannot give a fresh
/// forecast (down, unreachable, or its daily budget spent). Same hours and fields as the
/// server's `/wx` answer, so the rest of the app cannot tell the two apart.
///
/// Only the centre of the 5 km map cell is sent, never the spot itself, like the server does.
/// Calls count against the same WeatherKit allowance as the server's, so a cell is asked at
/// most once every 30 minutes after an answer, and again after 2 minutes when one failed
/// (often only because the phone had no signal).
enum DeviceWeather {
    private static let log = Logger(subsystem: "com.dautovri.bitecurve", category: "weather")
    private static let lock = NSLock()
    /// When each cell may be asked again.
    private nonisolated(unsafe) static var nextTry: [String: Date] = [:]
    static let afterAnswer: TimeInterval = 30 * 60
    static let afterFailure: TimeInterval = 2 * 60

    static var isEnabled: Bool {
        #if DEBUG
        // `-BCNoDeviceWeather YES`: failure drills where Apple Weather must be out of reach too.
        if UserDefaults.standard.bool(forKey: "BCNoDeviceWeather") { return false }
        #endif
        return true
    }

    /// The server-shaped JSON for the cell, or nil when asked within the last 30 minutes or
    /// when Apple Weather does not answer.
    static func forecast(gh: String, now: Date = Date()) async -> Data? {
        guard isEnabled, let centre = Geohash.decode(gh) else { return nil }
        let due = lock.withLock {
            if let next = nextTry[gh], now < next { return false }
            // Held while the call is under way, so two callers cannot both ask.
            nextTry[gh] = now.addingTimeInterval(afterAnswer)
            return true
        }
        guard due else { return nil }
        // The server's range: 48 hours back for the pressure trend, 240 ahead.
        let hour = Date(timeIntervalSince1970: (now.timeIntervalSince1970 / 3600).rounded(.down) * 3600)
        let start = hour.addingTimeInterval(-48 * 3600)
        let end = hour.addingTimeInterval(240 * 3600)
        let location = CLLocation(latitude: centre.latitude, longitude: centre.longitude)
        do {
            let forecast = try await WeatherService.shared.weather(for: location, including: .hourly(startDate: start, endDate: end))
            let hours = forecast.forecast.map { h in
                Hour(t: h.date,
                     p: h.pressure.converted(to: .hectopascals).value,
                     c: h.cloudCover,
                     ws: h.wind.speed.converted(to: .kilometersPerHour).value,
                     wd: h.wind.direction.converted(to: .degrees).value,
                     ta: h.temperature.converted(to: .celsius).value,
                     g: h.wind.gust?.converted(to: .kilometersPerHour).value,
                     pc: h.precipitationChance,
                     snow: [.snow, .sleet, .hail, .mixed].contains(h.precipitation))
            }
            // JSONSerialization cannot write NaN or infinity (it raises, which `try?` cannot catch).
            .filter { $0.p.isFinite && $0.p > 0 && $0.c.isFinite && $0.ws.isFinite && $0.ta.isFinite }
            guard !hours.isEmpty else {
                failed(gh, now)
                return nil
            }
            log.info("Apple Weather on the phone answered for \(gh, privacy: .private): \(hours.count) hours")
            return payload(gh: gh, fetchedAt: now, hours: hours)
        } catch {
            log.info("Apple Weather on the phone failed: \(error.localizedDescription, privacy: .public)")
            failed(gh, now)
            return nil
        }
    }

    private static func failed(_ gh: String, _ now: Date) {
        lock.withLock { nextTry[gh] = now.addingTimeInterval(afterFailure) }
    }

    struct Hour {
        let t: Date
        let p: Double
        let c: Double
        let ws: Double
        let wd: Double?
        let ta: Double
        var g: Double? = nil
        var pc: Double? = nil
        var snow = false
    }

    /// The JSON the server's `/wx` sends, which `ForecastService` decodes and saves.
    static func payload(gh: String, fetchedAt: Date, hours: [Hour]) -> Data? {
        let hours = hours.filter { $0.p.isFinite && $0.c.isFinite && $0.ws.isFinite && $0.ta.isFinite }
        guard !hours.isEmpty else { return nil }
        let iso = ISO8601DateFormatter()
        let object: [String: Any] = [
            "gh": gh,
            "fetchedAt": iso.string(from: fetchedAt),
            "hours": hours.map { h -> [String: Any] in
                var row: [String: Any] = ["t": iso.string(from: h.t), "p": h.p, "c": h.c, "ws": h.ws, "ta": h.ta]
                if let wd = h.wd, wd.isFinite { row["wd"] = wd }
                if let g = h.g, g.isFinite { row["g"] = g }
                if let pc = h.pc, pc.isFinite {
                    row["pc"] = pc
                    row["pt"] = h.snow ? "snow" : "rain"
                }
                return row
            },
        ]
        return try? JSONSerialization.data(withJSONObject: object)
    }
}
