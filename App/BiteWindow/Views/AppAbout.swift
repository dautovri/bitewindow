// AppAbout.swift — the About rows every portfolio app shows: share, rate, feedback, support, privacy,
// terms, our other apps, and the version. iOS 17 / macOS 14 / tvOS 17 / visionOS 1, no dependencies.
//
// The original is app-events/clients/about/AppAbout.swift. Don't edit a copy: change the original and
// run install.py again. Its texts are in AppAbout.xcstrings, cut to the languages the app ships.
//
// iPhone, iPad, Mac, Vision Pro, inside a `List` or `Form`:
//     AppAboutSections(about: .app) { UsageCounts.record(.shareOpened) }
// Apple TV, which has no browser, Mail or share sheet (codes to scan with a phone):
//     AppAboutCodes(about: .app)       in a settings page
//     AppAboutButton(about: .app)      a button that opens them full screen

import SwiftUI
#if canImport(CoreImage)
import CoreImage.CIFilterBuiltins
#endif

/// What the About rows need to know about an app. Each app has one, as `static let app`.
struct AppAbout: Sendable {
    var name: String
    var appStoreID: String
    var support: URL
    var privacy: URL
    var terms: URL = AppAbout.appleTerms
    /// True for an app that is only in the Mac App Store.
    var isMacOnly = false
    /// False where a rating is not possible, as in an App Clip.
    var canRate = true
    /// Added to a feedback mail after the system version, such as the hardware model. Say so next to the row.
    var device: String?
    /// Where the texts are; only an app with its own language switch needs another bundle.
    var bundle: Bundle = .main

    static let feedbackAddress = "dautovri@outlook.com"
    /// Apple's standard licence agreement, for apps without terms of their own.
    static let appleTerms = URL(string: "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/")!
    static let otherApps = URL(string: "https://apps.apple.com/developer/id1795335473")!

    /// The App Store page with the campaign App Analytics counts downloads under.
    /// - Parameter place: where the link was shared from: `share` (About), `result`, `pdf-footer`, …
    func storeLink(place: String = "share") -> URL {
        URL(string: "https://apps.apple.com/app/id\(appStoreID)?pt=127464313&ct=\(place)&mt=\(isMacOnly ? 12 : 8)")!
    }

    /// The App Store page, opened on "Write a Review".
    var writeReview: URL {
        #if os(macOS)
        URL(string: "macappstore://apps.apple.com/app/id\(appStoreID)?action=write-review")!
        #else
        URL(string: "https://apps.apple.com/app/id\(appStoreID)?action=write-review")!
        #endif
    }

    /// A mail the person sends from Mail: the app and system versions, all of it readable before sending.
    func feedbackMail(version: String = AppAbout.version, system: String) -> URL {
        var components = URLComponents()
        components.scheme = "mailto"
        components.path = Self.feedbackAddress
        components.queryItems = [
            URLQueryItem(name: "subject", value: "\(name) feedback"),
            URLQueryItem(name: "body", value: "\n\n—\n\(name) \(version)\n\(system)" + (device.map { " · \($0)" } ?? "")),
        ]
        // URLComponents leaves "+" alone, which Mail reads as a space.
        components.percentEncodedQuery = components.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        return components.url!
    }

    /// "1.4.0 (23)", from the bundle.
    static var version: String {
        let info = Bundle.main.infoDictionary
        return "\(info?["CFBundleShortVersionString"] as? String ?? "?") (\(info?["CFBundleVersion"] as? String ?? "?"))"
    }

    @MainActor static var system: String {
        let version = ProcessInfo.processInfo.operatingSystemVersion
        #if os(macOS) || targetEnvironment(macCatalyst)
        let name = "macOS"
        #elseif os(tvOS)
        let name = "tvOS"
        #elseif os(visionOS)
        let name = "visionOS"
        #else
        let name = ProcessInfo.processInfo.isiOSAppOnMac ? "macOS" : UIDevice.current.systemName
        #endif
        return "\(name) \(version.majorVersion).\(version.minorVersion).\(version.patchVersion)"
    }

    /// A text from AppAbout.xcstrings.
    func text(_ key: String) -> String {
        bundle.localizedString(forKey: key, value: key, table: "AppAbout")
    }

    /// The same for a text that names the app: "Share %@".
    func named(_ key: String) -> String {
        text(key).replacingOccurrences(of: "%@", with: name)
    }
}

#if !os(tvOS)
/// The About rows, as sections of the app's `List` or `Form`.
struct AppAboutSections: View {
    let about: AppAbout
    /// Called when the share sheet is opened; what is picked there is not known.
    var onShare: () -> Void = {}

    var body: some View {
        AppAboutContactSection(about: about, onShare: onShare)
        AppAboutLegalSection(about: about)
    }
}

/// Share, rate, feedback and support.
struct AppAboutContactSection: View {
    let about: AppAbout
    var footer: Text?
    var onShare: () -> Void = {}

    @Environment(\.openURL) private var openURL
    @State private var showsNoMail = false

    var body: some View {
        Section {
            // No preview of our own: the system loads the App Store card, with the app's icon.
            ShareLink(item: about.storeLink()) {
                AppAboutLabel(title: about.named("Share %@"), symbol: "square.and.arrow.up")
            }
            .buttonStyle(AppAboutReportingButtonStyle(onPress: onShare))
            .accessibilityIdentifier("about.share")
            if about.canRate {
                Link(destination: about.writeReview) {
                    AppAboutLabel(title: about.named("Rate %@"), symbol: "star")
                }
                .accessibilityIdentifier("about.rate")
            }
            Button(action: sendFeedback) {
                AppAboutLabel(title: about.text("Send Feedback"), symbol: "envelope")
            }
            .appAboutRowStyle()
            .accessibilityIdentifier("about.feedback")
            // On the row: a List can spread what is put on a Section over all its rows.
            .alert(about.text("No Mail App"), isPresented: $showsNoMail) {
                Button(about.text("OK"), role: .cancel) {}
            } message: {
                Text(verbatim: about.text("Write to %@.").replacingOccurrences(of: "%@", with: AppAbout.feedbackAddress))
            }
            Link(destination: about.support) {
                AppAboutLabel(title: about.text("Support"), symbol: "questionmark.circle")
            }
            .accessibilityIdentifier("about.support")
        } footer: {
            footer
        }
    }

    /// Without a mail app a `mailto:` link does nothing at all, so the address is shown instead.
    private func sendFeedback() {
        openURL(about.feedbackMail(system: AppAbout.system)) { accepted in
            if !accepted { showsNoMail = true }
        }
    }
}

/// Privacy, terms, our other apps and the version.
struct AppAboutLegalSection: View {
    let about: AppAbout
    var footer: Text?

    var body: some View {
        Section {
            Link(destination: about.privacy) {
                AppAboutLabel(title: about.text("Privacy Policy"), symbol: "hand.raised")
            }
            .accessibilityIdentifier("about.privacy")
            Link(destination: about.terms) {
                AppAboutLabel(title: about.text("Terms of Use"), symbol: "doc.text")
            }
            .accessibilityIdentifier("about.terms")
            Link(destination: AppAbout.otherApps) {
                AppAboutLabel(title: about.text("More Apps"), symbol: "square.grid.2x2")
            }
            .accessibilityIdentifier("about.more-apps")
            LabeledContent {
                Text(verbatim: AppAbout.version).textSelection(.enabled)
            } label: {
                AppAboutLabel(title: about.text("Version"), symbol: "info.circle")
            }
            .accessibilityIdentifier("about.version")
        } footer: {
            if let footer { footer.frame(maxWidth: .infinity) }
        }
    }
}

/// One row: the title in the text colour, the symbol in the app's tint. A plain label in a link or a
/// button would be tinted whole, and differently for each.
struct AppAboutLabel: View {
    let title: String
    let symbol: String

    var body: some View {
        Label {
            Text(verbatim: title).foregroundStyle(Color.primary)
        } icon: {
            Image(systemName: symbol).foregroundStyle(.tint).frame(minWidth: 20)
        }
    }
}

/// `ShareLink` says nothing when it is pressed. This reports the press and then lets it do its work,
/// also when VoiceOver or a keyboard pressed it, which a tap gesture on top would miss.
private struct AppAboutReportingButtonStyle: PrimitiveButtonStyle {
    let onPress: () -> Void

    func makeBody(configuration: Configuration) -> some View {
        Button {
            onPress()
            configuration.trigger()
        } label: {
            configuration.label
        }
        .appAboutRowStyle()
    }
}

private extension View {
    /// A Mac form draws a button with a border and a link without one; the rows should look alike.
    @ViewBuilder func appAboutRowStyle() -> some View {
        #if os(macOS)
        buttonStyle(.plain)
        #else
        self
        #endif
    }
}
#else
/// "About", for a screen without room for the codes: opens them on a screen of their own.
struct AppAboutButton: View {
    let about: AppAbout
    @State private var showsCodes = false

    var body: some View {
        Button(about.text("About"), systemImage: "info.circle") { showsCodes = true }
            .accessibilityIdentifier("about.open")
            .fullScreenCover(isPresented: $showsCodes) {
                VStack(spacing: 60) {
                    AppAboutCodes(about: about, side: 280)
                    Button(about.text("OK")) { showsCodes = false }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(.black)
                .environment(\.colorScheme, .dark)
            }
    }
}

/// The links as codes to scan with a phone, and the version.
struct AppAboutCodes: View {
    let about: AppAbout
    var side: CGFloat = 200

    var body: some View {
        VStack(spacing: 24) {
            HStack(alignment: .top, spacing: 50) {
                AppAboutCode(title: about.named("Share %@"), url: about.storeLink(), side: side)
                AppAboutCode(title: about.text("Support"), url: about.support, side: side)
                AppAboutCode(title: about.text("Privacy Policy"), url: about.privacy, side: side)
                AppAboutCode(title: about.text("Terms of Use"), url: about.terms, side: side)
            }
            Text(verbatim: "\(about.name) \(AppAbout.version)")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }
}

struct AppAboutCode: View {
    let title: String
    let url: URL
    var side: CGFloat = 200
    @State private var image: CGImage?

    var body: some View {
        VStack(spacing: 10) {
            Group {
                if let image {
                    let crisp = Self.crispSide(modules: image.width / Self.scale, atMost: side)
                    Image(decorative: image, scale: 1).interpolation(.none).resizable()
                        .frame(width: crisp, height: crisp)
                } else {
                    Color.clear
                }
            }
            .frame(width: side, height: side)
            .padding(14)
            .background(.white, in: .rect(cornerRadius: 14))
            Text(verbatim: title)
                .font(.caption)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .frame(width: side + 60)
            // For a phone without a camera at hand, and for VoiceOver.
            Text(verbatim: address)
                .font(.caption2)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .lineLimit(3)
                .minimumScaleFactor(0.7)
                .frame(width: side + 60)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: title))
        .accessibilityValue(Text(verbatim: address))
        .task(id: url) { image = Self.code(for: url) }
    }

    /// The address without what nobody types: the scheme and the campaign.
    private var address: String {
        ((url.host() ?? "") + url.path()).trimmingCharacters(in: ["/"])
    }

    /// Pixels per module in `code(for:)`.
    private static let scale = 8

    /// The largest side up to `side` that gives every module the same whole number of points.
    static func crispSide(modules: Int, atMost side: CGFloat) -> CGFloat {
        guard modules > 0 else { return side }
        return CGFloat(modules) * max((side / CGFloat(modules)).rounded(.down), 1)
    }

    static func code(for url: URL) -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(url.absoluteString.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage?.transformed(by: CGAffineTransform(scaleX: CGFloat(scale), y: CGFloat(scale))) else { return nil }
        return CIContext().createCGImage(output, from: output.extent)
    }
}
#endif
