// AnonymousEvents.swift — anonymous, aggregate-only usage counts for app-events
// (https://app-events.dautov.workers.dev). Swift 6.2, iOS 26 / macOS 15 / tvOS 26, no dependencies.
//
// What is sent, at most once per event per local calendar day:
//   {"app", "event", "platform", "appVersion", "language"}
// Nothing else: no identifiers (no IDFV/IDFA, no install id), no user data, no timestamps, no cookies.
// The only thing kept on the device is the local date each event was last sent, in UserDefaults.
//
// Copy this file into the app target. See README.md.

import Foundation
import os

/// Stands in for Synchronization's `Mutex`, which needs iOS 18; BiteCurve runs on iOS 17. The only
/// difference to the shared client (app-events/clients/swift/AnonymousEvents.swift).
nonisolated private struct Mutex<Value>: @unchecked Sendable {
    private let lock: OSAllocatedUnfairLock<Value>
    init(_ value: Value) { lock = OSAllocatedUnfairLock(uncheckedState: value) }
    func withLock<Result>(_ body: (inout Value) throws -> Result) rethrows -> Result { try lock.withLockUnchecked(body) }
}

// `nonisolated`: also compiles in targets whose default isolation is MainActor.
nonisolated public enum AnonymousEvents {
    public struct Configuration: Sendable {
        /// The app id in the Worker's allowlist (src/config.ts), e.g. "pushcount".
        public var app: String
        public var endpoint: URL
        /// Return true when the person has turned counting off; nothing is sent then.
        public var isOptedOut: @Sendable () -> Bool
        /// Debug builds send nothing unless this is true (use the "test" app id for that).
        public var sendInDebug: Bool
        public var timeout: TimeInterval

        public init(
            app: String,
            endpoint: URL = URL(string: "https://app-events.dautov.workers.dev/e")!,
            isOptedOut: @escaping @Sendable () -> Bool = { false },
            sendInDebug: Bool = false,
            timeout: TimeInterval = 5
        ) {
            self.app = app
            self.endpoint = endpoint
            self.isOptedOut = isOptedOut
            self.sendInDebug = sendInDebug
            self.timeout = timeout
        }
    }

    private static let configuration = Mutex<Configuration?>(nil)
    /// Serializes the once-per-day check-and-mark so two quick calls can't both send.
    private static let dayLock = Mutex<Void>(())
    /// Counts that failed to send in this run of the app (no internet, for example).
    private static let unsent = Mutex<Set<String>>([])
    static let defaultsKey = "AnonymousEvents.lastSentDay"

    /// Call once at launch.
    public static func configure(_ config: Configuration) {
        configuration.withLock { $0 = config }
    }

    /// Counts `event` (a name from the app's allowlist) once for today. Returns immediately; the request
    /// runs in the background; a count that cannot be sent is tried again after the next one that can. Safe to call from any thread.
    public static func record(_ event: String) {
        guard let config = configuration.withLock({ $0 }) else { return }
        #if DEBUG
        guard config.sendInDebug else { return }
        #endif
        // Everything else, including the UserDefaults read/write, happens off the caller's thread.
        Task.detached(priority: .background) {
            guard await AgeCheck.countingAllowed(), !config.isOptedOut(), markIfFirstToday(event) else { return }
            let answer = try? await session.data(for: makeRequest(event: event, config: config))
            if let status = (answer?.1 as? HTTPURLResponse)?.statusCode, isCounted(status: status) {
                // Back online: what could not be sent earlier in this run goes out now.
                for waiting in unsent.withLock({ names in defer { names = [] }; return names }) where waiting != event {
                    record(waiting)
                }
            } else {
                // No answer, or the server failed: not counted, so it is tried again.
                clearMark(event)
                unsent.withLock { _ = $0.insert(event) }
            }
        }
    }

    // MARK: - Internals (internal so tests can reach them)

    /// A server error (5xx) is no count and is tried again; any other answer settles it for today,
    /// a refusal (4xx) included, so a rejected name is not sent over and over.
    static func isCounted(status: Int) -> Bool { status < 500 }

    /// True the first time `event` is seen on `now`'s local calendar day; records the day.
    static func markIfFirstToday(
        _ event: String, now: Date = .now, calendar: Calendar = .current, defaults: UserDefaults = .standard
    ) -> Bool {
        let c = calendar.dateComponents([.year, .month, .day], from: now)
        let today = String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
        return dayLock.withLock { _ in
            var days = defaults.dictionary(forKey: defaultsKey) as? [String: String] ?? [:]
            if days[event] == today { return false }
            days[event] = today
            defaults.set(days, forKey: defaultsKey)
            return true
        }
    }

    static func clearMark(_ event: String, defaults: UserDefaults = .standard) {
        dayLock.withLock { _ in
            var days = defaults.dictionary(forKey: defaultsKey) as? [String: String] ?? [:]
            days[event] = nil
            defaults.set(days, forKey: defaultsKey)
        }
    }

    static func body(event: String, app: String, bundle: Bundle = .main) -> [String: String] {
        [
            "app": app,
            "event": event,
            "platform": platform,
            "appVersion": bundle.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0",
            // The app's own UI language (one it ships), not the device's full preference list.
            "language": bundle.preferredLocalizations.first ?? "en",
        ]
    }

    static var platform: String {
        #if os(macOS) || targetEnvironment(macCatalyst)
        return "macos"
        #elseif os(tvOS)
        return "tvos"
        #elseif os(visionOS)
        return "visionos"
        #elseif os(watchOS)
        return "watchos"
        #else
        return ProcessInfo.processInfo.isiOSAppOnMac ? "macos" : "ios"
        #endif
    }

    static func makeRequest(event: String, config: Configuration) -> URLRequest {
        var request = URLRequest(url: config.endpoint, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: config.timeout)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        // Fixed values in place of the system's defaults, which carry the app's build number, the
        // system's network version and the device's list of languages.
        request.setValue("app-events-client", forHTTPHeaderField: "User-Agent")
        request.setValue("en", forHTTPHeaderField: "Accept-Language")
        request.httpShouldHandleCookies = false
        request.httpBody = try? JSONSerialization.data(withJSONObject: body(event: event, app: config.app), options: [.sortedKeys])
        return request
    }

    /// No cookies, no cache, no credentials, no waiting for connectivity.
    private static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieStorage = nil
        c.httpShouldSetCookies = false
        c.urlCache = nil
        c.urlCredentialStorage = nil
        c.waitsForConnectivity = false
        c.timeoutIntervalForRequest = 5
        c.timeoutIntervalForResource = 10
        c.httpMaximumConnectionsPerHost = 1
        return URLSession(configuration: c)
    }()
}

// MARK: - Age check (from app-events/clients/age; never edit it in an app)
// AgeCheck.swift — Apple's Declared Age Range check, where the law requires it (California from 2027-01-01).
// Only the age group is kept, on the device. It is never sent anywhere.
// Source of truth: app-events/clients/age. Never edit the copy in an app; run install.py again.

import SwiftUI
#if canImport(DeclaredAgeRange) && !os(tvOS) && !os(visionOS) && !os(watchOS)
import DeclaredAgeRange
#endif

nonisolated public enum AgeCheck {
    public enum Group: String, Sendable { case under13, from13to15, from16to17, adult, declined }

    static let key = "AgeCheck.group"
    static let requiredKey = "AgeCheck.required"

    public static var group: Group? {
        UserDefaults.standard.string(forKey: key).flatMap(Group.init(rawValue:))
    }

    /// True for a person the system reported as under 13 in a region that requires the check.
    public static var isUnder13: Bool { group == .under13 }

    /// Usage counts: allowed where no check is required, and for adults where it is. Waits a while
    /// for the answer to the system's sheet, so an adult's first counts are not lost.
    public static func countingAllowed() async -> Bool {
        let required = await isRequired()
        if required {
            for _ in 0..<120 where group == nil { try? await Task.sleep(for: .seconds(1)) }
        }
        return allows(required: required, group: group)
    }

    /// A stored age group wins: a person once reported as a minor is never counted because a later
    /// check failed.
    static func allows(required: Bool, group: Group?) -> Bool { group.map { $0 == .adult } ?? !required }

    /// The group for the lower bound of the range Apple returns, with age gates 13, 16 and 18.
    static func group(lowerBound: Int?) -> Group {
        switch lowerBound ?? 0 {
        case 18...: .adult
        case 16...: .from16to17
        case 13...: .from13to15
        default: .under13
        }
    }

    /// Whether this person is in a region where the app has to ask. Once true it is remembered, for
    /// launches where the system cannot say. An error with nothing remembered means no requirement is known.
    static func isRequired() async -> Bool {
        let now = await systemRequires()
        if now == true { UserDefaults.standard.set(true, forKey: requiredKey) }
        return now ?? UserDefaults.standard.bool(forKey: requiredKey)
    }

    /// Nil when the system could not answer.
    private static func systemRequires() async -> Bool? {
        #if canImport(DeclaredAgeRange) && (os(iOS) || os(macOS))
        // Apple documents isEligibleForAgeFeatures as always false on macOS, which is also
        // where Catalyst apps and iPad apps run on a Mac. Not requiredRegulatoryFeatures elsewhere:
        // the iOS 27.3 simulator lists every feature while not eligible.
        #if os(iOS) && !targetEnvironment(macCatalyst)
        if !ProcessInfo.processInfo.isiOSAppOnMac {
            if #available(iOS 26.2, *) { return try? await AgeRangeService.shared.isEligibleForAgeFeatures }
            return false
        }
        #endif
        if #available(iOS 26.4, macOS 26.4, *) {
            return try? await AgeRangeService.shared.requiredRegulatoryFeatures.contains(.declaredAgeRangeRequired)
        }
        #endif
        return false
    }
}

public extension View {
    /// Put once on the app's root view. Asks for the age group where it is required, at each launch.
    @ViewBuilder func ageCheck() -> some View {
        #if canImport(DeclaredAgeRange) && !os(tvOS) && !os(visionOS) && !os(watchOS)
        if #available(iOS 26.0, macOS 26.0, *) {
            modifier(AgeCheckModifier())
        } else {
            self
        }
        #else
        self
        #endif
    }
}

#if canImport(DeclaredAgeRange) && !os(tvOS) && !os(visionOS) && !os(watchOS)
@available(iOS 26.0, macOS 26.0, *)
private struct AgeCheckModifier: ViewModifier {
    @Environment(\.requestAgeRange) private var requestAgeRange
    @Environment(\.scenePhase) private var scenePhase

    /// One request at a time across windows, and none after an answer until the next launch.
    @MainActor private static var isAsking = false
    @MainActor private static var hasAnswer = false

    func body(content: Content) -> some View {
        // Again each time the app comes to the front until it works. Not `.task(id:)`: the system's
        // own sheet can change the scene phase, which would cancel the request it belongs to.
        content.onChange(of: scenePhase, initial: true) { _, phase in
            if phase == .active { Task { await ask() } }
        }
    }

    @MainActor private func ask() async {
        guard !Self.isAsking, !Self.hasAnswer else { return }
        Self.isAsking = true
        defer { Self.isAsking = false }
        guard await AgeCheck.isRequired() else { return }
        // A few tries: the first fails when another sheet is up or the window is not ready.
        for delay in [0, 3, 15] {
            try? await Task.sleep(for: .seconds(delay))
            // The system remembers the answer and shows its own sheet only when it has to.
            guard let response = try? await requestAgeRange(ageGates: 13, 16, 18) else { continue }
            let group: AgeCheck.Group = switch response {
            case .sharing(let range): AgeCheck.group(lowerBound: range.lowerBound)
            default: .declined
            }
            Self.hasAnswer = true
            UserDefaults.standard.set(group.rawValue, forKey: AgeCheck.key)
            return
        }
    }
}
#endif
