import Foundation
import Testing
@testable import BiteWindow

/// The Outdoor bundle rule (OutdoorBundlePro): a sibling app's Pro opens this app only until it ends.
struct OutdoorBundleProTests {
    let now = Date(timeIntervalSince1970: 2_000_000_000)

    @Test func noGrantDoesNotUnlock() {
        #expect(!OutdoorBundlePro.unlocks(nil, now: now))
    }

    @Test func lifetimeGrantAlwaysUnlocks() {
        #expect(OutdoorBundlePro.unlocks(.init(until: nil, writtenAt: now), now: now))
    }

    @Test func subscriptionUnlocksUntilItsPeriodEnds() {
        let grant = OutdoorBundlePro.Grant(until: now.addingTimeInterval(3600), writtenAt: now)
        #expect(OutdoorBundlePro.unlocks(grant, now: now))
        #expect(!OutdoorBundlePro.unlocks(grant, now: now.addingTimeInterval(3600)))
        #expect(!OutdoorBundlePro.unlocks(grant, now: now.addingTimeInterval(86_400)))
    }

    @Test func grantRoundTripsThroughJSON() throws {
        let grant = OutdoorBundlePro.Grant(until: now, writtenAt: now)
        let data = try JSONEncoder().encode(grant)
        #expect(try JSONDecoder().decode(OutdoorBundlePro.Grant.self, from: data) == grant)
    }

    @Test func renewingSubscriptionKeepsAGraceMonth() {
        let end = now.addingTimeInterval(3600)
        #expect(OutdoorBundlePro.grantEnd(periodEnd: end, renews: true) == end.addingTimeInterval(OutdoorBundlePro.renewalGrace))
        #expect(OutdoorBundlePro.grantEnd(periodEnd: end, renews: false) == end)
        #expect(OutdoorBundlePro.grantEnd(periodEnd: nil, renews: false) == nil)
    }
}
