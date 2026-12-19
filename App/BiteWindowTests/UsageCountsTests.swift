import Foundation
import Testing
@testable import BiteWindow

@MainActor
@Suite(.serialized)
struct UsageCountsTests {
    private func defaults() -> UserDefaults {
        let name = "UsageCountsTests-\(UUID().uuidString)"
        return UserDefaults(suiteName: name)!
    }

    /// Builds up to 13 said "no analytics".
    @Test(arguments: [("14", true), ("15", true), ("14.1", true), ("13", false), ("1", false), ("1.0", false), ("", false), ("x", false)])
    func onlyPeopleWhoStartedWithACountingBuildAreCounted(original: String, expected: Bool) {
        #expect(UsageCounts.mayCount(originalVersion: original) == expected)
    }

    @Test func anEarlierInstallStartsOff() {
        let defaults = defaults()
        UsageCounts.start(wasUsedBefore: true, defaults: defaults, arguments: [])
        #expect(defaults.object(forKey: UsageCounts.key) as? Bool == false)
    }

    @Test func aChoiceIsNeverOverwritten() {
        let defaults = defaults()
        defaults.set(false, forKey: UsageCounts.key)
        UsageCounts.settle(true, defaults: defaults)
        #expect(defaults.bool(forKey: UsageCounts.key) == false)
        defaults.set(true, forKey: UsageCounts.key)
        UsageCounts.start(wasUsedBefore: true, defaults: defaults, arguments: [])
        #expect(defaults.bool(forKey: UsageCounts.key))
    }

    @Test func automatedLaunchesDecideNothing() {
        let defaults = defaults()
        UsageCounts.start(wasUsedBefore: true, defaults: defaults, arguments: ["-BCSkipWelcome", "YES"])
        #expect(defaults.object(forKey: UsageCounts.key) == nil)
    }

    @Test func eachEventCountsOnceADay() {
        let defaults = defaults()
        let day = Date(timeIntervalSince1970: 1_800_000_000)
        #expect(AnonymousEvents.markIfFirstToday("app_opened", now: day, defaults: defaults))
        #expect(!AnonymousEvents.markIfFirstToday("app_opened", now: day.addingTimeInterval(60), defaults: defaults))
        #expect(AnonymousEvents.markIfFirstToday("paywall_shown", now: day, defaults: defaults))
        #expect(AnonymousEvents.markIfFirstToday("app_opened", now: day.addingTimeInterval(2 * 86_400), defaults: defaults))
    }

    @Test func aCountCarriesNothingPersonal() {
        #expect(Set(AnonymousEvents.body(event: "app_opened", app: "bitecurve").keys) == ["app", "event", "platform", "appVersion", "language"])
    }

    /// Runs `steps` with sending replaced; returns what would have gone out.
    private func sent(_ steps: () async -> Void) async -> [UsageCounts.Event] {
        // Other tests run the app's own code at the same time; with counting off there, none of it lands here.
        let standard = UserDefaults.standard, saved = standard.object(forKey: UsageCounts.key)
        standard.set(false, forKey: UsageCounts.key)
        UsageCounts.choose(false, defaults: defaults())
        let original = UsageCounts.send
        defer {
            UsageCounts.send = original
            standard.set(saved, forKey: UsageCounts.key)
        }
        var out: [UsageCounts.Event] = []
        UsageCounts.send = { out.append($0) }
        await steps()
        return out
    }

    @Test func firstStepsWaitForTheAnswerAndThenGoOut() async {
        let defaults = defaults()
        let out = await sent {
            let check = UsageCounts.start(wasUsedBefore: false, defaults: defaults, arguments: [], originalVersion: { "14" })
            UsageCounts.record(.appOpened, defaults: defaults)
            UsageCounts.record(.forecastViewed, defaults: defaults)
            await check?.value
            UsageCounts.record(.tripLogged, defaults: defaults)
        }
        #expect(out == [.appOpened, .forecastViewed, .tripLogged])
    }

    @Test func someoneFromAnEarlierVersionSendsNothing() async {
        let defaults = defaults()
        let out = await sent {
            let check = UsageCounts.start(wasUsedBefore: false, defaults: defaults, arguments: [], originalVersion: { "13" })
            UsageCounts.record(.appOpened, defaults: defaults)
            await check?.value
            UsageCounts.record(.paywallShown, defaults: defaults)
        }
        #expect(out.isEmpty)
        #expect(defaults.object(forKey: UsageCounts.key) as? Bool == false)
    }

    /// The first launch leaves traces; they must not turn a new person into an earlier one.
    @Test func aFailedCheckIsAskedAgainOnTheNextLaunch() async {
        let defaults = defaults()
        let out = await sent {
            await UsageCounts.start(wasUsedBefore: false, defaults: defaults, arguments: [], originalVersion: { nil })?.value
            UsageCounts.record(.appOpened, defaults: defaults)
            await UsageCounts.start(wasUsedBefore: true, defaults: defaults, arguments: [], originalVersion: { "14" })?.value
        }
        #expect(out == [.appOpened])
        #expect(defaults.bool(forKey: UsageCounts.key))
    }

    @Test func turningItOnSendsNothingFromBefore() async {
        let defaults = defaults()
        let out = await sent {
            let check = UsageCounts.start(wasUsedBefore: false, defaults: defaults, arguments: [], originalVersion: { "13" })
            UsageCounts.record(.appOpened, defaults: defaults)
            UsageCounts.choose(true, defaults: defaults)
            await check?.value
            UsageCounts.record(.forecastViewed, defaults: defaults)
            UsageCounts.choose(false, defaults: defaults)
            UsageCounts.record(.tripLogged, defaults: defaults)
        }
        #expect(out == [.forecastViewed])
    }

    @Test func onlyAFreshPurchaseIsCounted() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        #expect(EntitlementManager.isNew(purchaseDate: now.addingTimeInterval(-5), now: now))
        #expect(!EntitlementManager.isNew(purchaseDate: now.addingTimeInterval(-86_400), now: now))
    }

    @Test func aCountThatFailedCanBeSentLaterTheSameDay() {
        let defaults = defaults()
        #expect(AnonymousEvents.markIfFirstToday("app_opened", defaults: defaults))
        AnonymousEvents.clearMark("app_opened", defaults: defaults)
        #expect(AnonymousEvents.markIfFirstToday("app_opened", defaults: defaults))
    }

    @Test(arguments: ["didOnboard", CrossPromo.launchCountKey, EntitlementManager.cachedProKey])
    func anEarlierVersionLeavesATrace(key: String) {
        let defaults = defaults()
        #expect(!UsageCounts.hasEarlierTraces(defaults: defaults))
        defaults.set(1, forKey: key)
        #expect(UsageCounts.hasEarlierTraces(defaults: defaults))
    }
}
