import StoreKit
import SwiftData
import SwiftUI

struct SettingsView: View {
    @Environment(EntitlementManager.self) private var entitlements
    @Environment(PressureSampler.self) private var sampler
    @Environment(AppRouter.self) private var router
    @State private var showPaywall = false
    @State private var showOfferCode = false
    /// Sampling itself is started and stopped by `RootView`, which observes the same key.
    @AppStorage(PressureSampler.enabledKey) private var livePressure = false
    @AppStorage(ForecastService.lastPrefetchKey) private var lastPrefetch = 0.0
    @State private var downloading = false
    @State private var downloadResult: String?
    @AppStorage(BiteAlerts.enabledKey) private var alertsOn = false
    @AppStorage(BiteAlerts.thresholdKey) private var alertThreshold = BiteAlerts.defaultThreshold
    /// iOS refused notifications: the toggle goes back off and the footer says where to allow them.
    @State private var alertsDenied = false
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage(TripSharing.enabledKey) private var sharingOn = false
    /// Set while the server may hold trips from this phone, also when they were deleted from the log.
    @AppStorage(TripSharing.anglerKey) private var sharingID: String?
    @AppStorage(UsageCounts.key) private var sharesUsageCounts = false
    @Query private var allTrips: [Trip]
    @State private var deletingShared = false
    @State private var deleteFailed = false
    @State private var showHouby = false
    @AppStorage(CrossPromo.promoDoneKey) private var houbyPromoDone = false

    var body: some View {
        NavigationStack {
            List {
                Section {
                    if entitlements.isPro {
                        ProActiveCard()
                    } else {
                        ProBannerCard { showPaywall = true }
                    }
                }
                .listRowInsets(EdgeInsets())
                .listRowBackground(Color.clear)

                Section {
                    Toggle("Bite alerts", isOn: $alertsOn)
                    if alertsOn {
                        Picker("Alert me for", selection: $alertThreshold) {
                            Text("Above average (50+)").tag(50.0)
                            Text("Strong bite (65+)").tag(65.0)
                        }
                    }
                } footer: {
                    if alertsDenied {
                        Text("Notifications are off for BiteCurve. Allow them in the Settings app to get bite alerts.")
                    } else {
                        Text("A notification an hour before a good window at one of your spots, and the evening before a good day. Worked out on this device from the saved forecasts.")
                    }
                }
                .listRowBackground(Theme.card)
                .onChange(of: alertsOn) { _, on in
                    Task {
                        if on {
                            // Refused: the toggle goes back off (which runs this again with
                            // `on == false`, so the note is only cleared on a success).
                            if await BiteAlerts.requestPermission() {
                                alertsDenied = false
                            } else {
                                alertsDenied = true
                                alertsOn = false
                                return
                            }
                        }
                        await BiteAlerts.reschedule()
                    }
                }
                .onChange(of: alertThreshold) { Task { await BiteAlerts.reschedule() } }

                Section {
                    Toggle("Live pressure from my phone", isOn: $livePressure)
                        .disabled(!sampler.isAvailable)
                    if let hPa = sampler.latestHPa {
                        LabeledContent("Station pressure", value: Measurement(value: hPa, unit: UnitPressure.hectopascals).formatted(.measurement(width: .abbreviated, usage: .asProvided, numberFormatStyle: .number.precision(.fractionLength(1)))))
                    }
                } footer: {
                    if sampler.isAvailable {
                        Text("Samples are stored on this device only, while the app is open, and deleted after three days. During a trip they replace the forecast pressure trend at that spot.")
                    } else {
                        Text("This device has no barometer.")
                    }
                }
                .listRowBackground(Theme.card)

                Section {
                    Toggle("Share my catches", isOn: $sharingOn)
                    if sharingOn || sharingID != nil {
                        LabeledContent("Trips shared", value: "\(TripSharing.sharedCount(in: allTrips))")
                        Button(role: .destructive) {
                            deletingShared = true
                            Task {
                                deleteFailed = !(await TripSharing.deleteShared())
                                deletingShared = false
                            }
                        } label: {
                            if deletingShared {
                                HStack {
                                    ProgressView()
                                    Text("Delete what I shared")
                                }
                            } else {
                                Text("Delete what I shared")
                            }
                        }
                        .disabled(deletingShared)
                    }
                } footer: {
                    Text("Off unless you switch it on. Helps tune the forecast to real catches. For each finished trip it sends, without your name or an account: the area as a 5 km square, the month, the water and fish, and for each hour the number of fish and the forecast factors. Never the spot, its name, the date or your notes. Deleting removes it from the server and switches sharing off.")
                    + Text(verbatim: " ") + Text("Trips already in your log are sent too.")
                }
                .listRowBackground(Theme.card)
                .onChange(of: sharingOn) { _, on in
                    if on { Task { await TripSharing.sendPending() } }
                }
                .alert("Could not reach the server. Nothing was deleted.", isPresented: $deleteFailed) {
                    Button("OK", role: .cancel) {}
                }

                Section {
                    Toggle("Share anonymous usage counts", isOn: Binding(get: { sharesUsageCounts }, set: { UsageCounts.choose($0) }))
                        .accessibilityIdentifier("UsageCountsToggle")
                        .onAppear { UsageCounts.keepWhatTheSwitchShows() }
                } footer: {
                    Text(UsageCounts.explanation)
                }
                .listRowBackground(Theme.card)

                Section {
                    Button {
                        downloading = true
                        Task {
                            let result = await OfflineStore.refresh()
                            downloadResult = String(localized: "Saved \(result.saved) of \(result.total) spots")
                            downloading = false
                        }
                    } label: {
                        if downloading {
                            HStack {
                                ProgressView()
                                Text("Downloading…")
                            }
                        } else {
                            Label("Download forecasts for all spots", systemImage: "arrow.down.circle")
                        }
                    }
                    .disabled(downloading)
                    if let downloadResult {
                        Text(verbatim: downloadResult).foregroundStyle(.secondary)
                    }
                    if lastPrefetch > 0 {
                        Text("Last download: \(Date(timeIntervalSince1970: lastPrefetch).formatted(.relative(presentation: .named)))")
                            .foregroundStyle(.secondary)
                    }
                } header: {
                    Text("Offline")
                } footer: {
                    Text("Forecasts for your spots are saved on this device and stay usable for about 10 days. Open the app or tap the button while you still have signal. With no saved forecast, the score uses sun, moon and tide only.")
                }
                .listRowBackground(Theme.card)

                Section {
                    NavigationLink("How the score works") { HowItWorksView() }
                    Button("Show welcome screen") { router.showWelcome = true }
                }
                .listRowBackground(Theme.card)

                Section {
                    HoubyPromoCard {
                        // Seen here, so the one-time card on a spot stays away.
                        houbyPromoDone = true
                        showHouby = true
                    }
                } header: {
                    Text("More from the developer")
                }
                .listRowBackground(Theme.card)

                Section {
                    Link("Rate BiteCurve", destination: Legal.writeReview)
                    Link("Send Feedback", destination: Legal.feedbackMail)
                    // An App Store offer code unlocks Pro like a purchase; EntitlementManager refreshes after.
                    Button("Redeem Offer Code") { showOfferCode = true }
                }
                .listRowBackground(Theme.card)

                Section {
                    Link("Support", destination: Legal.support)
                    Link("Privacy Policy", destination: Legal.privacy)
                    Link("Terms of Use", destination: Legal.terms)
                }
                .listRowBackground(Theme.card)
            }
            // On from a restored phone, or refused in iOS Settings since: the switch alone would
            // promise alerts that never come. Again when coming back from iOS Settings.
            .task(id: scenePhase) {
                guard scenePhase == .active else { return }
                let wasAllowed = await BiteAlerts.isAuthorized()
                if wasAllowed {
                    alertsDenied = false
                } else if alertsOn {
                    // Asks only when iOS never asked on this phone.
                    let allowed = await BiteAlerts.requestPermission()
                    alertsDenied = !allowed
                    if allowed { await BiteAlerts.reschedule() }
                }
            }
            .frame(maxWidth: Theme.readableWidth)
            .frame(maxWidth: .infinity)
            .screenBackground()
            .tint(Theme.accent)
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { router.showSettings = false }
                }
            }
            .sheet(isPresented: $showPaywall) { PaywallView() }
            .offerCodeRedemption(isPresented: $showOfferCode) { _ in
                Task { await entitlements.refresh() }
            }
            .appStoreOverlay(isPresented: $showHouby) { CrossPromo.overlayConfiguration }
        }
    }
}

private struct ProBannerCard: View {
    let onSeePlans: () -> Void

    private static let symbols = ["chart.xyaxis.line", "water.waves", "fish.fill", "calendar"]

    var body: some View {
        VStack(alignment: .leading, spacing: Theme.gap) {
            HStack(spacing: 10) {
                Image(systemName: "fish.fill")
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(Theme.accent)
                    .accessibilityHidden(true)
                Text("BiteCurve Pro")
                    .font(.title3.bold())
                    .foregroundStyle(.white)
            }

            Text("Hourly bite curve, tide curve, expected catch tuned to your log, 10-day outlook and unlimited spots.")
                .font(.subheadline)
                .foregroundStyle(.white.opacity(0.85))
                .fixedSize(horizontal: false, vertical: true)

            HStack(spacing: 12) {
                ForEach(Self.symbols, id: \.self) { symbol in
                    Image(systemName: symbol)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.accent)
                        .frame(width: 36, height: 36)
                        .background(.white.opacity(0.1), in: .rect(cornerRadius: Theme.wellRadius, style: .continuous))
                }
            }
            // Decoration with fixed tiles: at the accessibility sizes the icons ran into each other.
            .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            .accessibilityHidden(true)

            Button(action: onSeePlans) {
                Text("See Pro plans")
                    .font(.headline)
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .foregroundStyle(BiteScale.onSolid)
            .tint(Theme.accent)
        }
        .padding(Theme.cardPadding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.deepWater, in: .rect(cornerRadius: Theme.cardRadius, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: Theme.cardRadius, style: .continuous)
                .strokeBorder(Theme.stroke, lineWidth: 1)
        )
    }
}

private struct ProActiveCard: View {
    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "checkmark.seal.fill")
                .font(.title3)
                .foregroundStyle(Theme.accent)
                .accessibilityHidden(true)
            Text("Pro is active")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.primary)
        }
        .card()
    }
}

/// `.presentationSizing(.page)` where the system has it (iOS 18); the default sheet before.
private struct PageSizedSheet: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content.presentationSizing(.page)
        } else {
            content
        }
    }
}

struct PaywallView: View {
    @Environment(EntitlementManager.self) private var entitlements
    @Environment(\.dismiss) private var dismiss
    @State private var loadFailed = false
    @State private var attempt = 0

    var body: some View {
        Group {
            if loadFailed {
                VStack(spacing: 16) {
                    Spacer()
                    Image(systemName: "fish")
                        .font(.largeTitle)
                        .foregroundStyle(Theme.accent)
                        .accessibilityHidden(true)
                    Text("BiteCurve Pro").font(.title2.bold())
                    Text("Could not load subscription plans.")
                        .multilineTextAlignment(.center)
                        .foregroundStyle(.secondary)
                    Button("Try Again") {
                        loadFailed = false
                        attempt += 1
                    }
                    .buttonStyle(.borderedProminent)
                    .foregroundStyle(BiteScale.onSolid)
                    .tint(Theme.accent)
                    Button("Restore Purchases") {
                        UsageCounts.record(.restoreStarted)
                        Task {
                            try? await AppStore.sync()
                            await entitlements.refresh()
                            if entitlements.isPro { dismiss() }
                        }
                    }
                    Spacer()
                    HStack(spacing: 16) {
                        Link("Terms of Use", destination: Legal.terms)
                        Link("Privacy Policy", destination: Legal.privacy)
                    }
                    .font(.footnote)
                }
                .padding()
                .frame(maxWidth: Theme.readableWidth)
                .frame(maxWidth: .infinity)
            } else {
                SubscriptionStoreView(productIDs: EntitlementManager.subscriptionIDs) {
                    VStack(spacing: 8) {
                        Image(systemName: "fish")
                            .font(.largeTitle)
                            .foregroundStyle(Theme.accent)
                            .accessibilityHidden(true)
                        // Resolved here, in the app's language: inside the store view the locale is
                        // the App Store storefront's, so a plain key came out in English.
                        Text(verbatim: String(localized: "BiteCurve Pro")).font(.title2.bold())
                        // Scannable rows instead of a paragraph.
                        VStack(alignment: .leading, spacing: 10) {
                            ProBenefit(symbol: "chart.xyaxis.line", text: String(localized: "Hourly bite and tide curves"))
                            ProBenefit(symbol: "calendar", text: String(localized: "10-day outlook for every spot"))
                            ProBenefit(symbol: "fish.fill", text: String(localized: "Expected catch tuned to your log"))
                            ProBenefit(symbol: "mappin.and.ellipse", text: String(localized: "Unlimited spots"))
                        }
                        .padding(.top, 6)
                    }
                    .padding()
                    .frame(maxWidth: Theme.readableWidth)
                }
                .id(attempt)
                .backgroundStyle(Theme.card)
                .tint(Theme.accent)
                .scrollContentBackground(.hidden)
                .storeButton(.visible, for: .restorePurchases)
                // Required on auto-renewable subscription paywalls (App Review 3.1.2).
                .subscriptionStorePolicyDestination(url: Legal.privacy, for: .privacyPolicy)
                .subscriptionStorePolicyDestination(url: Legal.terms, for: .termsOfService)
                .onInAppPurchaseStart { _ in UsageCounts.record(.purchaseStarted) }
                .onInAppPurchaseCompletion { _, result in
                    EntitlementManager.countPurchase(result)
                    await entitlements.refresh()
                    if entitlements.isPro { dismiss() }
                }
            }
        }
        .tint(Theme.accent)
        .background(Theme.background.ignoresSafeArea())
        // A page-sized sheet on iPad, so every plan shows above the purchase button.
        // An iPhone sheet is full height either way.
        .modifier(PageSizedSheet())
        .task(id: attempt) {
            await verifyProductsLoad()
            guard !Task.isCancelled else { return }
            // Ownership first (Houby's subscription counts too): an owner never saw an offer.
            await entitlements.refresh()
            if !Task.isCancelled, !entitlements.isPro { UsageCounts.record(loadFailed ? .plansLoadFailed : .paywallShown) }
        }
    }

    private func verifyProductsLoad() async {
        loadFailed = false
        let loaded = await withTaskGroup(of: Bool.self) { group in
            group.addTask {
                guard let products = try? await Product.products(for: EntitlementManager.subscriptionIDs) else {
                    return false
                }
                return !products.isEmpty
            }
            group.addTask {
                do {
                    try await Task.sleep(for: .seconds(15))
                    return false
                } catch {
                    return true
                }
            }
            let first = await group.next() ?? false
            group.cancelAll()
            return first
        }
        if !Task.isCancelled && !loaded {
            loadFailed = true
        }
    }
}

/// One line of what Pro adds, on the paywall. Text is resolved by the caller (see PaywallView).
private struct ProBenefit: View {
    let symbol: String
    let text: String

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: symbol)
                .font(.body.weight(.semibold))
                .foregroundStyle(Theme.accent)
                .frame(width: 26)
                .accessibilityHidden(true)
            Text(verbatim: text)
                .font(.body.weight(.medium))
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct HowItWorksView: View {
    var body: some View {
        List {
            Section {
                Text("The bite index combines light, water temperature, wind, pressure trend, moon position and tide into a 0–100 score. 50 is neutral. It is an estimate, not a guarantee.")
            }
            .listRowBackground(Theme.card)

            Section("What the evidence supports") {
                Text("Low light at dawn and dusk, suitable water temperature and moderate wind have the best support in fisheries studies, so they carry the most weight.")
                Text("Barometric pressure is used only as a sign of passing weather fronts. Studies have not shown that pressure itself makes fish feed.")
                Text("Solunar tables failed to predict trout catch rates in a six-year study and showed modest effects for muskellunge. The moon gets a small weight.")
            }
            .listRowBackground(Theme.card)

            Section("Weights") {
                Text("The starting weights are estimates. Your trip log, blank trips included, already scales the expected catch at each spot. Tuning the weights themselves to your waters is not built yet.")
            }
            .listRowBackground(Theme.card)
        }
        .frame(maxWidth: Theme.readableWidth)
        .frame(maxWidth: .infinity)
        .screenBackground()
        .navigationTitle("How the score works")
        // Inline like the other pushed screens: as a large title it was cut off in about
        // twenty languages on a small iPhone.
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.hidden, for: .tabBar)
    }
}

/// Legal pages linked from Settings and the paywall. The same privacy URL goes
/// in App Store Connect; terms are Apple's standard EULA.
enum Legal {
    static let appStoreID = "6834430484"
    /// The App Store page with a campaign token, sent along with shared pictures.
    static let shareURL = URL(string: "https://apps.apple.com/app/id\(appStoreID)?pt=127464313&ct=share")!
    /// The short form printed on the shared pictures.
    static let shortStoreLink = "apps.apple.com/app/id\(appStoreID)"
    static let writeReview = URL(string: "https://apps.apple.com/app/id\(appStoreID)?action=write-review")!
    static let feedbackAddress = "dautovri@outlook.com"

    /// A mail the user sends from Mail: the app and OS versions and nothing else.
    @MainActor
    static var feedbackMail: URL {
        let info = Bundle.main.infoDictionary
        let version = "\(info?["CFBundleShortVersionString"] as? String ?? "–") (\(info?["CFBundleVersion"] as? String ?? "–"))"
        var components = URLComponents()
        components.scheme = "mailto"
        components.path = feedbackAddress
        components.queryItems = [
            URLQueryItem(name: "subject", value: "BiteCurve feedback"),
            URLQueryItem(name: "body", value: "\n\n—\nBiteCurve \(version)\n\(UIDevice.current.systemName) \(UIDevice.current.systemVersion)"),
        ]
        // URLComponents leaves "+" alone, which Mail reads as a space.
        components.percentEncodedQuery = components.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        return components.url!
    }

    static let support = URL(string: "https://apps.dautov.dev/bitecurve/")!
    static let privacy = URL(string: "https://apps.dautov.dev/bitecurve/privacy/")!
    static let terms = URL(string: "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/")!
}
