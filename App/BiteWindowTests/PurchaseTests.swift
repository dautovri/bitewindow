import StoreKit
import StoreKitTest
import XCTest
@testable import BiteWindow

/// BiteCurve Pro against Xcode's local App Store (`BiteWindow.storekit`): the plans on sale,
/// buying unlocks, a refund locks again.
@MainActor
final class PurchaseTests: XCTestCase {
    private var session: SKTestSession!

    override func setUp() async throws {
        // Interface tests on the same simulator leave the debug switch `-BCPro YES` saved.
        UserDefaults.standard.removeObject(forKey: "BCPro")
        session = try SKTestSession(configurationFileNamed: "BiteWindow")
        session.resetToDefaultState()
        session.clearTransactions()
        session.disableDialogs = true
        // A new session takes a moment to put its products on sale.
        for _ in 0..<50 where try await Product.products(for: EntitlementManager.subscriptionIDs).count < 2 {
            try await Task.sleep(for: .milliseconds(200))
        }
    }

    override func tearDown() async throws {
        session.clearTransactions()
    }

    /// The local store records purchases a moment after the call returns, and refunds on a Mac after 10 s and more.
    private func waitForPro(_ expected: Bool, _ entitlements: EntitlementManager) async throws {
        for _ in 0..<100 {
            await entitlements.refresh()
            if entitlements.isPro == expected { return }
            try await Task.sleep(for: .milliseconds(250))
        }
    }

    private func buy(_ id: String) async throws -> StoreKit.Transaction {
        #if targetEnvironment(macCatalyst)
        // StoreKitTest on Mac Catalyst has only the older call, which buys nothing there;
        // the app's own way of buying does.
        let products = try await Product.products(for: [id])
        guard case .success(.verified(let transaction)) = try await XCTUnwrap(products.first).purchase() else {
            throw StoreKitError.unknown
        }
        return transaction
        #else
        try await session.buyProduct(identifier: id)
        #endif
    }

    func testBothPlansAreOnSaleAndOnlyTheYearlyHasAFreeWeek() async throws {
        let products = try await Product.products(for: EntitlementManager.subscriptionIDs)
        let byID = Dictionary(uniqueKeysWithValues: products.map { ($0.id, $0) })
        let annual = try XCTUnwrap(byID[EntitlementManager.annual]?.subscription)
        let monthly = try XCTUnwrap(byID[EntitlementManager.monthly]?.subscription)
        XCTAssertEqual(annual.subscriptionPeriod.unit, .year)
        XCTAssertEqual(annual.introductoryOffer?.paymentMode, .freeTrial)
        // One week, which StoreKit may report as 7 days.
        let trial = try XCTUnwrap(annual.introductoryOffer?.period)
        XCTAssertTrue((trial.unit == .week && trial.value == 1) || (trial.unit == .day && trial.value == 7), "\(trial)")
        XCTAssertEqual(monthly.subscriptionPeriod.unit, .month)
        XCTAssertNil(monthly.introductoryOffer)
        XCTAssertEqual(annual.subscriptionGroupID, monthly.subscriptionGroupID, "one group, so a person holds one plan")
    }

    func testAPlanTappedOnTheStorePageIsBoughtOnceAndNotWhenProIsOpen() async throws {
        let entitlements = EntitlementManager(listens: false)
        let products = try await Product.products(for: [EntitlementManager.annual])
        let annual = try XCTUnwrap(products.first)
        var asked = 0
        await entitlements.buyPromoted(annual) { _, _ in asked += 1; return .userCancelled }
        XCTAssertEqual(asked, 1)
        XCTAssertFalse(entitlements.isPro)

        _ = try await buy(EntitlementManager.annual)
        try await waitForPro(true, entitlements)
        await entitlements.buyPromoted(annual) { _, _ in asked += 1; return .userCancelled }
        XCTAssertEqual(asked, 1, "Pro is open already")
    }

    func testAMonthlySubscriberCanMoveUpToTheYearlyPlanFromTheStorePage() async throws {
        let entitlements = EntitlementManager(listens: false)
        let products = try await Product.products(for: EntitlementManager.subscriptionIDs)
        _ = try await buy(EntitlementManager.monthly)
        try await waitForPro(true, entitlements)
        var asked: [String] = []
        for product in products.sorted(by: { $0.id < $1.id }) {
            await entitlements.buyPromoted(product) { product, _ in asked.append(product.id); return .userCancelled }
        }
        XCTAssertEqual(asked, [EntitlementManager.annual])
    }

    func testNothingBoughtIsFree() async throws {
        let entitlements = EntitlementManager(listens: false)
        await entitlements.refresh()
        XCTAssertFalse(entitlements.isPro)
    }

    func testBuyingTheYearlyPlanUnlocksProAndARefundLocksAgain() async throws {
        let entitlements = EntitlementManager(listens: false)
        let transaction = try await buy(EntitlementManager.annual)
        try await waitForPro(true, entitlements)
        XCTAssertTrue(entitlements.isPro)

        // A refund sent while the app is still finishing the new transaction can be lost locally.
        try await Task.sleep(for: .seconds(1))
        try session.refundTransaction(identifier: UInt(transaction.id))
        try await waitForPro(false, entitlements)
        XCTAssertFalse(entitlements.isPro)
    }

    func testBuyingTheMonthlyPlanUnlocksPro() async throws {
        let entitlements = EntitlementManager(listens: false)
        _ = try await buy(EntitlementManager.monthly)
        try await waitForPro(true, entitlements)
        XCTAssertTrue(entitlements.isPro)
    }
}
