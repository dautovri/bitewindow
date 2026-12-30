import BiteCore
import StoreKit
import SwiftData
import XCTest
@testable import BiteWindow

/// The shared day calculation and the versioned store.
final class StructureTests: XCTestCase {
    private var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Berlin")!
        return calendar
    }

    private let context = SpotContext(latitude: 52.5, longitude: 13.4, water: .warmFreshwater, species: .largemouthBass,
                                      bankBearingDeg: nil, waterTempC: 18)

    func testSpotsOfferTheFishOfTheirPlace() {
        let varna = Spot(name: "Varna", latitude: 43.2, longitude: 28.0)
        varna.water = .inshoreSalt
        varna.species = .bluefish
        XCTAssertEqual(varna.speciesChoices.first, .general)
        XCTAssertTrue(varna.speciesChoices.contains(.flounder))
        for fish in [Species.atlanticCod, .saithe, .atlanticSalmon] { XCTAssertFalse(varna.speciesChoices.contains(fish)) }
        // A spot saved earlier keeps its fish, and a new one never starts with a fish not found there.
        varna.species = .atlanticCod
        XCTAssertTrue(varna.speciesChoices.contains(.atlanticCod))
        for code in ["BG", "US", "DE", "AU"] {
            let fish = Species.defaultSpecies(forRegion: code, water: .inshoreSalt, latitude: 43.2, longitude: 28.0)
            XCTAssertTrue(fish == .general || fish.lives(in: .inshoreSalt, latitude: 43.2, longitude: 28.0), code)
        }
    }

    func testDaysStartTodayAndKeepTodaysWindowAhead() {
        let now = calendar.date(from: DateComponents(year: 2026, month: 6, day: 10, hour: 14))!
        let hours = ForecastService.sampleHours(now: now)
        let days = DayOutlooks.days(context: context, hours: hours, calendar: calendar, days: 3, now: now)
        XCTAssertEqual(days.count, 3)
        XCTAssertEqual(days[0].date, calendar.startOfDay(for: now))
        for (offset, day) in days.enumerated() {
            XCTAssertEqual(day.date, calendar.date(byAdding: .day, value: offset, to: calendar.startOfDay(for: now)))
            XCTAssertFalse(day.points.isEmpty)
            XCTAssertTrue(day.points.allSatisfy { calendar.startOfDay(for: $0.time) == day.date })
        }
        if let window = days[0].window {
            XCTAssertGreaterThanOrEqual(window.start, now.addingTimeInterval(-900))
        }
    }

    func testPlannerOutlooksMatchTheScreens() {
        let now = calendar.date(from: DateComponents(year: 2026, month: 6, day: 10, hour: 9))!
        let hours = ForecastService.sampleHours(now: now)
        let days = DayOutlooks.days(context: context, hours: hours, calendar: calendar, days: 5, now: now)
        let outlooks = DayOutlooks.compute(context: context, hours: hours, calendar: calendar, days: 5, now: now)
        XCTAssertEqual(outlooks.map(\.date), days.map(\.date))
        XCTAssertEqual(outlooks.map(\.index), days.map { $0.window?.meanIndex })
    }

    @MainActor
    func testVersionedSchemaOpens() throws {
        let schema = Schema(versionedSchema: BiteSchemaV1.self)
        let container = try ModelContainer(for: schema, migrationPlan: BiteMigrationPlan.self,
                                           configurations: ModelConfiguration(schema: schema, isStoredInMemoryOnly: true))
        let spot = Spot(name: "Test", latitude: 52.5, longitude: 13.4)
        container.mainContext.insert(spot)
        container.mainContext.insert(Trip(spot: spot))
        try container.mainContext.save()
        XCTAssertEqual(try container.mainContext.fetchCount(FetchDescriptor<Trip>()), 1)
    }

    // MARK: "How did it go?" notifications

    private func alertPlan(id: UUID = UUID(), busy: Set<UUID> = [], pending: Set<String> = [], hoursAfterMidnight: Double) -> (UUID, [BiteAlerts.Alert]) {
        let midnight = calendar.date(from: DateComponents(year: 2026, month: 6, day: 10))!
        let now = midnight.addingTimeInterval(hoursAfterMidnight * 3600)
        let input = SpotSummaryInput(id: id, name: "Test", context: context, timeZone: calendar.timeZone,
                                     hours: ForecastService.sampleHours(now: now))
        let days = [id: DayOutlooks.compute(context: context, hours: input.hours, calendar: calendar, days: 2, now: now)]
        return (id, BiteAlerts.plan(inputs: [input], days: days, threshold: 0, now: now, busySpots: busy, keptAfterIDs: pending))
    }

    func testAlertedWindowsGetAnAfterNotification() {
        let (id, plan) = alertPlan(hoursAfterMidnight: 0.5)
        let soon = plan.filter { $0.id.hasPrefix("soon.") }
        let after = plan.filter { $0.id.hasPrefix("after.") }
        XCTAssertFalse(after.isEmpty)
        XCTAssertEqual(after.count, soon.count)
        for alert in after {
            let window = try! XCTUnwrap(alert.window)
            XCTAssertEqual(window.spotID, id)
            XCTAssertEqual(alert.fireDate, window.end.addingTimeInterval(900))
        }
    }

    func testNoAfterNotificationForASpotWithARunningTrip() {
        let id = UUID()
        let midnight = calendar.date(from: DateComponents(year: 2026, month: 6, day: 10))!
        let now = midnight.addingTimeInterval(1800)
        let input = SpotSummaryInput(id: id, name: "Test", context: context, timeZone: calendar.timeZone,
                                     hours: ForecastService.sampleHours(now: now))
        let days = [id: DayOutlooks.compute(context: context, hours: input.hours, calendar: calendar, days: 2, now: now)]
        let plan = BiteAlerts.plan(inputs: [input], days: days, threshold: 0, now: now, busySpots: [id])
        XCTAssertTrue(plan.allSatisfy { $0.window == nil })
    }

    func testKeptAfterNotificationsAreNotPlannedTwice() {
        let (id, first) = alertPlan(hoursAfterMidnight: 0.5)
        let ids = Set(first.filter { $0.window != nil }.map(\.id))
        XCTAssertFalse(ids.isEmpty)
        let (_, again) = alertPlan(id: id, pending: ids, hoursAfterMidnight: 0.5)
        XCTAssertTrue(again.allSatisfy { $0.window == nil })
        XCTAssertEqual(again.count, first.count - ids.count)
    }

    /// Opening the app just before an alert is due must not cancel it.
    func testAlertsDueWithinFiveMinutesAreKept() {
        let spot = UUID()
        let now = Date(timeIntervalSince1970: 2_000_000_000)
        func info(firesIn seconds: TimeInterval, spot id: UUID = spot) -> [AnyHashable: Any] {
            ["spotID": id.uuidString, "fire": now.timeIntervalSince1970 + seconds]
        }
        func keeps(_ id: String, _ info: [AnyHashable: Any]) -> Bool {
            BiteAlerts.keeps(id, info: info, now: now, spots: [spot], busySpots: [])
        }
        XCTAssertTrue(keeps("soon.x", info(firesIn: 120)))
        XCTAssertTrue(keeps("eve.x", info(firesIn: 300)))
        // Later ones are laid out again, and alerts of a deleted spot go.
        XCTAssertFalse(keeps("soon.x", info(firesIn: 301)))
        XCTAssertFalse(keeps("soon.x", info(firesIn: 120, spot: UUID())))
        // Alerts scheduled by an older version carry no time.
        XCTAssertFalse(keeps("soon.x", [:]))
    }

    /// An alert is either kept or laid out again as its time comes near, never both and never neither.
    func testKeptAndPlannedAlertsMeetAtFiveMinutes() throws {
        let id = UUID()
        let morning = calendar.date(from: DateComponents(year: 2026, month: 6, day: 10))!.addingTimeInterval(1800)
        // One forecast throughout: the sample weather moves with the hour it is made for.
        let input = SpotSummaryInput(id: id, name: "Test", context: context, timeZone: calendar.timeZone,
                                     hours: ForecastService.sampleHours(now: morning))
        func plan(_ now: Date) -> [BiteAlerts.Alert] {
            let days = [id: DayOutlooks.compute(context: context, hours: input.hours, calendar: calendar, days: 2, now: now)]
            return BiteAlerts.plan(inputs: [input], days: days, threshold: 0, now: now)
        }
        let soon = try XCTUnwrap(plan(morning).first { $0.id.hasPrefix("soon.") })
        for minutesBefore in [1.0, 4, 5, 6, 30] {
            let now = soon.fireDate.addingTimeInterval(-minutesBefore * 60)
            let kept = BiteAlerts.keeps(soon.id, info: ["spotID": id.uuidString, "fire": soon.fireDate.timeIntervalSince1970],
                                        now: now, spots: [id], busySpots: [])
            let planned = plan(now).contains { $0.id == soon.id }
            XCTAssertNotEqual(kept, planned, "\(minutesBefore) minutes before")
        }
    }

    func testFishCountReadsOtherDigits() {
        XCTAssertEqual(NotificationHandler.fishCount(in: "about 7"), 7)
        XCTAssertEqual(NotificationHandler.fishCount(in: "\u{0661}\u{0662}"), 12)
        XCTAssertEqual(NotificationHandler.fishCount(in: "many"), 2)
        XCTAssertEqual(NotificationHandler.fishCount(in: "9999"), 500)
    }

    // MARK: Days where the clocks change at midnight

    func testDaysAfterASkippedMidnightKeepTheirForecast() throws {
        // The clocks go from 00:00 to 01:00: Chile on 6 September 2026, Egypt on 24 April 2026.
        for (zone, month, dayOfMonth) in [("America/Santiago", 9, 6), ("Africa/Cairo", 4, 24)] {
            var calendar = Calendar(identifier: .gregorian)
            calendar.timeZone = try XCTUnwrap(TimeZone(identifier: zone))
            let now = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: month, day: dayOfMonth, hour: 12)))
            XCTAssertEqual(calendar.component(.hour, from: calendar.startOfDay(for: now)), 1, "\(zone) skips midnight that day")
            let days = DayOutlooks.days(context: context, hours: ForecastService.sampleHours(now: now), calendar: calendar, days: 4, now: now)
            XCTAssertEqual(days.count, 4)
            for day in days {
                XCTAssertEqual(day.date, calendar.startOfDay(for: day.date), zone)
                XCTAssertFalse(day.points.isEmpty, "\(zone) \(day.date)")
            }
            XCTAssertEqual(days[1].points.count, 96, "a whole day of quarter hours")
        }
    }

    // MARK: Night

    func testNightsAtHighLatitudesAndInPolarDayAndNight() throws {
        func day(_ month: Int, _ day: Int, _ zone: String) throws -> (Date, Date) {
            var calendar = Calendar(identifier: .gregorian)
            calendar.timeZone = try XCTUnwrap(TimeZone(identifier: zone))
            let start = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: month, day: day)))
            return (start, start.addingTimeInterval(86_400))
        }
        func darkHours(_ span: (Date, Date), _ latitude: Double, _ longitude: Double) -> Double {
            Daylight.nights(from: span.0, to: span.1, latitude: latitude, longitude: longitude)
                .reduce(0) { $0 + $1.upperBound.timeIntervalSince($1.lowerBound) } / 3600
        }
        // Reykjavik at midsummer: the sun sets just after midnight and rises about three hours later.
        let iceland = try day(6, 21, "Atlantic/Reykjavik")
        XCTAssertEqual(darkHours(iceland, 64.15, -21.94), 3, accuracy: 0.7)
        let noon = iceland.0.addingTimeInterval(12 * 3600)
        XCTAssertFalse(Daylight.nights(from: iceland.0, to: iceland.1, latitude: 64.15, longitude: -21.94).contains { $0.contains(noon) })
        // Tromsø: no night in June, no day in December.
        XCTAssertEqual(darkHours(try day(6, 21, "Europe/Oslo"), 69.65, 18.96), 0)
        XCTAssertEqual(darkHours(try day(12, 21, "Europe/Oslo"), 69.65, 18.96), 24, accuracy: 0.01)
        // Berlin at midsummer: about seven hours, before sunrise and after sunset.
        XCTAssertEqual(darkHours(try day(6, 21, "Europe/Berlin"), 52.52, 13.4), 7.2, accuracy: 0.3)
    }

    // MARK: Typed sizes

    func testAnUntouchedSizeFieldKeepsTheStoredValue() {
        let pounds = Measurement(value: 1.25, unit: UnitMass.pounds).converted(to: .kilograms).value
        for (kg, unit) in [(pounds, UnitMass.pounds), (0.04, .kilograms), (0.004, .kilograms), (2.3456, .kilograms)] {
            let text = CatchUnits.field(kg, base: UnitMass.kilograms, shown: unit, decimals: 2)
            XCTAssertEqual(CatchUnits.edited(text, stored: kg, from: unit, to: UnitMass.kilograms, decimals: 2, range: 0.005...1000), kg)
        }
        XCTAssertEqual(TypedNumber.value(CatchUnits.field(pounds, base: UnitMass.kilograms, shown: UnitMass.pounds, decimals: 2)) ?? 0, 1.25, accuracy: 1e-9)
        // Changed, cleared and impossible texts.
        func edited(_ text: String) -> Double? {
            CatchUnits.edited(text, stored: 2, from: UnitMass.kilograms, to: UnitMass.kilograms, decimals: 2, range: 0.005...1000)
        }
        XCTAssertEqual(edited("3,5"), 3.5)
        XCTAssertNil(edited(""))
        XCTAssertNil(edited("5000"))
    }

    func testNumbersInOtherDigits() {
        XCTAssertEqual(TypedNumber.value("62.5"), 62.5)
        XCTAssertEqual(TypedNumber.value(" 62,5 "), 62.5)
        XCTAssertEqual(TypedNumber.value("68."), 68)
        XCTAssertEqual(TypedNumber.value("\u{0666}\u{0662}\u{066B}\u{0665}"), 62.5)   // Arabic
        XCTAssertEqual(TypedNumber.value("\u{06F6}\u{06F2}"), 62)                        // Persian
        XCTAssertEqual(TypedNumber.value("\u{096C}\u{0968}.\u{096B}"), 62.5)             // Devanagari
        XCTAssertEqual(TypedNumber.value("\u{200E}\u{2212}1"), -1)
        for text in ["", "abc", "1.2.3", "nan", "inf", "\u{00BD}"] { XCTAssertNil(TypedNumber.value(text), text) }
        // What the app itself writes into the field reads back, in every region's digits.
        for locale in ["ar_EG", "fa_IR", "mr_IN", "sv_SE", "de_DE", "en_US"] {
            let text = 1234.5.formatted(.number.precision(.fractionLength(0...1)).grouping(.never).locale(Locale(identifier: locale)))
            XCTAssertEqual(TypedNumber.value(text), 1234.5, "\(locale): \(text)")
        }
    }

    // MARK: The store on disk

    private func temporaryStore() throws -> ModelConfiguration {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: folder) }
        return ModelConfiguration(schema: Schema(versionedSchema: BiteSchemaV1.self), url: folder.appendingPathComponent("test.store"))
    }

    private func files(_ configuration: ModelConfiguration) throws -> [String] {
        try FileManager.default.contentsOfDirectory(atPath: configuration.url.deletingLastPathComponent().path)
    }

    @MainActor
    func testADamagedStoreIsMovedAsideAndAFreshOneOpened() throws {
        let configuration = try temporaryStore()
        try Data(repeating: 0x5A, count: 8192).write(to: configuration.url)
        XCTAssertTrue(OfflineStore.isDamaged(configuration.url))
        let container = try XCTUnwrap(OfflineStore.open(configuration))
        XCTAssertEqual(try container.mainContext.fetchCount(FetchDescriptor<Spot>()), 0)
        XCTAssertTrue(try files(configuration).contains { $0.hasPrefix("test.store.unreadable-") })
    }

    @MainActor
    func testAStoreThatCannotBeReadNowIsLeftAlone() throws {
        let configuration = try temporaryStore()
        do {
            let container = try XCTUnwrap(OfflineStore.open(configuration))
            container.mainContext.insert(Spot(name: "Kept", latitude: 52.5, longitude: 13.4))
            try container.mainContext.save()
        }
        XCTAssertFalse(OfflineStore.isDamaged(configuration.url))
        // No access for a while, as before the first unlock.
        let all = try files(configuration)
        let folder = configuration.url.deletingLastPathComponent()
        func setAccess(_ mode: Int) throws {
            for name in all { try FileManager.default.setAttributes([.posixPermissions: mode], ofItemAtPath: folder.appendingPathComponent(name).path) }
        }
        try setAccess(0)
        XCTAssertFalse(OfflineStore.isDamaged(configuration.url))
        XCTAssertNil(OfflineStore.open(configuration))
        XCTAssertFalse(try files(configuration).contains { $0.contains("unreadable") })
        try setAccess(0o600)
        let again = try XCTUnwrap(OfflineStore.open(configuration))
        XCTAssertEqual(try again.mainContext.fetch(FetchDescriptor<Spot>()).map(\.name), ["Kept"])
    }

    // MARK: Deleted while a download runs

    @MainActor
    func testDeletedModelsAreGone() throws {
        let container = try XCTUnwrap(OfflineStore.open(try temporaryStore()))
        let context = container.mainContext
        let spot = Spot(name: "Test", latitude: 52.5, longitude: 13.4)
        XCTAssertTrue(spot.isGone, "not in a store yet")
        context.insert(spot)
        XCTAssertFalse(spot.isGone)
        try context.save()
        XCTAssertFalse(spot.isGone)
        context.delete(spot)
        XCTAssertTrue(spot.isGone)
        try context.save()
        XCTAssertTrue(spot.isGone)
    }

    /// An accidental trip: ended, then deleted while its forecast is still on the way.
    @MainActor
    func testATripDeletedWhileItsForecastLoadsIsLeftAlone() async throws {
        let container = try XCTUnwrap(OfflineStore.open(try temporaryStore()))
        let context = container.mainContext
        let trip = Trip(spot: nil)
        trip.startedAt = Date().addingTimeInterval(-600)
        context.insert(trip)
        try context.save()
        let filing = TripRecorder.end(trip, keepsForecastRecords: false)
        context.delete(trip)
        try context.save()
        await filing.value
        XCTAssertEqual(try context.fetchCount(FetchDescriptor<Trip>()), 0)
    }

    // MARK: Taking a fish back

    @MainActor
    func testTakingBackANotedFishTakesItsNotes() throws {
        let container = try XCTUnwrap(OfflineStore.open(try temporaryStore()))
        let trip = Trip(spot: nil)
        container.mainContext.insert(trip)
        let start = Date()
        trip.logCatch(at: start)
        trip.logCatch(at: start.addingTimeInterval(60))
        trip.saveCatchDetail(CatchDetail(time: start.addingTimeInterval(120), bait: "Spinner"))
        try container.mainContext.save()
        XCTAssertEqual(trip.catchCount, 3)
        trip.removeLastCatch()
        XCTAssertEqual(trip.catchCount, 2)
        XCTAssertTrue(trip.catchDetails.isEmpty)
        // A plain fish taken back leaves the notes of an earlier one.
        trip.saveCatchDetail(CatchDetail(time: start.addingTimeInterval(180), bait: "Fly"))
        trip.logCatch(at: start.addingTimeInterval(240))
        XCTAssertFalse(trip.takingBackLosesDetails)
        trip.removeLastCatch()
        XCTAssertEqual(trip.catchDetails.map(\.bait), ["Fly"])
        XCTAssertTrue(trip.takingBackLosesDetails, "the fish with notes is the last one now")
    }

    // MARK: Houby card

    func testHoubyCardOnlyOnAGoodWindowFromTheTwentiethLaunch() {
        // Not while the app is still new to them.
        XCTAssertFalse(CrossPromo.offersOnSpot(windowIndex: 80, launches: 1, didOnboard: true, done: false))
        XCTAssertFalse(CrossPromo.offersOnSpot(windowIndex: 80, launches: 19, didOnboard: true, done: false))
        XCTAssertTrue(CrossPromo.offersOnSpot(windowIndex: 80, launches: 20, didOnboard: true, done: false))
        XCTAssertTrue(CrossPromo.offersOnSpot(windowIndex: BiteAlerts.defaultThreshold, launches: 40, didOnboard: true, done: false))
        // Only on a good window.
        XCTAssertFalse(CrossPromo.offersOnSpot(windowIndex: 64, launches: 40, didOnboard: true, done: false))
        XCTAssertFalse(CrossPromo.offersOnSpot(windowIndex: nil, launches: 40, didOnboard: true, done: false))
        // Never before the welcome screen is answered, never again once dismissed or tapped.
        XCTAssertFalse(CrossPromo.offersOnSpot(windowIndex: 80, launches: 40, didOnboard: false, done: false))
        XCTAssertFalse(CrossPromo.offersOnSpot(windowIndex: 80, launches: 40, didOnboard: true, done: true))
    }

    func testLaunchesAreCounted() throws {
        let defaults = try XCTUnwrap(UserDefaults(suiteName: "launch-count-test"))
        defaults.removePersistentDomain(forName: "launch-count-test")
        CrossPromo.recordLaunch(in: defaults)
        CrossPromo.recordLaunch(in: defaults)
        XCTAssertEqual(defaults.integer(forKey: CrossPromo.launchCountKey), 2)
        defaults.removePersistentDomain(forName: "launch-count-test")
    }

    func testHoubyOverlayCarriesTheTokens() throws {
        #if targetEnvironment(macCatalyst)
        XCTAssertEqual(CrossPromo.storeURL.absoluteString, "https://apps.apple.com/app/id6829188074?pt=127464313&ct=app-bitecurve&mt=8")
        #else
        let configuration = try XCTUnwrap(CrossPromo.overlayConfiguration as? SKOverlay.AppConfiguration)
        XCTAssertEqual(configuration.appIdentifier, "6829188074")
        XCTAssertEqual(configuration.campaignToken, "app-bitecurve")
        XCTAssertEqual(configuration.providerToken, "127464313")
        #endif
    }
}
