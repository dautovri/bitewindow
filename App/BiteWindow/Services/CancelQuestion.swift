// CancelQuestion.swift — asks a subscriber once why renewal was turned off.
// Shared by the portfolio apps: change it in app-events/clients/cancel and install it again.
//
// Apple only reports "Canceled", so this is the only way to learn why. The question shows while
// the paid (or trial) period still runs. One tap sends one anonymous count to app-events:
// app, answer, platform, version, language. Debug builds send nothing.
// `-uiCancelQuestion` (Debug) shows the sheet without a cancelled subscription.

import StoreKit
import SwiftUI

nonisolated enum CancelReason: String, CaseIterable, Sendable {
    case price = "cancel_price"
    case unused = "cancel_unused"
    case missing = "cancel_missing"
    case broken = "cancel_broken"
    case tried = "cancel_tried"

    var key: String {
        switch self {
        case .price: "Too expensive"
        case .unused: "I didn’t use it enough"
        case .missing: "It’s missing something I need"
        case .broken: "Something didn’t work"
        case .tried: "I only wanted to try it"
        }
    }
}

nonisolated enum CancelQuestion {
    /// The period the person has answered or closed the question for.
    static let askedKey = "cancelQuestion.asked"
    /// The period "the question was shown" was last counted for.
    static let shownKey = "cancelQuestion.shown"

    /// The running period of a subscription bought here whose renewal is off, nil if there is none
    /// a plan that does renew is also running, or a lifetime purchase makes the plan moot
    /// (its product id contains "lifetime").
    static func cancelledPeriod() async -> String? {
        var cancelled: String?
        for await result in Transaction.currentEntitlements {
            guard case .verified(let transaction) = result else { continue }
            if transaction.productType == .nonConsumable, transaction.revocationDate == nil,
               transaction.productID.localizedCaseInsensitiveContains("lifetime") { return nil }
            guard transaction.productType == .autoRenewable,
                  transaction.revocationDate == nil, transaction.ownershipType == .purchased,
                  let expiry = transaction.expirationDate, expiry > Date(),
                  let status = await transaction.subscriptionStatus,
                  case .verified(let renewal) = status.renewalInfo else { continue }
            var renews = renewal.willAutoRenew
            var ends = expiry
            // A yearly commitment paid monthly: cancelling only turns off the commitment's renewal.
            if #available(iOS 26.4, macOS 26.4, tvOS 26.4, visionOS 26.4, *),
               let commitment = renewal.commitmentInfo {
                renews = renews && commitment.willAutoRenew
                ends = transaction.commitmentInfo?.expirationDate ?? expiry
            }
            if renews { return nil }
            cancelled = "\(transaction.originalID)-\(Int(ends.timeIntervalSince1970))"
        }
        return cancelled
    }

    /// Once per period: cancelling a later period asks again.
    static func toAsk(cancelled: String?, asked: String?) -> String? {
        cancelled == asked ? nil : cancelled
    }

    static func send(_ event: String, app: String, bundle: Bundle) {
        #if !DEBUG
        #if os(tvOS)
        let platform = "tvos"
        #elseif os(visionOS)
        let platform = "visionos"
        #elseif os(macOS) || targetEnvironment(macCatalyst)
        let platform = "macos"
        #else
        let platform = "ios"
        #endif
        var request = URLRequest(url: URL(string: "https://app-events.dautov.workers.dev/e")!, timeoutInterval: 10)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try? JSONSerialization.data(withJSONObject: [
            "app": app, "event": event, "platform": platform,
            "appVersion": Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0",
            // A bundle for one language folder (an in-app language switch) knows only its name.
            "language": bundle.bundleURL.pathExtension == "lproj"
                ? bundle.bundleURL.deletingPathExtension().lastPathComponent
                : bundle.preferredLocalizations.first ?? "en",
        ])
        Task.detached(priority: .background) {
            guard await AgeCheck.countingAllowed() else { return }
            _ = try? await URLSession(configuration: .ephemeral).data(for: request)
        }
        #endif
    }
}

private struct CancelQuestionSheet: ViewModifier {
    let app: String
    /// Nothing else is on screen: no onboarding, sheet, alert or running activity.
    let isReady: Bool
    /// Whether "the question was shown" may be counted. The answer is sent by the tap itself.
    let countsShown: Bool
    let bundle: Bundle

    @Environment(\.scenePhase) private var scenePhase
    @State private var period: String?
    @State private var isShown = false
    /// The app closed the sheet itself (something else needs the screen): ask again later.
    @State private var closedByApp = false

    private var canShow: Bool { isReady && scenePhase == .active }

    private var forced: Bool {
        #if DEBUG
        ProcessInfo.processInfo.arguments.contains("-uiCancelQuestion")
        #else
        false
        #endif
    }

    func body(content: Content) -> some View {
        content
            .task(id: canShow) {
                guard canShow else {
                    if !isReady, isShown {
                        closedByApp = true
                        isShown = false
                    }
                    return
                }
                // Presenting while another screen is still animating away is dropped.
                try? await Task.sleep(for: .milliseconds(700))
                let cancelled = forced ? "forced" : await CancelQuestion.cancelledPeriod()
                let asked = forced ? nil : UserDefaults.standard.string(forKey: CancelQuestion.askedKey)
                guard !Task.isCancelled, !isShown,
                      let found = CancelQuestion.toAsk(cancelled: cancelled, asked: asked),
                      !forced || period == nil else { return }
                period = found
                closedByApp = false
                isShown = true
            }
            .sheet(isPresented: $isShown, onDismiss: {
                // A tap or a swipe: done with this period.
                if !closedByApp { UserDefaults.standard.set(period, forKey: CancelQuestion.askedKey) }
            }) {
                CancelQuestionView(bundle: bundle) { reason in
                    if let reason { CancelQuestion.send(reason.rawValue, app: app, bundle: bundle) }
                    isShown = false
                }
                .onAppear {
                    guard countsShown, UserDefaults.standard.string(forKey: CancelQuestion.shownKey) != period else { return }
                    UserDefaults.standard.set(period, forKey: CancelQuestion.shownKey)
                    CancelQuestion.send("cancel_asked", app: app, bundle: bundle)
                }
            }
    }
}

/// One tap answers. Only the chosen reason is counted: no text, no identifier.
struct CancelQuestionView: View {
    let bundle: Bundle
    let onAnswer: (CancelReason?) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    private func text(_ key: String) -> String {
        bundle.localizedString(forKey: key, value: key, table: "CancelQuestion")
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                Text(verbatim: text("You turned off renewal. Why?"))
                    .font(.title2.bold())
                    .accessibilityAddTraits(.isHeader)
                Text(verbatim: text("One tap sends an anonymous answer."))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(.bottom, 8)
                ForEach(CancelReason.allCases, id: \.self) { reason in
                    Button { onAnswer(reason) } label: {
                        Text(verbatim: text(reason.key)).frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.large)
                }
                Button { onAnswer(nil) } label: { Text(verbatim: text("Not now")) }
                    .padding(.top, 8)
            }
            .multilineTextAlignment(.center)
            .padding(24)
        }
        .scrollBounceBehavior(.basedOnSize)
        #if os(macOS)
        .frame(minWidth: 420, minHeight: 440)
        #elseif os(iOS)
        // At the largest text sizes half a screen holds the title and no answer.
        .presentationDetents(typeSize.isAccessibilitySize ? [.large] : [.medium, .large])
        .modifier(FormSizing())
        #endif
    }
}

#if os(iOS)
private struct FormSizing: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 18, *) { content.presentationSizing(.form) } else { content }
    }
}
#endif

extension View {
    /// Attach to the app's main screen.
    /// - Parameters:
    ///   - app: the app's id in app-events `src/config.ts`.
    ///   - isReady: true only when nothing else is on screen.
    ///   - countsShown: whether usage counting is on. Everyone is asked: nothing
    ///     about the answer is sent unless the person taps one, and the tap is the consent.
    ///     (Many installs store counting as off without ever having chosen.)
    ///   - bundle: only an app with its own language switch needs another one.
    func cancelQuestion(app: String, isReady: Bool, countsShown: Bool,
                        bundle: Bundle = .main) -> some View {
        modifier(CancelQuestionSheet(app: app, isReady: isReady,
                                     countsShown: countsShown, bundle: bundle))
    }
}
