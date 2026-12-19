import BackgroundTasks
import BiteCore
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

    init() {
        // Before anything that leaves a trace of an install in use.
        if !Self.isHostingTests { UsageCounts.start(wasUsedBefore: UsageCounts.hasEarlierTraces()) }
    }

    var body: some Scene {
        WindowGroup {
            Group {
                if Self.isHostingTests { Color.clear } else { RootView() }
            }
                .environment(entitlements)
                .environment(sampler)
        }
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

    /// Opens the store through `BiteMigrationPlan`. If it still cannot be opened (a failed
    /// migration, a damaged file), the old files are moved aside, not deleted, and a fresh store
    /// is opened, so the app starts instead of crashing on every launch. A later version can
    /// read the moved files back.
    static let container: ModelContainer = {
        let schema = Schema(versionedSchema: BiteSchemaV1.self)
        let configuration = ModelConfiguration(schema: schema)
        func open() throws -> ModelContainer {
            try ModelContainer(for: schema, migrationPlan: BiteMigrationPlan.self, configurations: configuration)
        }
        do {
            return try open()
        } catch {
            let log = Logger(subsystem: "com.dautovri.bitecurve", category: "store")
            log.error("store could not be opened, moving it aside: \(error.localizedDescription, privacy: .public)")
            moveStoreAside(configuration.url)
            if let container = try? open() { return container }
            // Last resort: a store in memory. Nothing is saved, but the app runs.
            do {
                return try ModelContainer(for: schema, configurations: ModelConfiguration(schema: schema, isStoredInMemoryOnly: true))
            } catch {
                fatalError("Cannot open even an in-memory store: \(error)")
            }
        }
    }()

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
    /// Set by the gear button on each tab.
    var showSettings = false
    /// Something the Map tab should do as soon as it is in front; it clears it when done.
    var mapRequest: MapRequest?
    /// The fish guide, open at the list or at one fish.
    var guide: GuideRequest?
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
    @AppStorage(PressureSampler.enabledKey) private var livePressure = false
    @AppStorage(ForecastService.lastPrefetchKey) private var lastPrefetch = 0.0

    var body: some View {
        @Bindable var router = router
        TabView(selection: $router.selectedTab) {
            SpotMapView()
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
        .sheet(isPresented: $router.showSettings) { SettingsView() }
        .sheet(item: $router.guide) { FishGuideView(request: $0) }
        .tint(Theme.accent)
        .environment(router)
        // The medium widget's Apple Weather mark links the legal page; a widget link always
        // opens the app first, which hands this one on to the browser.
        .onOpenURL { url in
            if url == AppleWeatherAttribution.legalURL { openURL(url) }
        }
        .task {
            CrossPromo.recordLaunch()
            pruneSamples()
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
            // A first launch with nothing saved gets the welcome screen; anyone who already
            // has spots (an update, a restored phone) never sees it.
            if !didOnboard {
                if ((try? modelContext.fetchCount(FetchDescriptor<Spot>())) ?? 0) == 0, !Self.skipsWelcome {
                    showWelcome = true
                } else {
                    didOnboard = true
                }
            }
        }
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
                    if case .skip = choice {} else { UsageCounts.record(.onboardingCompleted) }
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

    private func pruneSamples() {
        let cutoff = Date().addingTimeInterval(-Barometry.sampleRetention)
        try? modelContext.delete(model: PressureSample.self, where: #Predicate { $0.time < cutoff })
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
