import CoreLocation
import XCTest

/// The catch log by tapping, as an angler would: add a fish with details on a running trip,
/// edit and remove the details of a finished trip's fish, pick a photo from the library.
final class CatchLogUITests: XCTestCase {
    private var app: XCUIApplication!

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
        // Debug-only switches: sample spots and trips (two noted fish per trip), Journal tab.
        app.launchArguments += ["-BCFreshStore", "YES", "-BCSeedSpots", "YES", "-BCSkipWelcome", "YES", "-BCPro", "YES",
                                "-BCTab", "2", "-AppleLanguages", "(en)", "-AppleLocale", "en_GB"]
        app.launch()
    }

    /// A running trip: the photo tile logs a new fish with its details and counts it.
    func testRunningTripAddsCountedFish() {
        let start = app.buttons["Start trip"]
        XCTAssertTrue(start.waitForExistence(timeout: 30))
        start.tap()
        let noSpot = app.buttons["No spot"]
        if noSpot.waitForExistence(timeout: 5) { noSpot.tap() }

        let add = app.buttons["Fish with photo"]
        XCTAssertTrue(add.waitForExistence(timeout: 10))
        add.tap()
        XCTAssertTrue(app.navigationBars["New catch"].waitForExistence(timeout: 10))
        let length = app.textFields["Length"]
        XCTAssertTrue(length.waitForExistence(timeout: 5))
        length.tap()
        length.typeText("55")
        attach("new catch filled")
        app.buttons["Save"].tap()

        XCTAssertFalse(app.navigationBars["New catch"].waitForExistence(timeout: 3))
        // Counted with the trip: the end button no longer says "no fish".
        XCTAssertTrue(app.buttons["End trip"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS '55 cm'")).firstMatch.waitForExistence(timeout: 5))
        attach("running trip with catch")
    }

    /// "Add where I am" asks for location once, saves the place with the fish, and the map
    /// shows the catch as its own pin. The test sets the simulator near Lake Minnetonka.
    func testCatchPlaceIsSavedAndPinned() {
        // A new simulator has no position at all.
        XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: 44.93, longitude: -93.57))
        let start = app.buttons["Start trip"]
        XCTAssertTrue(start.waitForExistence(timeout: 30))
        start.tap()
        let spot = app.buttons["Lake Minnetonka"]
        if spot.waitForExistence(timeout: 5) { spot.tap() }

        let add = app.buttons["Fish with photo"]
        XCTAssertTrue(add.waitForExistence(timeout: 10))
        add.tap()
        XCTAssertTrue(app.navigationBars["New catch"].waitForExistence(timeout: 10))
        let place = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'from the spot' OR label == 'At the spot'")).firstMatch
        // Once location was allowed, a fish on a running trip gets its place without a tap.
        if !place.waitForExistence(timeout: 20) {
            let addPlace = app.buttons["addCatchPlace"]
            if !addPlace.exists { app.swipeUp() }
            XCTAssertTrue(addPlace.waitForExistence(timeout: 5))
            addPlace.tap()
            let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow While Using App"]
            if allow.waitForExistence(timeout: 5) { allow.tap() }
        }
        XCTAssertTrue(place.waitForExistence(timeout: 15))
        attach("catch place added")
        app.buttons["Save"].tap()
        XCTAssertFalse(app.navigationBars["New catch"].waitForExistence(timeout: 3))

        app.tabBars.buttons["Map"].tap()
        // The map opens where it was left: go to the phone's position (allowed above).
        let me = app.buttons["My location"]
        XCTAssertTrue(me.waitForExistence(timeout: 15))
        me.tap()
        let pin = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Catch'")).firstMatch
        XCTAssertTrue(pin.waitForExistence(timeout: 20))
        attach("catch pin on map")
    }

    /// A finished trip's fish: edit, then remove the details; the fish stays counted.
    func testFinishedTripEditAndRemove() {
        let tile = app.buttons.matching(NSPredicate(format: "label CONTAINS ' cm'")).firstMatch
        XCTAssertTrue(tile.waitForExistence(timeout: 30))
        tile.tap()
        XCTAssertTrue(app.navigationBars["Catch"].waitForExistence(timeout: 10))

        let length = app.textFields["Length"]
        // Cursor at the end, then delete what is there: a long-press menu lands wherever the tap did.
        length.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        let current = (length.value as? String) ?? ""
        length.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count + 2))
        length.typeText("77")
        app.buttons["Save"].tap()
        let edited = app.buttons.matching(NSPredicate(format: "label CONTAINS '77 cm'")).firstMatch
        XCTAssertTrue(edited.waitForExistence(timeout: 5))
        attach("edited")

        let countsBefore = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'fish'")).count
        edited.tap()
        XCTAssertTrue(app.navigationBars["Catch"].waitForExistence(timeout: 10))
        app.buttons["Remove details"].firstMatch.tap()
        let confirm = app.buttons.matching(identifier: "Remove details").element(boundBy: 1)
        if confirm.waitForExistence(timeout: 5) { confirm.tap() } else { app.sheets.buttons["Remove details"].tap() }
        XCTAssertFalse(edited.waitForExistence(timeout: 3))
        XCTAssertEqual(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'fish'")).count, countsBefore)
        attach("removed")
    }

    /// The library photo picker fills the photo, and Save keeps it.
    func testPickPhotoFromLibrary() {
        let tile = app.buttons.matching(NSPredicate(format: "label CONTAINS ' cm'")).firstMatch
        XCTAssertTrue(tile.waitForExistence(timeout: 30))
        tile.tap()
        XCTAssertTrue(app.navigationBars["Catch"].waitForExistence(timeout: 10))
        app.buttons["Choose photo"].tap()
        // The system picker runs in its own process and loads the library first.
        let photo = app.images.matching(NSPredicate(format: "label BEGINSWITH 'Photo'")).firstMatch
        XCTAssertTrue(photo.waitForExistence(timeout: 40))
        sleep(3)
        photo.tap()
        let save = app.buttons["Save"]
        XCTAssertTrue(save.waitForExistence(timeout: 20))
        sleep(3)
        attach("photo picked")
        save.tap()
        XCTAssertFalse(app.navigationBars["Catch"].waitForExistence(timeout: 3))
        attach("journal after photo")
    }

    private func attach(_ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
