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

    /// Only the rule itself; the retry it leads to in `record` needs a network and is not run here.
    @Test func onlyAnswersBelow500AreTakenAsCounted() {
        #expect(AnonymousEvents.isCounted(status: 204))
        #expect(AnonymousEvents.isCounted(status: 429))
        #expect(!AnonymousEvents.isCounted(status: 500))
        #expect(!AnonymousEvents.isCounted(status: 503))
    }

    @Test func theRequestCarriesFixedHeadersInPlaceOfTheSystemDefaults() {
        let request = AnonymousEvents.makeRequest(event: "app_opened", config: .init(app: "bitecurve"))
        #expect(request.value(forHTTPHeaderField: "User-Agent") == "app-events-client")
        #expect(request.value(forHTTPHeaderField: "Accept-Language") == "en")
    }

    /// The check had no answer (offline), the person saw the switch off: a later answer must not turn it on.
    @Test func aSwitchSeenOffBeforeTheCheckAnsweredStaysOff() async {
        let defaults = defaults()
        let out = await sent {
            await UsageCounts.start(wasUsedBefore: false, defaults: defaults, arguments: [], originalVersion: { nil })?.value
            UsageCounts.record(.appOpened, defaults: defaults)
            UsageCounts.keepWhatTheSwitchShows(defaults: defaults)
            await UsageCounts.start(wasUsedBefore: true, defaults: defaults, arguments: [], originalVersion: { "14" })?.value
            UsageCounts.record(.paywallShown, defaults: defaults)
        }
        #expect(out.isEmpty)
        #expect(defaults.object(forKey: UsageCounts.key) as? Bool == false)
    }

    @Test func aChoiceAlreadyMadeIsNotTouchedWhenTheSwitchIsShown() {
        let defaults = defaults()
        defaults.set(true, forKey: UsageCounts.key)
        UsageCounts.keepWhatTheSwitchShows(defaults: defaults)
        #expect(defaults.bool(forKey: UsageCounts.key))
    }

    /// `firstCountingBuild` only means something if this build is that build or a later one.
    @Test func thisBuildIsACountingBuild() throws {
        let build = try #require((Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String).flatMap { Int($0) })
        #expect(build >= UsageCounts.firstCountingBuild)
    }

    @Test(arguments: ["didOnboard", CrossPromo.launchCountKey, EntitlementManager.cachedProKey])
    func anEarlierVersionLeavesATrace(key: String) {
        let defaults = defaults()
        #expect(!UsageCounts.hasEarlierTraces(defaults: defaults))
        defaults.set(1, forKey: key)
        #expect(UsageCounts.hasEarlierTraces(defaults: defaults))
    }
}
