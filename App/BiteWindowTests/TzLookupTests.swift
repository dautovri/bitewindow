import XCTest
@testable import BiteWindow

final class TzLookupTests: XCTestCase {
    func testMatchesThePackagesOwnTestFile() throws {
        let lookup = try XCTUnwrap(TzLookup.bundled)
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "tzlookup-vectors", withExtension: "txt"))
        let lines = try String(contentsOf: url, encoding: .utf8).split(whereSeparator: \.isNewline)
        XCTAssertGreaterThan(lines.count, 1000)
        for line in lines {
            let parts = line.split(separator: " ")
            let latitude = try XCTUnwrap(Double(parts[0])), longitude = try XCTUnwrap(Double(parts[1]))
            XCTAssertEqual(lookup.identifier(latitude: latitude, longitude: longitude), String(parts[2]), String(line))
        }
        XCTAssertNil(lookup.identifier(latitude: 91, longitude: 0))
    }

    func testASpotHasItsZoneWithoutTheGeocoder() {
        XCTAssertEqual(TzLookup.zone(latitude: -13.83, longitude: -171.76)?.identifier, "Pacific/Apia")
        XCTAssertEqual(TzLookup.zone(latitude: 40.42, longitude: -3.70)?.identifier, "Europe/Madrid")
    }
}
