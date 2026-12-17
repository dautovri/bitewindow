import Foundation
import Security

/// Houby + BiteCurve are sold together as an App Store bundle ("Outdoor bundle"). Apple's rule for
/// a bundle of free apps with subscriptions: someone who subscribes in one app gets the other at
/// no extra cost. Each app writes its own Pro state here and reads its sibling's.
///
/// Storage: one item per app in a Keychain access group both apps share (same team), marked
/// synchronizable so iCloud Keychain carries it to the person's other devices. No server, no
/// account. An item holds when this app's Pro ends: the end of the current subscription period
/// (plus a grace month while it renews, so the sibling stays open even if the subscriber's app
/// isn't opened at each renewal), or no end for a lifetime purchase. A sibling's item counts only
/// until that date, so a lapsed subscription stops unlocking the other app.
///
/// Both apps call their store refresh whenever they come to the front, so a purchase in one is
/// seen by the other as soon as the person switches to it.
///
/// This file is identical in both repos (houby/apps/ios/Houby/OutdoorBundlePro.swift and
/// bitecurve/App/BiteWindow/Services/OutdoorBundlePro.swift); change both together.
enum OutdoorBundlePro {
    enum App: String, CaseIterable, Sendable {
        case houby, bitecurve
    }

    /// Both apps are on team 27EZNUVV57; the entitlement lists the group as
    /// `$(AppIdentifierPrefix)com.ruslandautov.outdoor.shared`.
    static let accessGroup = "27EZNUVV57.com.ruslandautov.outdoor.shared"
    static let service = "outdoor-bundle-pro"
    /// How long a renewing subscription keeps the sibling open past the current period's end.
    static let renewalGrace: TimeInterval = 31 * 86_400

    struct Grant: Codable, Equatable, Sendable {
        /// nil = no end (lifetime purchase).
        var until: Date?
        var writtenAt: Date
    }

    /// Pure rule: does a sibling's grant unlock this app right now?
    static func unlocks(_ grant: Grant?, now: Date = .now) -> Bool {
        guard let grant else { return false }
        guard let until = grant.until else { return true }
        return until > now
    }

    /// Pure rule: the end to publish for this app's own Pro. `periodEnd` nil = lifetime.
    static func grantEnd(periodEnd: Date?, renews: Bool) -> Date? {
        guard let periodEnd else { return nil }
        return renews ? periodEnd.addingTimeInterval(renewalGrace) : periodEnd
    }

    /// Whether any other app of the bundle has Pro now.
    static func siblingHasPro(for me: App, now: Date = .now) -> Bool {
        App.allCases.filter { $0 != me }.contains { unlocks(read($0), now: now) }
    }

    /// Records this app's own Pro state: `until` from `grantEnd` (nil for lifetime);
    /// `hasPro == false` removes the item.
    static func publish(_ me: App, hasPro: Bool, until: Date?, now: Date = .now) {
        var hasPro = hasPro, until = until, synchronizable = true
        #if DEBUG
        // `-OutdoorBundleTestGrant YES`: this app claims Pro for a day, so the other app can be
        // checked in the simulator without a purchase. Kept on this device only.
        if UserDefaults.standard.bool(forKey: "OutdoorBundleTestGrant") {
            hasPro = true
            until = now.addingTimeInterval(86_400)
            synchronizable = false
        }
        #endif
        guard hasPro else {
            delete(me)
            return
        }
        if let existing = read(me), existing.until == until { return }
        write(me, Grant(until: until, writtenAt: now), synchronizable: synchronizable)
    }

    // MARK: Keychain

    private static func query(_ app: App) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: app.rawValue,
            kSecAttrAccessGroup as String: accessGroup,
        ]
    }

    static func read(_ app: App) -> Grant? {
        var query = query(app)
        query[kSecAttrSynchronizable as String] = kSecAttrSynchronizableAny
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else {
            if status != errSecItemNotFound { log("read \(app.rawValue)", status) }
            return nil
        }
        return try? JSONDecoder().decode(Grant.self, from: data)
    }

    private static func write(_ app: App, _ grant: Grant, synchronizable: Bool) {
        guard let data = try? JSONEncoder().encode(grant) else { return }
        // One item per app: drop any earlier one (synced or not) and add the new one.
        delete(app)
        var add = query(app)
        add[kSecAttrSynchronizable as String] = synchronizable ? kCFBooleanTrue : kCFBooleanFalse
        add[kSecValueData as String] = data
        // Readable by background refresh after the first unlock.
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        let status = SecItemAdd(add as CFDictionary, nil)
        if status != errSecSuccess { log("write \(app.rawValue)", status) }
    }

    private static func delete(_ app: App) {
        var query = query(app)
        query[kSecAttrSynchronizable as String] = kSecAttrSynchronizableAny
        let status = SecItemDelete(query as CFDictionary)
        if status != errSecSuccess && status != errSecItemNotFound { log("delete \(app.rawValue)", status) }
    }

    private static func log(_ what: String, _ status: OSStatus) {
        #if DEBUG
        print("OutdoorBundlePro: \(what) failed, OSStatus \(status)")
        #endif
    }
}
