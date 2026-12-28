import Foundation
import StoreKit
import SwiftUI

/// Anonymous usage counts (see `AnonymousEvents`): a step name, at most once a day, with no identifier.
///
/// Event names only, never a place, a spot or a species. The names must be in the app's list in the
/// app-events Worker (src/config.ts); it rejects any other.
///
/// Versions before build 14 promised no analytics. So counting starts on only for people who got the
/// app with that build or later; for everyone else it stays off until they turn it on.
@MainActor
enum UsageCounts {
    enum Event: String, CaseIterable {
        case appOpened = "app_opened"
        /// The first run's welcome screen came up, not a second look from Settings.
        case onboardingShown = "onboarding_shown"
        /// Left through Skip.
        case onboardingSkipped = "onboarding_skipped"
        /// The first run's welcome screen, left through one of its three ways onto the map.
        case onboardingCompleted = "onboarding_completed"
        /// The sample water on the welcome screen.
        case sampleOpened = "sample_opened"
        case spotAdded = "spot_added"
        case forecastViewed = "forecast_viewed"
        case tripLogged = "trip_logged"
        case paywallShown = "paywall_shown"
        /// The purchase screen was open but the App Store sent no plans or prices.
        case plansLoadFailed = "plans_load_failed"
        case purchaseStarted = "purchase_started"
        case purchaseCompleted = "purchase_completed"
        case purchaseCancelled = "purchase_cancelled"
        case purchaseFailed = "purchase_failed"
        case restoreStarted = "restore_started"
        case ratingAsked = "rating_asked"
        case shareOpened = "share_opened"
    }

    nonisolated static let key = "shareUsageCounts"
    /// Set while the first-version check has no answer yet, so a second launch does not mistake the
    /// traces of the first one for an earlier version.
    nonisolated static let checkingKey = "shareUsageCounts.checking"
    nonisolated static let explanation: LocalizedStringResource = "Counts a few steps, such as opening the app, at most once a day. No name, account or device identifier is sent, and the counts can't be linked to you."

    /// The first build that says in Settings that it counts.
    nonisolated static let firstCountingBuild = 14

    /// Steps taken before it is known whether this install may count; sent or dropped once it is.
    private(set) static var waiting: [Event] = []
    private static var isConfigured = false
    /// Replaced in tests.
    static var send: (Event) -> Void = { AnonymousEvents.record($0.rawValue) }

    /// Call first thing at launch.
    /// - Parameters:
    ///   - wasUsedBefore: traces of an earlier version on this device (or in iCloud).
    ///   - originalVersion: the build number this Apple Account first downloaded; nil when unknown.
    @discardableResult
    static func start(wasUsedBefore: Bool, defaults: UserDefaults = .standard,
                      arguments: [String] = ProcessInfo.processInfo.arguments,
                      originalVersion: @escaping () async -> String? = { await firstDownloadedVersion() }) -> Task<Void, Never>? {
        // Screenshot and UI-test launches are not people.
        guard !arguments.contains(where: { $0.hasPrefix("-BC") || $0.hasPrefix("-OutdoorBundle") || $0 == "--uitesting" }) else { return nil }
        isConfigured = true
        AnonymousEvents.configure(.init(app: "bitecurve", isOptedOut: { !UserDefaults.standard.bool(forKey: key) }))
        guard defaults.object(forKey: key) == nil else { return nil }
        if wasUsedBefore, !defaults.bool(forKey: checkingKey) {
            settle(false, defaults: defaults)
            return nil
        }
        defaults.set(true, forKey: checkingKey)
        return Task {
            // Unknown (offline, no receipt): nothing is sent and the next launch asks again.
            guard let version = await originalVersion() else { return }
            settle(mayCount(originalVersion: version), defaults: defaults)
        }
    }

    /// Keys earlier versions wrote: the answered welcome screen, the launch count, the last Pro state.
    nonisolated static func hasEarlierTraces(defaults: UserDefaults = .standard) -> Bool {
        ["didOnboard", CrossPromo.launchCountKey, EntitlementManager.cachedProKey].contains { defaults.object(forKey: $0) != nil }
    }

    private static func firstDownloadedVersion() async -> String? {
        guard case .verified(let app)? = try? await AppTransaction.shared else { return nil }
        return app.originalAppVersion
    }

    nonisolated static func mayCount(originalVersion: String) -> Bool {
        guard let build = originalVersion.split(separator: ".").first.flatMap({ Int($0) }) else { return false }
        return build >= firstCountingBuild
    }

    /// Writes the starting value once; a choice already made is never changed.
    static func settle(_ isOn: Bool, defaults: UserDefaults = .standard) {
        guard defaults.object(forKey: key) == nil else { return }
        defaults.set(isOn, forKey: key)
        defaults.removeObject(forKey: checkingKey)
        let steps = waiting
        waiting = []
        if isOn { steps.forEach(send) }
    }

    /// Call when the switch comes on screen. While the first-version check has no answer the switch
    /// shows off; what the person saw stays true, so it is kept off and never turns itself on later.
    static func keepWhatTheSwitchShows(defaults: UserDefaults = .standard) {
        if defaults.object(forKey: key) == nil { choose(false, defaults: defaults) }
    }

    /// The switch in Settings. Steps from before the choice are never sent.
    static func choose(_ isOn: Bool, defaults: UserDefaults = .standard) {
        waiting = []
        defaults.set(isOn, forKey: key)
        defaults.removeObject(forKey: checkingKey)
    }

    static func record(_ event: Event, defaults: UserDefaults = .standard) {
        guard isConfigured else { return }
        if defaults.object(forKey: key) == nil {
            if !waiting.contains(event) { waiting.append(event) }
        } else if defaults.bool(forKey: key) {
            send(event)
        }
    }
}

extension View {
    /// Counts `forecast_viewed` while this view, showing a forecast with weather, is in front of someone.
    func countsForecastViewed(_ hasForecast: Bool) -> some View {
        modifier(ForecastViewedCount(hasForecast: hasForecast))
    }
}

private struct ForecastViewedCount: ViewModifier {
    let hasForecast: Bool
    @Environment(\.scenePhase) private var scenePhase
    /// False on a tab that is not in front.
    @State private var isVisible = false

    func body(content: Content) -> some View {
        content
            .onAppear { isVisible = true }
            .onDisappear { isVisible = false }
            .onChange(of: hasForecast && isVisible && scenePhase == .active, initial: true) { _, isSeen in
                if isSeen { UsageCounts.record(.forecastViewed) }
            }
    }
}
