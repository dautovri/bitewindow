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
            guard !config.isOptedOut(), markIfFirstToday(event) else { return }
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
