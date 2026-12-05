import BiteCore
import XCTest
@testable import BiteWindow

final class DeviceWeatherTests: XCTestCase {
    /// (A past date: `decode` caps a future `fetchedAt` at now.)
    /// What the phone saves from Apple Weather must read back exactly like a server answer.
    func testPayloadDecodesLikeAServerAnswer() throws {
        let start = Date(timeIntervalSince1970: 1_760_000_000)
        let hours = (0..<3).map { i in
            DeviceWeather.Hour(t: start.addingTimeInterval(Double(i) * 3600), p: 1013.2 + Double(i), c: 0.4,
                               ws: 12.5, wd: i == 1 ? nil : 270, ta: 8.25)
        }
        let data = try XCTUnwrap(DeviceWeather.payload(gh: "u3367", fetchedAt: start, hours: hours))
        let (decoded, fetchedAt) = try XCTUnwrap(ForecastService.decode(data))
        XCTAssertEqual(fetchedAt, start)
        XCTAssertEqual(decoded.count, 3)
        XCTAssertEqual(decoded[0], HourConditions(time: start, pressureHPa: 1013.2, cloudCover: 0.4,
                                                  windSpeedKmh: 12.5, windFromDeg: 270, airTempC: 8.25))
        XCTAssertNil(decoded[1].windFromDeg)
        XCTAssertEqual(decoded[2].time, start.addingTimeInterval(7200))
    }

    /// A value Apple might send as NaN must not reach JSONSerialization, which would crash.
    func testPayloadDropsHoursWithNonFiniteValues() throws {
        let t = Date(timeIntervalSince1970: 1_760_000_000)
        let good = DeviceWeather.Hour(t: t, p: 1010, c: 0.5, ws: 10, wd: .nan, ta: 5)
        let bad = DeviceWeather.Hour(t: t.addingTimeInterval(3600), p: 1010, c: .nan, ws: 10, wd: 90, ta: 5)
        let data = try XCTUnwrap(DeviceWeather.payload(gh: "u3367", fetchedAt: t, hours: [good, bad]))
        let (decoded, _) = try XCTUnwrap(ForecastService.decode(data))
        XCTAssertEqual(decoded.count, 1)
        XCTAssertNil(decoded[0].windFromDeg)
        XCTAssertNil(DeviceWeather.payload(gh: "u3367", fetchedAt: t, hours: [bad]))
    }
}
