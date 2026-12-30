import Observation
import StoreKit

/// StoreKit 2 entitlement state. Product IDs must match App Store Connect
/// (one subscription group "Pro" with annual + monthly; lifetime is a non-consumable).
@MainActor
@Observable
final class EntitlementManager {
    static let annual = "bitecurve.pro.annual"
    static let monthly = "bitecurve.pro.monthly"
    static let lifetime = "bitecurve.pro.lifetime"
    static let subscriptionIDs = [annual, monthly]
    static let allIDs: Set<String> = [annual, monthly, lifetime]

    static let freeSpotLimit = 3
    /// Days with a forecast window for free users (today and tomorrow), everywhere it shows:
    /// screens, planner, alerts and widgets.
    static let freeDays = 2
    /// The last known Pro state, for code that runs without the environment (alerts, widgets,
    /// background refresh). Written by `refresh()`.
    nonisolated static let cachedProKey = "isProCached"
    nonisolated static var cachedIsPro: Bool { UserDefaults.standard.bool(forKey: cachedProKey) }

    private(set) var isPro = false
    private var updates: Task<Void, Never>?

    /// `listens: false` leaves StoreKit alone until `refresh()` is called (unit tests).
    init(listens: Bool = true) {
        guard listens else { return }
        // Renewals, refunds, Family Sharing changes and purchases made outside the app.
        updates = Task { [weak self] in
            for await result in Transaction.updates {
                if case .verified(let transaction) = result {
                    await transaction.finish()
                    Self.countApproval(of: transaction)
                }
                await self?.refresh()
            }
        }
        Task { [weak self] in await self?.refresh() }
    }

    /// Set while a purchase made here waits for a parent's approval (Ask to Buy), which can come days later.
    private static let awaitingApprovalKey = "proAwaitingApproval"

    /// Counts how a purchase made on the Pro screen ended.
    static func countPurchase(_ result: Result<Product.PurchaseResult, any Error>) {
        switch result {
        case .success(.success(.verified(let transaction))):
            UserDefaults.standard.removeObject(forKey: awaitingApprovalKey)
            // Buying again what the account already has succeeds with the old transaction.
            if isNew(purchaseDate: transaction.purchaseDate) { UsageCounts.record(.purchaseCompleted) }
        case .success(.pending):
            UserDefaults.standard.set(true, forKey: awaitingApprovalKey)
        case .success(.userCancelled):
            UsageCounts.record(.purchaseCancelled)
        case .success(.success(.unverified)), .failure:
            UsageCounts.record(.purchaseFailed)
        case .success:
            break
        }
    }

    /// Counts the approved purchase. Other updates (renewals, refunds, another device) are not a step taken here.
    private static func countApproval(of transaction: StoreKit.Transaction) {
        guard allIDs.contains(transaction.productID), transaction.reason == .purchase, transaction.revocationDate == nil,
              UserDefaults.standard.bool(forKey: awaitingApprovalKey) else { return }
        UserDefaults.standard.removeObject(forKey: awaitingApprovalKey)
        UsageCounts.record(.purchaseCompleted)
    }

    /// An hour of tolerance, because the date is Apple's and the clock is the device's.
    nonisolated static func isNew(purchaseDate: Date, now: Date = .now) -> Bool {
        abs(now.timeIntervalSince(purchaseDate)) < 3600
    }

    /// A win-back offer tapped on the App Store comes with the intent and keeps its price.
    static func options(for intent: PurchaseIntent) -> Set<Product.PurchaseOption> {
        guard #available(iOS 18.0, *), let offer = intent.offer, offer.type == .winBack else { return [] }
        return [.winBackOffer(offer)]
    }

    /// Buys the plan someone tapped on the App Store product page, unless it is
    /// owned already. Someone on the monthly plan can move up to the yearly one.
    func buyPromoted(_ product: Product, options: Set<Product.PurchaseOption> = [],
                     purchase: (Product, Set<Product.PurchaseOption>) async throws -> Product.PurchaseResult) async {
        await refresh()
        guard Self.allIDs.contains(product.id) else { return }
        var owned: Set<String> = []
        for await case .verified(let transaction) in Transaction.currentEntitlements { owned.insert(transaction.productID) }
        guard !isPro || (owned.contains(Self.monthly) && owned.isDisjoint(with: [Self.annual, Self.lifetime]) && product.id != Self.monthly) else { return }
        UsageCounts.record(.purchaseStarted)
        let result: Result<Product.PurchaseResult, any Error>
        do { result = .success(try await purchase(product, options)) } catch { result = .failure(error) }
        if case .success(.success(.verified(let transaction))) = result { await transaction.finish() }
        Self.countPurchase(result)
        await refresh()
    }

    /// Recomputes access from verified current entitlements. StoreKit keeps a
    /// subscription in `currentEntitlements` during the billing grace period.
    func refresh() async {
        isPro = await Self.updateCachedPro()
    }

    /// Reads the verified entitlements and stores the result in `cachedIsPro`. Also called by the
    /// background refresh, which may run (after an update, a purchase elsewhere or a refund)
    /// before any screen has refreshed the cached state.
    @discardableResult
    static func updateCachedPro() async -> Bool {
        var own = false, lifetime = false, renews = false
        var periodEnd: Date?
        for await result in Transaction.currentEntitlements {
            guard case .verified(let transaction) = result else { continue }
            if transaction.revocationDate == nil, allIDs.contains(transaction.productID) {
                own = true
                guard let end = transaction.expirationDate else { lifetime = true; continue }
                periodEnd = max(periodEnd ?? end, end)
                if let status = await transaction.subscriptionStatus, case .verified(let renewal) = status.renewalInfo,
                   renewal.willAutoRenew {
                    renews = true
                }
            }
        }
        // Outdoor bundle: Pro here opens Houby Pro and the other way round (OutdoorBundlePro).
        // Not in the unit tests: on a Mac they would read and change the developer's own iCloud Keychain.
        var pro = own
        if !BiteWindowApp.isHostingTests {
            OutdoorBundlePro.publish(.bitecurve, hasPro: own,
                                     until: lifetime ? nil : OutdoorBundlePro.grantEnd(periodEnd: periodEnd, renews: renews))
            pro = own || OutdoorBundlePro.siblingHasPro(for: .bitecurve)
        }
        #if DEBUG
        // `-BCPro YES` unlocks Pro in Debug builds (screenshots, UI checks).
        // Passed once at launch, it is kept, so a test device stays unlocked when the app is
        // opened from the home screen. `-BCPro NO` turns it off again.
        if ProcessInfo.processInfo.arguments.contains("-BCPro") {
            UserDefaults.standard.set(UserDefaults.standard.bool(forKey: "BCPro"), forKey: "BCPro")
        }
        if UserDefaults.standard.bool(forKey: "BCPro") { pro = true }
        #endif
        UserDefaults.standard.set(pro, forKey: cachedProKey)
        return pro
    }
}
