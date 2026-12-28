import BiteCore
import MapKit
import XCTest
@testable import BiteWindow

final class WaterMapTests: XCTestCase {
    func testLongitudesWrap() {
        XCTAssertEqual(181.0.wrappedLongitude, -179, accuracy: 1e-9)
        XCTAssertEqual((-181.0).wrappedLongitude, 179, accuracy: 1e-9)
        XCTAssertEqual(540.0.wrappedLongitude, -180, accuracy: 1e-9)
        XCTAssertEqual(27.9.wrappedLongitude, 27.9)
    }

    /// The sea reads as sea on both sides of the 180° meridian, however the longitude is written.
    func testWaterAcrossTheDateLine() {
        var reader = WaterTiles.Reader(.coarse)
        for longitude in [179.5, 180.5, -179.5, -180.5] {
            XCTAssertEqual(reader.kind(latitude: -20, longitude: longitude), .salt, "\(longitude)")
        }
    }

    /// Off Louisiana the fine tiles have gaps: the coarse ones answer there.
    func testCoarseTilesFillGaps() {
        var fine = WaterTiles.Reader(.fine), coarse = WaterTiles.Reader(.coarse)
        XCTAssertEqual(coarse.kind(latitude: 29.05, longitude: -90.5), .salt)
        XCTAssertEqual(fine.kind(latitude: 29.05, longitude: -90.5), .salt)
    }

    func testATapOnWaterKeepsItsExactPlace() throws {
        let found = try XCTUnwrap(WaterTiles.nearestWater(latitude: -0.6123, longitude: 33.0456, kilometers: 1))
        XCTAssertEqual(found.latitude, -0.6123)
        XCTAssertEqual(found.longitude, 33.0456)
        XCTAssertEqual(found.kind, .fresh)
    }

    func testTheFieldKnowsNothingFarOutsideItsGrid() {
        // Two columns either side of the 180° meridian.
        let field = ScoreField(south: -20, west: 179, step: 1, rows: 2, columns: 3, salt: [40, 50, 60, 40, 50, 60], fresh: [])
        XCTAssertEqual(try XCTUnwrap(field.value(latitude: -19.5, longitude: 180, isSalt: true)), 50, accuracy: 0.01)
        XCTAssertEqual(try XCTUnwrap(field.value(latitude: -19.5, longitude: -179.5, isSalt: true)), 55, accuracy: 0.01)
        XCTAssertNil(field.value(latitude: -19.5, longitude: 10, isSalt: true))
        XCTAssertNil(field.value(latitude: 40, longitude: 180, isSalt: true))
    }

    /// The map saves every area looked at: old ones go at the next start; tide stations and the
    /// app's own store, in the same folder, stay.
    func testExpiredForecastsAreRemoved() throws {
        let files = FileManager.default
        let dir = files.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try files.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? files.removeItem(at: dir) }
        func add(_ name: String, days: Double) throws {
            let url = dir.appendingPathComponent(name)
            try Data("{}".utf8).write(to: url)
            try files.setAttributes([.modificationDate: Date().addingTimeInterval(-days * 86_400)], ofItemAtPath: url.path)
        }
        for name in ["forecast-aaaaa.json", "water-salt-aaaaa.json", "water-fresh-aaaaa.json"] { try add(name, days: 15) }
        for name in ["tide-aaaaa.json", "default.store", "water.store"] { try add(name, days: 90) }
        try add("forecast-bbbbb.json", days: 9)
        ForecastService.removeExpired(in: dir)
        XCTAssertEqual(try files.contentsOfDirectory(atPath: dir.path).sorted(), ["default.store", "forecast-bbbbb.json", "tide-aaaaa.json", "water.store"])
    }

    /// Every sea in the ranges file has a translated name.
    func testEverySeaHasAName() throws {
        let german = try XCTUnwrap(Bundle.main.path(forResource: "de", ofType: "lproj").flatMap(Bundle.init(path:)))
        for sea in ["Baltic Sea", "Black Sea", "Caspian Sea", "Mediterranean Sea", "Persian Gulf", "Red Sea", "Sea of Marmara", "Western Baltic"] {
            XCTAssertNotEqual(german.localizedString(forKey: sea, value: sea, table: nil), sea)
        }
    }

    /// With no signal and no area forecast a pin shows the forecast saved for the spot itself.
    @MainActor
    func testASpotIsScoredFromItsOwnSavedForecast() async throws {
        let latitude = -47.31, longitude = -9.77 // Nobody's spot: the South Atlantic.
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let gh = Geohash.encode(latitude: latitude, longitude: longitude, precision: 5)
        let file = dir.appendingPathComponent("forecast-\(gh).json")
        defer { try? FileManager.default.removeItem(at: file) }
        let spot = SpotContext(latitude: latitude, longitude: longitude, water: .inshoreSalt, species: .general, waterTempC: 12)
        let model = WaterMapModel()

        await model.readSpots([spot])
        XCTAssertNil(model.index(of: spot))

        let start = (Date().timeIntervalSince1970 / 3600).rounded(.down) * 3600
        func save(wind: Double) throws {
            let hours = (-60...60).map { i in
                "{\"t\":\"\(ISO8601DateFormatter().string(from: Date(timeIntervalSince1970: start + Double(i) * 3600)))\",\"p\":1013,\"c\":0.5,\"ws\":\(wind),\"wd\":200,\"ta\":12}"
            }
            try Data("{\"gh\":\"\(gh)\",\"hours\":[\(hours.joined(separator: ","))]}".utf8).write(to: file)
        }
        try save(wind: 12)
        await model.readSpots([spot])
        let calm = try XCTUnwrap(model.index(of: spot))
        try save(wind: 90)
        await model.readSpots([spot])
        XCTAssertLessThan(try XCTUnwrap(model.index(of: spot)), calm)
        XCTAssertEqual(model.spotReads, 3)
    }

    func testAFreshAreaForecastBeatsAnOldSavedOne() {
        let now = Date(), old = now.addingTimeInterval(-86400)
        func area(own: Bool = true, _ fetched: Date?, area: Bool = true, live: Date?) -> Bool {
            WaterMapModel.isAreaBetter(ownCovers: own, ownFetchedAt: fetched, areaCovers: area, areaFetchedAt: live)
        }
        XCTAssertTrue(area(old, live: now))
        XCTAssertFalse(area(now.addingTimeInterval(-3600), live: now))
        XCTAssertFalse(area(old, live: nil), "the area's forecast is a saved one too")
        XCTAssertTrue(area(own: false, now, live: nil), "only the area knows this hour")
        XCTAssertFalse(area(own: false, old, area: false, live: now))
    }

    /// Off the coast the clock is the coast's, daylight saving included; the open ocean has its own.
    func testWaterHasTheClockOfItsCoast() {
        XCTAssertEqual(TzLookup.waterZone(latitude: 55.1, longitude: 17.5)?.identifier, "Europe/Warsaw")
        XCTAssertEqual(TzLookup.waterZone(latitude: 28.5, longitude: -80.2)?.identifier, "America/New_York")
        XCTAssertEqual(TzLookup.waterZone(latitude: -40, longitude: -20)?.secondsFromGMT(), -3600)
    }

    func testNoSuchPlaceIsNotNoConnection() {
        XCTAssertFalse(PlaceSearchCompleter.isConnectionError(MKError(.placemarkNotFound)))
        XCTAssertTrue(PlaceSearchCompleter.isConnectionError(MKError(.serverFailure)))
        XCTAssertTrue(PlaceSearchCompleter.isConnectionError(URLError(.notConnectedToInternet)))
    }

    /// While a water in another time zone is open, the days and hours are the water's.
    @MainActor
    func testAnOpenWaterShowsItsOwnClock() {
        let model = WaterMapModel()
        let area = model.timeZone
        model.pick(latitude: -13.75, longitude: -171.9, isSalt: true)
        XCTAssertEqual(model.timeZone.identifier, "Pacific/Apia")
        XCTAssertGreaterThanOrEqual(model.time, model.today)
        model.selection = nil
        XCTAssertEqual(model.timeZone, area)
        XCTAssertGreaterThanOrEqual(model.time, model.today)
    }

    func testAMapForecastStaysGoodForThreeHours() {
        func isFresh(_ source: Forecast.Source, fetched: Double, loaded: Double) -> Bool {
            WaterMapModel.Cell(latitude: 0, longitude: 0, hours: [], source: source, fetchedAt: Date().addingTimeInterval(-fetched), loadedAt: Date().addingTimeInterval(-loaded)).isFresh
        }
        XCTAssertTrue(isFresh(.live, fetched: 2 * 3600, loaded: 2 * 3600))
        XCTAssertFalse(isFresh(.live, fetched: 4 * 3600, loaded: 3600))
        XCTAssertTrue(isFresh(.live, fetched: 4 * 3600, loaded: 60), "just asked for")
        XCTAssertFalse(isFresh(.cached, fetched: 0, loaded: 90))
    }
}
