import BackgroundTasks
import BiteCore
import SQLite3
import StoreKit
import SwiftData
import SwiftUI
import os

@main
struct BiteWindowApp: App {
    /// True while the app only hosts unit tests. It then shows nothing and stays away from
    /// StoreKit: the first contact fixes the process to Apple's sandbox, and the tests'
    /// purchases in their local store would wait for an Apple Account for good.
    static let isHostingTests = ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil

    @UIApplicationDelegateAdaptor private var appDelegate: AppDelegate
    @State private var entitlements = EntitlementManager(listens: !BiteWindowApp.isHostingTests)
    @State private var sampler = PressureSampler()
    @State private var storeIsOpen = OfflineStore.isOpen

    init() {
        // Before anything that leaves a trace of an install in use.
        if !Self.isHostingTests { UsageCounts.start(wasUsedBefore: UsageCounts.hasEarlierTraces()) }
    }

    var body: some Scene {
        WindowGroup {
            Group {
                if Self.isHostingTests {
                    Color.clear
                } else if storeIsOpen {
                    RootView()
                        .ageCheck()
                } else {
                    StoreUnavailableView { storeIsOpen = OfflineStore.isOpen }
                }
            }
                .environment(entitlements)
                .environment(sampler)
        }
        #if targetEnvironment(macCatalyst)
        .commands { MacCommands() }
        #endif
        .modelContainer(OfflineStore.container)
        .backgroundTask(.appRefresh(OfflineStore.refreshTaskID)) {
            OfflineStore.scheduleBackgroundRefresh()
            _ = await OfflineStore.refresh()
        }
    }
}

/// Sets up notification handling at launch, before any notification action can arrive.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        MainActor.assumeIsolated { NotificationHandler.install() }
        #if DEBUG && targetEnvironment(macCatalyst)
        MainActor.assumeIsolated { MacHiddenRun.startIfAsked() }
        #endif
        return true
    }

    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        MainActor.assumeIsolated {
            // Asked without a window (early at launch): the screen the app's scene is on.
            let scene = window?.windowScene ?? application.connectedScenes.lazy.compactMap { $0 as? UIWindowScene }.first
            guard let screen = scene?.screen else { return .portrait }
            return ScreenRotation.orientations(forScreen: screen.bounds.size)
        }
    }
}

/// Portrait on a phone-sized screen, as the app always was. A screen as big as a small tablet
/// (the inner screen of an unfolded iPhone Duo) turns with the device, so the app fills it.
enum ScreenRotation {
    /// The short side, in points, from which a screen turns: the Duo's outer screen is 466,
    /// its inner screen 669, the largest iPhone 440.
    static let minimumShortSide: CGFloat = 600

    static func orientations(forScreen size: CGSize) -> UIInterfaceOrientationMask {
        #if DEBUG
        // `-BCTurnAnyScreen YES` turns on a phone too: an iPhone Pro Max on its side is a
        // regular-width window, so UI tests can switch between one column and two, as folding does.
        if UserDefaults.standard.bool(forKey: "BCTurnAnyScreen") { return .allButUpsideDown }
        #endif
        return min(size.width, size.height) >= minimumShortSide ? .all : .portrait
    }

    /// Has UIKit read the orientations again, after the app moved to the other screen.
    @MainActor static func refresh() {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows {
                window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            }
        }
    }
}

/// Keeps every spot's forecast saved on the device for use without signal.
enum OfflineStore {
    /// Must match `BGTaskSchedulerPermittedIdentifiers` in project.yml.
    static let refreshTaskID = "com.dautovri.bitecurve.refresh"

    private static let storeLock = NSLock()
    nonisolated(unsafe) private static var opened: ModelContainer?

    /// The angler's spots and trips. While the store cannot be opened (`isOpen` is false) this is
    /// an empty one in memory, so background work finds nothing instead of crashing.
    static var container: ModelContainer { openIfNeeded() ?? placeholder }

    /// Whether the store is open; tries again when it was not.
    static var isOpen: Bool { openIfNeeded() != nil }

    private static func openIfNeeded() -> ModelContainer? {
        storeLock.withLock {
            if opened == nil { opened = open(ModelConfiguration(schema: Schema(versionedSchema: BiteSchemaV1.self))) }
            return opened
        }
    }

    private static let placeholder: ModelContainer = {
        let schema = Schema(versionedSchema: BiteSchemaV1.self)
        do {
            return try ModelContainer(for: schema, configurations: ModelConfiguration(schema: schema, isStoredInMemoryOnly: true))
        } catch {
            fatalError("Cannot open even an in-memory store: \(error)")
        }
    }()

    /// Opens the store through `BiteMigrationPlan`. A damaged file is moved aside, not deleted,
    /// and a fresh store is opened. After any other error (the phone not unlocked yet, no space, a
    /// failed migration) the file is left alone and this returns nil: the log is still in it.
    static func open(_ configuration: ModelConfiguration) -> ModelContainer? {
        func attempt() throws -> ModelContainer {
            try ModelContainer(for: Schema(versionedSchema: BiteSchemaV1.self), migrationPlan: BiteMigrationPlan.self,
                               configurations: configuration)
        }
        do {
            return try attempt()
        } catch {
            let damaged = isDamaged(configuration.url)
            Logger(subsystem: "com.dautovri.bitecurve", category: "store")
                .error("store could not be opened, damaged: \(damaged): \(error.localizedDescription, privacy: .public)")
            guard damaged else { return nil }
            moveStoreAside(configuration.url)
            return try? attempt()
        }
    }

    /// True only when SQLite itself says that the file is not a database or is corrupt.
    static func isDamaged(_ url: URL) -> Bool {
        var database: OpaquePointer?
        defer { sqlite3_close(database) }
        guard sqlite3_open_v2(url.path, &database, SQLITE_OPEN_READONLY, nil) == SQLITE_OK else { return false }
        var statement: OpaquePointer?
        defer { sqlite3_finalize(statement) }
        var code = sqlite3_prepare_v2(database, "PRAGMA quick_check(1)", -1, &statement, nil)
        if code == SQLITE_OK { code = sqlite3_step(statement) }
        if code == SQLITE_ROW { return sqlite3_column_text(statement, 0).map { String(cString: $0) } != "ok" }
        return code & 0xff == SQLITE_CORRUPT || code & 0xff == SQLITE_NOTADB
    }

    /// Renames the store and its journal files to `<name>.unreadable-<time>`.
    private static func moveStoreAside(_ url: URL) {
        let stamp = Int(Date().timeIntervalSince1970)
        for suffix in ["", "-shm", "-wal"] {
            let file = URL(fileURLWithPath: url.path + suffix)
            guard FileManager.default.fileExists(atPath: file.path) else { continue }
            try? FileManager.default.moveItem(at: file, to: URL(fileURLWithPath: file.path + ".unreadable-\(stamp)"))
        }
    }

    static func places() -> [ForecastService.Place] {
        let context = ModelContext(container)
        let spots = (try? context.fetch(FetchDescriptor<Spot>())) ?? []
        return spots.map { .init(latitude: $0.latitude, longitude: $0.longitude, isSalt: $0.isSalt) }
    }

    /// Downloads forecasts for all spots.
    static func refresh() async -> (saved: Int, total: Int) {
        // Alerts and widgets cover the days the current Pro state allows.
        await EntitlementManager.updateCachedPro()
        let all = places()
        let saved = await ForecastService.shared.prefetch(all)
        // Alerts and widgets follow the newest forecast the phone has.
        await BiteAlerts.reschedule()
        await WidgetSnapshotWriter.update()
        return (saved, all.count)
    }

    /// Asks iOS for a background refresh in about six hours. iOS decides when
    /// (and whether) it runs; opening the app with signal is the reliable path.
    static func scheduleBackgroundRefresh() {
        let request = BGAppRefreshTaskRequest(identifier: refreshTaskID)
        request.earliestBeginDate = Date().addingTimeInterval(6 * 3600)
        try? BGTaskScheduler.shared.submit(request)
    }
}

/// In place of the app while the spots and trips on the phone cannot be read, instead of an empty
/// log that looks as if they were gone. The text is the system's own.
private struct StoreUnavailableView: View {
    let retry: () -> Void
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        ContentUnavailableView {
            Label {
                Text(verbatim: CocoaError(.fileReadUnknown).localizedDescription)
            } icon: {
                Image(systemName: "exclamationmark.triangle")
            }
        } actions: {
            Button("Try Again", action: retry)
                .buttonStyle(.borderedProminent)
                .foregroundStyle(BiteScale.onSolid)
                .tint(Theme.accent)
        }
        .background(Theme.background.ignoresSafeArea())
        // A launch before the phone was first unlocked can read the store by now.
        .onChange(of: scenePhase, initial: true) { _, phase in
            if phase == .active { retry() }
        }
    }
}

/// Moves the user between tabs from anywhere (the welcome screen, the first saved spot).
@MainActor
@Observable
final class AppRouter {
    /// Tab tags. The map comes first: a water is found and judged there.
    enum Tab { static let map = 0, forecast = 1, log = 2, settings = 3 }
    enum MapRequest: Equatable { case locate, search, sample(SampleWater) }
    var selectedTab = Tab.map
    /// A spot the Forecast tab should open (from the map's card); it clears it when done.
    var openSpotID: UUID?
    /// Set to show the welcome screen again (Settings).
    var showWelcome = false
    /// The welcome screen is up.
    var isWelcomeUp = false
    /// Set by the gear button on each tab.
    var showSettings = false
    /// Something the Map tab should do as soon as it is in front; it clears it when done.
    var mapRequest: MapRequest?
    /// The fish guide, open at the list or at one fish.
    var guide: GuideRequest?
    /// A water's details are up as a sheet (a narrow or low map), and the way to close it.
    @ObservationIgnored var closeMapSheet: (() -> Void)?
}

struct RootView: View {
    @Environment(PressureSampler.self) private var sampler
    @Environment(EntitlementManager.self) private var entitlements
    @State private var router = AppRouter()
    /// Set once the welcome screen was answered (or was never needed).
    @AppStorage("didOnboard") private var didOnboard = false
    @State private var showWelcome = false
    @Environment(\.modelContext) private var modelContext
    @Environment(\.scenePhase) private var scenePhase
    /// The window's real width class: the tab bar is forced compact, the screens are not.
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.openURL) private var openURL
    @Environment(\.purchase) private var purchase
    @AppStorage(PressureSampler.enabledKey) private var livePressure = false
    @AppStorage(ForecastService.lastPrefetchKey) private var lastPrefetch = 0.0

    var body: some View {
        @Bindable var router = router
        TabView(selection: $router.selectedTab) {
            WaterMapView()
                .environment(\.horizontalSizeClass, sizeClass)
                .tabItem { Label("Map", systemImage: "map") }
                .tag(AppRouter.Tab.map)
            SpotsView(onAddSpot: { router.selectedTab = AppRouter.Tab.map })
                .environment(\.horizontalSizeClass, sizeClass)
                .tabItem { Label("Spots", systemImage: "list.bullet") }
                .tag(AppRouter.Tab.forecast)
            LogView()
                .environment(\.horizontalSizeClass, sizeClass)
                .tabItem { Label("Journal", systemImage: "book") }
                .tag(AppRouter.Tab.log)
        }
        // Compact here puts Map / Spots / Journal at the bottom on iPad too, as on iPhone,
        // instead of the iPad's tab bar at the top.
        .environment(\.horizontalSizeClass, .compact)
        // Settings are not a tab: the gear on each tab opens them here.
        #if targetEnvironment(macCatalyst)
        .focusedSceneValue(\.router, router)
        #endif
        .sheet(isPresented: $router.showSettings) { SettingsView() }
        .sheet(item: $router.guide) { guide in
            #if targetEnvironment(macCatalyst)
            // The default sheet on a Mac is phone-sized.
            FishGuideView(request: guide).modifier(PageSizedSheet())
            #else
            FishGuideView(request: guide)
            #endif
        }
        .tint(Theme.accent)
        .modifier(SpotUpdates())
        .environment(router)
        // The medium widget's Apple Weather mark links the legal page; a widget link always
        // opens the app first, which hands this one on to the browser.
        .onOpenURL { url in
            if url == AppleWeatherAttribution.legalURL { openURL(url) }
        }
        // A plan tapped on the App Store product page: the purchase goes on here.
        .task {
            for await intent in PurchaseIntent.intents {
                await entitlements.buyPromoted(intent.product, options: EntitlementManager.options(for: intent)) { try await purchase($0, options: $1) }
            }
        }
        .task {
            CrossPromo.recordLaunch()
            pruneSamples()
            Task.detached(priority: .utility) { ForecastService.removeExpired() }
            #if DEBUG
            seedSampleSpotsIfAsked()
            // `-BCTab 1` opens a tab, `-BCSettings YES` the settings (UI checks without taps).
            if UserDefaults.standard.object(forKey: "BCTab") != nil { router.selectedTab = UserDefaults.standard.integer(forKey: "BCTab") }
            if UserDefaults.standard.bool(forKey: "BCSettings") { router.showSettings = true }
            // `-BCGuide all` opens the fish guide, `-BCGuide murrayCod` one fish.
            if let raw = UserDefaults.standard.string(forKey: "BCGuide") { router.guide = GuideRequest(species: Species(rawValue: raw)) }
            // `-BCOpenSpot "Lake Fork"` opens that spot's day screen on the Spots tab.
            if let name = UserDefaults.standard.string(forKey: "BCOpenSpot"),
               let spot = try? modelContext.fetch(FetchDescriptor<Spot>()).first(where: { $0.name == name }) {
                router.openSpotID = spot.id
            }
            #endif
            flagUnmarkedSample()
            // A first launch with nothing saved gets the welcome screen; anyone who already
            // has spots (an update, a restored phone) never sees it.
            if !didOnboard {
                if ((try? modelContext.fetchCount(FetchDescriptor<Spot>())) ?? 0) == 0, !Self.skipsWelcome {
                    showWelcome = true
                    UsageCounts.record(.onboardingShown)
                } else {
                    didOnboard = true
                }
            }
        }
        .onChange(of: showWelcome) { router.isWelcomeUp = showWelcome }
        .onChange(of: router.showWelcome) {
            guard router.showWelcome else { return }
            router.showWelcome = false
            // Asked from Settings, which is a sheet: it closes first, then the welcome opens.
            let wait = router.showSettings
            router.showSettings = false
            Task {
                if wait { try? await Task.sleep(for: .milliseconds(600)) }
                showWelcome = true
            }
        }
        .fullScreenCover(isPresented: $showWelcome) {
            WelcomeView { choice in
                // The trial is offered once, after the first forecast has been seen; a second
                // visit from Settings does not offer it again.
                if !didOnboard {
                    UserDefaults.standard.set(true, forKey: WelcomeView.offerTrialKey)
                    // Skip leaves the welcome screen without completing it.
                    if case .skip = choice { UsageCounts.record(.onboardingSkipped) } else { UsageCounts.record(.onboardingCompleted) }
                }
                didOnboard = true
                showWelcome = false
                router.selectedTab = AppRouter.Tab.map
                switch choice {
                case .sample(let water): router.mapRequest = .sample(water)
                case .locate: router.mapRequest = .locate
                case .search: router.mapRequest = .search
                case .skip: break
                }
            }
        }
        // Refresh saved forecasts whenever the app comes forward, at most hourly.
        .onChange(of: scenePhase, initial: true) { _, phase in
            if phase == .active {
                UsageCounts.record(.appOpened)
                // A subscription bought in Houby meanwhile (Outdoor bundle) opens Pro here now.
                Task { await entitlements.refresh() }
                // Trips that could not be sent earlier (no signal at the water) go now.
                Task { await TripSharing.sendPending() }
                if Date().timeIntervalSince1970 - lastPrefetch > 3600 {
                    Task { _ = await OfflineStore.refresh() }
                } else {
                    // No download due, but time has passed: lay the alerts out again from now.
                    Task {
                        await BiteAlerts.reschedule()
                        await WidgetSnapshotWriter.update()
                    }
                }
            } else if phase == .background {
                OfflineStore.scheduleBackgroundRefresh()
            }
        }
        // Folding or unfolding an iPhone Duo moves the app to the other screen, which may turn.
        .onGeometryChange(for: CGSize.self) { $0.size } action: { _ in ScreenRotation.refresh() }
        // Buying or losing Pro changes how many days alerts and widgets cover.
        .onChange(of: entitlements.isPro) {
            Task {
                await BiteAlerts.reschedule()
                await WidgetSnapshotWriter.update()
            }
        }
        // `initial: true` restarts sampling on launch when the toggle was left on.
        .onChange(of: livePressure, initial: true) { _, on in
            if on {
                let context = modelContext
                sampler.start { hPa in
                    context.insert(PressureSample(time: Date(), stationHPa: hPa))
                }
            } else {
                sampler.stop()
            }
        }
    }

    /// `-BCSkipWelcome YES` keeps the welcome screen away in Debug builds (UI checks, screenshots).
    private static var skipsWelcome: Bool {
        #if DEBUG
        return UserDefaults.standard.bool(forKey: "BCSkipWelcome")
        #else
        return false
        #endif
    }

    /// The sample saved by a version before `Spot.isSample` gets its flag (once).
    private func flagUnmarkedSample() {
        #if DEBUG
        // The seeded spots of UI checks include the sample's lake: they are not a sample.
        if UserDefaults.standard.bool(forKey: "BCSeedSpots") { return }
        #endif
        SampleWater.flagUnmarked(in: modelContext)
    }

    private func pruneSamples() {
        let cutoff = Date().addingTimeInterval(-Barometry.sampleRetention)
        try? modelContext.delete(model: PressureSample.self, where: #Predicate { $0.time < cutoff })
    }
}

/// A spot added, removed or changed on any tab: the widgets and alerts follow.
private struct SpotUpdates: ViewModifier {
    @Query(sort: \Spot.createdAt) private var spots: [Spot]

    func body(content: Content) -> some View {
        content
            .task(id: spots.map { "\($0.name)|\($0.scoreKey)" }.joined()) {
                try? await Task.sleep(for: .seconds(4))
                guard !Task.isCancelled else { return }
                await WidgetSnapshotWriter.update()
                await BiteAlerts.reschedule()
            }
    }
}

#if DEBUG
extension RootView {
    /// `-BCSeedSpots YES` fills an empty install with three sample spots and a
    /// short trip log, for screenshots and UI checks. Debug builds only.
    func seedSampleSpotsIfAsked() {
        // `-BCFreshStore YES` empties the store first, so UI tests always start from the samples.
        if UserDefaults.standard.bool(forKey: "BCFreshStore") {
            try? modelContext.delete(model: Trip.self)
            try? modelContext.delete(model: Spot.self)
            try? modelContext.save()
        }
        guard UserDefaults.standard.bool(forKey: "BCSeedSpots"),
              ((try? modelContext.fetchCount(FetchDescriptor<Spot>())) ?? 0) == 0 else { return }
        let minnetonka = Spot(name: "Lake Minnetonka", latitude: 44.933, longitude: -93.563)
        minnetonka.species = .walleye
        minnetonka.water = .warmFreshwater
        let fork = Spot(name: "Lake Fork", latitude: 32.84, longitude: -95.58)
        fork.species = .largemouthBass
        fork.water = .warmFreshwater
        let montauk = Spot(name: "Lake Taneycomo", latitude: 36.66, longitude: -93.23)
        montauk.species = .rainbowTrout
        montauk.water = .coldFreshwater
        [minnetonka, fork, montauk].forEach(modelContext.insert)
        // `-BCSeedSaltSpot YES` adds a saltwater spot outside NOAA's tide stations (no tide data).
        if UserDefaults.standard.bool(forKey: "BCSeedSaltSpot") {
            let kiel = Spot(name: "Kiel Fjord", latitude: 54.37, longitude: 10.17)
            kiel.water = .inshoreSalt
            modelContext.insert(kiel)
        }
        // `-BCSeedTideSpot YES` adds a saltwater spot next to a NOAA tide station.
        if UserDefaults.standard.bool(forKey: "BCSeedTideSpot") {
            let montaukPoint = Spot(name: "Montauk Point", latitude: 41.07, longitude: -71.86)
            montaukPoint.water = .inshoreSalt
            montaukPoint.species = .stripedBass
            modelContext.insert(montaukPoint)
        }
        let day: TimeInterval = 86_400
        for (spot, daysAgo, hours, fish) in [(minnetonka, 2.0, 3.0, 4), (minnetonka, 9.0, 2.5, 0), (fork, 16.0, 3.0, 0),
                                             (fork, 5.0, 4.0, 6), (montauk, 12.0, 3.5, 2)] {
            let trip = Trip(spot: spot)
            trip.startedAt = Date().addingTimeInterval(-daysAgo * day)
            trip.endedAt = trip.startedAt.addingTimeInterval(hours * 3600)
            trip.catchCount = fish
            // Timed fish and a forecast record, so the forecast check has something to show.
            trip.catchTimes = (0..<fish).map { trip.startedAt.addingTimeInterval((Double($0) + 0.5) / Double(max(1, fish)) * hours * 3600) }
            let strong = fish > 0
            trip.bandHours = strong ? [0, 0.5, hours * 0.4, hours * 0.6 - 0.5] : [hours * 0.6, hours * 0.4, 0, 0]
            trip.bandCatches = strong ? [0, 0, fish / 3, fish - fish / 3] : [0, 0, 0, 0]
            trip.forecastIndex = strong ? 64 : 31
            // A fit record too, so opt-in sharing can be tried without sitting out a real trip.
            let whole = Int(hours.rounded(.down))
            var slices = (0..<whole).map { FactorSlice(hours: 1, catches: $0 == 0 ? fish : 0, z: [strong ? 0.6 : -0.4, 0.2, 0.1, 0, 0.3, 0]) }
            if hours > Double(whole) { slices.append(FactorSlice(hours: hours - Double(whole), catches: 0, z: [0, 0.2, 0.1, 0, 0, 0])) }
            trip.fitRecord = try? JSONEncoder().encode(TripFitRecord(water: spot.water.rawValue, species: spot.species.rawValue,
                                                                     waterTempC: 12, waterSource: "modelled", hasBank: false,
                                                                     hasTideStation: false, slices: slices))
            // Two noted fish with a drawn stand-in photo, to look at the catch log.
            if fish > 0 {
                let kinds: [(Species, Double, String)] = [(spot.species, 48, "Spinner"), (spot.species, 61, "Soft plastic")]
                trip.catchDetails = kinds.prefix(min(2, fish)).enumerated().map { offset, kind in
                    var detail = CatchDetail(time: trip.catchTimes?[offset] ?? trip.startedAt)
                    detail.species = kind.0.rawValue
                    detail.lengthCm = kind.1
                    detail.bait = kind.2
                    let size = CGSize(width: 800, height: 600)
                    let image = UIGraphicsImageRenderer(size: size).image { context in
                        let colors = [UIColor(red: 0.07, green: 0.35, blue: 0.42, alpha: 1).cgColor,
                                      UIColor(red: 0.55, green: 0.78, blue: 0.72, alpha: 1).cgColor] as CFArray
                        if let gradient = CGGradient(colorsSpace: nil, colors: colors, locations: nil) {
                            context.cgContext.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: 800, y: 600), options: [])
                        }
                        UIImage(systemName: "fish.fill")?.withTintColor(.white.withAlphaComponent(0.9))
                            .draw(in: CGRect(x: 220, y: 190, width: 360, height: 220))
                    }
                    detail.hasPhoto = CatchPhotos.save(image, for: detail.id)
                    return detail
                }
            }
            modelContext.insert(trip)
        }
        try? modelContext.save()
    }
}
#endif
