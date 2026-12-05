import UIKit
import XCTest
@testable import BiteWindow

/// Which screens the app turns on: portrait on every phone-sized screen, as before, and all
/// four ways on the inner screen of an unfolded iPhone Duo, so the app fills it.
final class ScreenRotationTests: XCTestCase {
    func testPhoneScreensStayPortrait() {
        // iPhone 17 Pro Max, iPhone SE, the Duo's outer screen; either way round.
        for size in [CGSize(width: 440, height: 956), CGSize(width: 375, height: 667), CGSize(width: 466, height: 678),
                     CGSize(width: 678, height: 466)] {
            XCTAssertEqual(ScreenRotation.orientations(forScreen: size), .portrait, "\(size)")
        }
    }

    func testDuoInnerScreenTurns() {
        XCTAssertEqual(ScreenRotation.orientations(forScreen: CGSize(width: 951, height: 669)), .all)
        XCTAssertEqual(ScreenRotation.orientations(forScreen: CGSize(width: 669, height: 951)), .all)
    }

    func testIPadScreensTurn() {
        // iPad mini and iPad Pro 13-inch, either way round.
        for size in [CGSize(width: 744, height: 1133), CGSize(width: 1133, height: 744),
                     CGSize(width: 1032, height: 1376), CGSize(width: 1376, height: 1032)] {
            XCTAssertEqual(ScreenRotation.orientations(forScreen: size), .all, "\(size)")
        }
    }
}
