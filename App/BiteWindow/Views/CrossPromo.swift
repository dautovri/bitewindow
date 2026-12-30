import StoreKit
import SwiftUI
import UIKit

/// Houby, the developer's mushroom forecast app, shown in Settings and once on a good day.
/// Nothing is collected or sent: the App Store sheet carries only the campaign and provider
/// tokens, which App Store Connect uses to count downloads that came from here.
enum CrossPromo {
    static let houbyAppID = "6829188074"
    static let campaignToken = "app-bitecurve"
    static let providerToken = "127464313"

    /// UserDefaults: how many times the app has been started.
    static let launchCountKey = "launchCount"
    /// UserDefaults: the one-time card on a spot was dismissed or tapped; it never comes back.
    static let promoDoneKey = "houbyPromoDone"
    /// The one-time card waits for the 20th launch, when BiteCurve is an app they use.
    static let minimumLaunches = 20

    /// The App Store sheet for Houby, shown inside the app.
    static var overlayConfiguration: SKOverlay.Configuration {
        let configuration = SKOverlay.AppConfiguration(appIdentifier: houbyAppID, position: .bottom)
        configuration.campaignToken = campaignToken
        configuration.providerToken = providerToken
        return configuration
    }

    /// Houby's store page with the same tokens, for the Mac.
    static let storeURL = URL(string: "https://apps.apple.com/app/id\(houbyAppID)?pt=\(providerToken)&ct=\(campaignToken)&mt=8")!

    /// Whether the one-time card belongs on a spot's forecast: a good window (the bite alerts'
    /// default "Strong bite" bar) is on screen, the app was started at least 20 times, the
    /// welcome screen is behind the angler, and the card was never dismissed or tapped.
    static func offersOnSpot(windowIndex: Double?, launches: Int, didOnboard: Bool, done: Bool) -> Bool {
        guard let windowIndex, !done, didOnboard else { return false }
        return launches >= minimumLaunches && windowIndex >= goodWindowIndex
    }

    /// `-BCHoubyAnyWindow YES` lets any window count as good in Debug builds (UI checks on
    /// days without a strong bite).
    private static var goodWindowIndex: Double {
        #if DEBUG
        if UserDefaults.standard.bool(forKey: "BCHoubyAnyWindow") { return 0 }
        #endif
        return BiteAlerts.defaultThreshold
    }

    /// Counts one start of the app.
    static func recordLaunch(in defaults: UserDefaults = .standard) {
        defaults.set(defaults.integer(forKey: launchCountKey) + 1, forKey: launchCountKey)
    }
}

extension View {
    /// Houby in the App Store: the sheet inside the app, or on a Mac, where that sheet does
    /// nothing, its page in the App Store app.
    func houbyStorePage(isPresented: Binding<Bool>) -> some View {
        #if targetEnvironment(macCatalyst)
        onChange(of: isPresented.wrappedValue) { _, shown in
            guard shown else { return }
            isPresented.wrappedValue = false
            UIApplication.shared.open(CrossPromo.storeURL)
        }
        #else
        appStoreOverlay(isPresented: isPresented) { CrossPromo.overlayConfiguration }
        #endif
    }
}

/// The Houby card: its forest picture, then its icon, name and one line. Tapping it calls
/// `onOpen`; with `onDismiss` set, a close button on the picture hides it for good.
/// It fills its container edge to edge.
struct HoubyPromoCard: View {
    let onOpen: () -> Void
    var onDismiss: (() -> Void)? = nil
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        Button(action: onOpen) {
            VStack(spacing: 0) {
                // The mushroom stands low in the picture: a wide card cuts the treetops, not it.
                Color.clear
                    .frame(height: 140)
                    .overlay(alignment: .bottom) {
                        Image("Houby/art").resizable().scaledToFill()
                    }
                    .clipped()
                let row = typeSize.isAccessibilitySize
                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(spacing: 12))
                row {
                    HoubyIcon()
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: "Houby")
                            .font(.headline)
                            .foregroundStyle(.primary)
                        Text("Mushroom forecast for forests near you")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Text(verbatim: "App Store")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .fixedSize()
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(Color(red: 0.07, green: 0.42, blue: 0.24), in: .capsule)
                }
                .multilineTextAlignment(.leading)
                .padding(12)
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: "Houby"))
        .accessibilityValue(Text("Mushroom forecast for forests near you"))
        .accessibilityHint(Text("Shows Houby in the App Store"))
        .accessibilityAddTraits(.isButton)
        .overlay(alignment: .topTrailing) {
            if let onDismiss {
                Button(action: onDismiss) {
                    Image(systemName: "xmark")
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 30, height: 30)
                        .background(.black.opacity(0.55), in: .circle)
                        .frame(width: 44, height: 44)
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Hide"))
            }
        }
    }
}

/// Houby's own icon, as the App Store shows it.
private struct HoubyIcon: View {
    @ScaledMetric(relativeTo: .headline) private var side: CGFloat = 52

    var body: some View {
        Image("Houby/icon")
            .resizable()
            .frame(width: side, height: side)
            .clipShape(.rect(cornerRadius: side * 0.225, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// The one-time card on a spot's forecast, with its heading.
struct HoubySpotPromo: View {
    let onOpen: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            CardHeader(title: "More from the developer")
            HoubyPromoCard(onOpen: onOpen, onDismiss: onDismiss)
                .card(padding: 0)
                .clipShape(.rect(cornerRadius: Theme.cardRadius, style: .continuous))
        }
        .transition(.opacity)
    }
}
