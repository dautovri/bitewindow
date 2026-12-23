import XCTest

/// The Forecast tab in whatever window the app gets: two columns in a wide one (an unfolded
/// iPhone Duo), one column with the spot pushed over the list in a phone-sized one (any iPhone,
/// the Duo's outer screen). XCTest cannot fold the Duo, so run these once per posture.
final class DuoLayoutUITests: XCTestCase {
    private var app: XCUIApplication!

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
        // Debug-only switches: an empty store filled with the three sample spots, no welcome
        // screen, Pro (so every card is drawn), the Spots tab.
        app.launchArguments += ["-BCFreshStore", "YES", "-BCSeedSpots", "YES", "-BCSkipWelcome", "YES", "-BCPro", "YES", "-BCTab", "1",
                                "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        // Back to how the device started, also after a failed assertion (which skips `defer`).
        let start = XCUIDevice.shared.orientation
        let restore: UIDeviceOrientation = start.isPortrait || start.isLandscape ? start : .portrait
        addTeardownBlock { XCUIDevice.shared.orientation = restore }
    }

    /// The window covers the whole lit screen: no black bars around a phone-sized box.
    func testWindowFillsTheScreen() {
        XCTAssertTrue(card("Lake Minnetonka").waitForExistence(timeout: 60))
        let screen = XCUIScreen.main.screenshot().image.size
        let size = app.windows.firstMatch.frame.size
        XCTContext.runActivity(named: "window \(size.width)x\(size.height), screen \(screen.width)x\(screen.height)") { _ in }
        XCTAssertEqual(size.width, screen.width, accuracy: 1)
        XCTAssertEqual(size.height, screen.height, accuracy: 1)
    }

    func testForecastLayoutFitsTheWindow() {
        let minnetonka = card("Lake Minnetonka")
        XCTAssertTrue(minnetonka.waitForExistence(timeout: 60))
        let width = app.windows.firstMatch.frame.width
        // Two columns show the first spot's forecast beside the list without a tap.
        let twoColumns = app.navigationBars["Lake Minnetonka"].waitForExistence(timeout: 15)
        XCTContext.runActivity(named: "window width \(width), two columns: \(twoColumns)") { _ in }
        // The open Duo (951 points) always gets two; a phone-sized window (at most 466) never does.
        if width >= 760 { XCTAssertTrue(twoColumns) }
        if width < 600 { XCTAssertFalse(twoColumns) }
        if twoColumns {
            let fork = card("Lake Fork")
            XCTAssertTrue(fork.waitForExistence(timeout: 30))
            fork.tap()
            XCTAssertTrue(app.navigationBars["Lake Fork"].waitForExistence(timeout: 30))
            // The list stays in view beside it.
            XCTAssertTrue(minnetonka.isHittable)
        } else {
            // One column: a card opens its forecast over the list.
            minnetonka.tap()
            XCTAssertTrue(app.navigationBars["Lake Minnetonka"].waitForExistence(timeout: 30))
            XCTAssertFalse(minnetonka.isHittable)
            goBack()
            // Hittable once the pop has finished, not while the forecast slides away over it.
            expectation(for: NSPredicate(format: "isHittable == true"), evaluatedWith: minnetonka)
            waitForExpectations(timeout: 30)
        }
    }

    /// Turning the device: a phone-sized screen keeps the app upright, as it always was; a big
    /// one (the open Duo's inner screen) turns it, so it keeps filling the screen.
    func testTurningFollowsTheScreenSize() {
        XCTAssertTrue(card("Lake Minnetonka").waitForExistence(timeout: 60))
        let window = app.windows.firstMatch
        let before = window.frame.size
        var after = before
        // Whichever way round the device starts, one of these turns the window on a big screen.
        for orientation in [UIDeviceOrientation.landscapeLeft, .portrait] {
            XCUIDevice.shared.orientation = orientation
            sleep(3)
            after = window.frame.size
            if abs(after.width - before.width) > 1 { break }
        }
        XCTContext.runActivity(named: "window before \(before), after turning \(after)") { _ in }
        if min(before.width, before.height) < 600 {
            XCTAssertEqual(after.width, before.width, accuracy: 1)
            XCTAssertEqual(after.height, before.height, accuracy: 1)
        } else {
            XCTAssertEqual(after.width, before.height, accuracy: 1)
            XCTAssertEqual(after.height, before.width, accuracy: 1)
        }
        XCTAssertTrue(card("Lake Minnetonka").exists)
    }

    /// Folding and unfolding switch between one column and two. An iPhone Pro Max on its side is
    /// a regular-width window too, so turning it does the same switch: the open spot and its
    /// chosen day must come through both ways.
    func testSwitchingColumnsKeepsTheOpenSpotAndDay() throws {
        relaunch(extra: ["-BCTurnAnyScreen", "YES"])
        let fork = card("Lake Fork")
        XCTAssertTrue(fork.waitForExistence(timeout: 60))
        try skipUnlessTurningGivesTwoColumns()

        // One column: open Lake Fork and choose its third day.
        fork.tap()
        XCTAssertTrue(app.navigationBars["Lake Fork"].waitForExistence(timeout: 30))
        let third = dayButton(2)
        XCTAssertTrue(third.waitForExistence(timeout: 30))
        let thirdLabel = third.label
        third.tap()
        waitUntil(third, "isSelected == true")
        keepScreenshot("one column, Lake Fork, third day")

        // Two columns: the list in view again, beside the same spot on the same day.
        turnAndWait(.landscapeLeft)
        waitUntil(card("Lake Minnetonka"), "isHittable == true")
        XCTAssertTrue(app.navigationBars["Lake Fork"].waitForExistence(timeout: 30))
        waitUntil(app.otherElements[thirdLabel], "isSelected == true")
        keepScreenshot("two columns, Lake Fork, third day")

        // One column again: Lake Fork pushed over the list once more, still on its third day.
        turnAndWait(.portrait)
        waitUntil(card("Lake Minnetonka"), "isHittable == false")
        XCTAssertTrue(app.navigationBars["Lake Fork"].waitForExistence(timeout: 30))
        waitUntil(app.otherElements[thirdLabel], "isSelected == true")
    }

    /// The Pro plans opened from a spot stay open through the switch between one column and two.
    func testSwitchingColumnsKeepsTheSheetOpen() throws {
        // Free: the days after tomorrow are locked and open the plans.
        relaunch(extra: ["-BCTurnAnyScreen", "YES", "-BCPro", "NO"])
        let fork = card("Lake Fork")
        XCTAssertTrue(fork.waitForExistence(timeout: 60))
        try skipUnlessTurningGivesTwoColumns()
        fork.tap()
        let locked = dayButton(4)
        XCTAssertTrue(locked.waitForExistence(timeout: 30))
        locked.tap()
        let plans = app.staticTexts["BiteCurve Pro"].firstMatch
        XCTAssertTrue(plans.waitForExistence(timeout: 30))
        // The store view loads its plans again at the new size, so wait for them.
        turnAndWait(.landscapeLeft)
        sleep(2)
        XCTAssertTrue(plans.waitForExistence(timeout: 90))
        keepScreenshot("two columns, plans still open")
        turnAndWait(.portrait)
        sleep(2)
        XCTAssertTrue(plans.waitForExistence(timeout: 90))
    }

    /// Relaunches with more switches; one named again replaces the value set up above.
    private func relaunch(extra: [String]) {
        app.terminate()
        var arguments = app.launchArguments
        for key in stride(from: 0, to: extra.count, by: 2).map({ extra[$0] }) {
            if let index = arguments.firstIndex(of: key), index + 1 < arguments.count {
                arguments.removeSubrange(index...index + 1)
            }
        }
        app.launchArguments = arguments + extra
        app.launch()
    }

    /// Turning only gives two columns on a phone whose landscape width is regular (Pro Max).
    private func skipUnlessTurningGivesTwoColumns() throws {
        // The Duo's outer screen does not turn at all.
        guard turn(.landscapeLeft) else {
            XCUIDevice.shared.orientation = .portrait
            throw XCTSkip("This screen does not turn")
        }
        let wide = app.navigationBars["Lake Minnetonka"].waitForExistence(timeout: 15)
        turnAndWait(.portrait)
        // And back to one column upright, or there is no switch to test.
        let narrowUpright = !app.navigationBars["Lake Minnetonka"].waitForExistence(timeout: 5)
        try XCTSkipUnless(wide && narrowUpright, "Turning this window does not switch between one column and two")
        waitUntil(card("Lake Fork"), "isHittable == true")
    }

    /// Turns the device; true once the app's window has turned with it (within 20 seconds).
    @discardableResult
    private func turn(_ orientation: UIDeviceOrientation) -> Bool {
        XCUIDevice.shared.orientation = orientation
        let window = app.windows.firstMatch
        let deadline = Date().addingTimeInterval(20)
        repeat {
            let frame = window.frame
            if orientation.isLandscape ? frame.width > frame.height : frame.height > frame.width { return true }
            Thread.sleep(forTimeInterval: 0.5)
        } while Date() < deadline
        return false
    }

    private func turnAndWait(_ orientation: UIDeviceOrientation) {
        XCTAssertTrue(turn(orientation), "The window did not turn to \(orientation.rawValue)")
    }

    private func waitUntil(_ element: XCUIElement, _ condition: String) {
        expectation(for: NSPredicate(format: condition), evaluatedWith: element)
        waitForExpectations(timeout: 30)
    }

    /// A day in a spot's day strip, by position: one element labelled with the date, starting
    /// with the weekday, and marked selected when it is the day shown.
    private func dayButton(_ index: Int) -> XCUIElement {
        let weekday = "^(Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday), .*"
        return app.otherElements.matching(NSPredicate(format: "label MATCHES %@", weekday)).element(boundBy: index)
    }

    /// Every tab draws in this window; a screenshot of each is kept in the test results.
    func testEveryTabDraws() {
        XCTAssertTrue(card("Lake Minnetonka").waitForExistence(timeout: 60))
        keepScreenshot("forecast")
        openTab("Map")
        XCTAssertTrue(app.textFields["Search lakes, rivers, bays"].waitForExistence(timeout: 30))
        keepScreenshot("map")
        openTab("Journal")
        XCTAssertTrue(app.staticTexts["History"].waitForExistence(timeout: 30))
        keepScreenshot("log")
        openTab("Settings")
        XCTAssertTrue(app.switches["Bite alerts"].waitForExistence(timeout: 30))
        keepScreenshot("settings")
        app.buttons["Done"].tap()
        openTab("Spots")
        XCTAssertTrue(card("Lake Minnetonka").waitForExistence(timeout: 30))
    }

    /// A spot card on the Forecast tab: one button whose label starts with the spot's name.
    private func card(_ name: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
    }

    /// A tab: a tab bar button on a phone, a button in the bar down the side of the Duo's outer screen.
    private func openTab(_ name: String) {
        let candidates = [app.tabBars.buttons[name], app.radioButtons[name], app.buttons[name]]
        let deadline = Date().addingTimeInterval(20)
        while Date() < deadline {
            if let tab = candidates.first(where: { $0.exists && $0.isHittable }) {
                tab.tap()
                return
            }
            Thread.sleep(forTimeInterval: 0.5)
        }
        XCTFail("No \(name) tab:\n\(app.debugDescription)")
    }

    /// Back from a pushed screen. The button is in the navigation bar on a phone and in the bar
    /// down the side of the iPhone Duo's outer screen; the swipe from the edge works on both.
    private func goBack() {
        let back = app.buttons["BackButton"]
        if back.waitForExistence(timeout: 5), back.isHittable {
            back.tap()
            return
        }
        let barButton = app.navigationBars.buttons.element(boundBy: 0)
        if barButton.exists, barButton.isHittable {
            barButton.tap()
            return
        }
        let edge = app.coordinate(withNormalizedOffset: CGVector(dx: 0.005, dy: 0.5))
        edge.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.75, dy: 0.5)))
    }

    private func keepScreenshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
