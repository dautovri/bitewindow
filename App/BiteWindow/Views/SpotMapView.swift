import BiteCore
import MapKit
import Observation
import SwiftData
import SwiftUI
import UIKit

/// Spots on a map. A spot is dropped at the map centre, so no location
/// permission is needed; "my location" asks for it only when tapped.
struct SpotMapView: View {
    @Query private var spots: [Spot]
    @Query private var trips: [Trip]
    @Environment(\.modelContext) private var modelContext
    @Environment(EntitlementManager.self) private var entitlements
    @Environment(AppRouter.self) private var router
    @AppStorage(ForecastService.lastPrefetchKey) private var lastPrefetch = 0.0

    @State private var position: MapCameraPosition = .automatic
    @State private var center: CLLocationCoordinate2D?
    @State private var newName = ""
    @State private var showNamePrompt = false
    @State private var showPaywall = false
    @State private var showZoomIn = false
    /// The spot whose settings sheet is open.
    @State private var editingSpot: Spot?
    @State private var isHybrid = true
    /// Today's best-window index per spot, worked out once per forecast download rather than
    /// on every frame of a map pan.
    @State private var indices: [UUID: Double] = [:]
    /// Which fish the water suits right now, per spot, worked out with the indices.
    @State private var outlooks: [UUID: SpotOutlook] = [:]
    @State private var selectedSpotID: UUID?
    @Environment(\.horizontalSizeClass) private var mapSizeClass
    /// Fixed distance of the Maps logo from the screen bottom. iPad: in the bottom-left corner,
    /// beside the centred tab bar and Add button. iPhone: above the full-width tab bar and Add button.
    private var isRegular: Bool { mapSizeClass == .regular }
    private static let sideCardWidth: CGFloat = 420
    @State private var mapFrame: CGRect = .zero
    private var mapSize: CGSize { mapFrame.size }
    @State private var mapProxy: MapProxy?
    @State private var cameraDistance: Double = 0
    /// Where the search bar (and chips) end on screen.
    @State private var topBarBottom: CGFloat = 0
    private var logoBottomMargin: CGFloat { mapSizeClass == .regular ? 20 : 200 }
    /// The visible span, so a selected pin can be moved clear of the card.
    @State private var visibleSpan = MKCoordinateSpan(latitudeDelta: 20, longitudeDelta: 20)
    @State private var appearances = 0
    @State private var searchCompleter = PlaceSearchCompleter()
    @State private var locationCenter = LocationCenter()
    /// What the geocoder found at the crosshair when "Add spot" was tapped.
    @State private var suggestion = SpotSuggestion()
    @State private var isLookingUp = false
    /// The place last picked in the search, offered as the spot's name when the lookup at
    /// the crosshair finds no water name.
    @State private var searchedName: String?
    /// A search that found nothing or got no answer, shown until the text changes.
    @State private var failedSearch: String?
    /// The crosshair position the lookup was made for; the spot is saved exactly there.
    @State private var pendingCoordinate: CLLocationCoordinate2D?
    @State private var showLocationHelp = false
    @FocusState private var searchFocused: Bool

    /// Catches saved with their exact place, from every trip.
    private var catchPins: [CatchMapPin] {
        // All trips, also those without a spot; skip the JSON of trips with no notes at all.
        trips.filter { $0.catchDetailsData != nil }.flatMap { trip in
            trip.catchDetails.compactMap { detail in
                detail.coordinate.map { CatchMapPin(id: detail.id, coordinate: $0, title: detail.caption ?? String(localized: "Catch")) }
            }
        }
    }

    var body: some View {
        NavigationStack {
            // The proxy turns screen points into map coordinates, to move a selected pin clear of the card.
            MapReader { proxy in
            Map(position: $position, selection: $selectedSpotID) {
                // Only once location was allowed: MapKit would otherwise ask for it by itself.
                if locationCenter.isAuthorized { UserAnnotation() }
                ForEach(spots) { spot in
                    let index = indices[spot.id]
                    Annotation(spot.name, coordinate: CLLocationCoordinate2D(latitude: spot.latitude, longitude: spot.longitude)) {
                        SpotAnnotationPin(name: spot.name, index: index, best: outlooks[spot.id]?.ranked.first, catches: spot.totalCatches)
                    }
                    .annotationTitles(.hidden)
                    .tag(spot.id)
                }
                ForEach(catchPins) { pin in
                    Annotation(pin.title, coordinate: pin.coordinate, anchor: .bottom) {
                        CatchPin()
                    }
                    .annotationTitles(.hidden)
                }
            }
            .mapStyle(isHybrid ? .hybrid : .standard)
            // The map's own frame on screen: MapProxy points are relative to it.
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { mapFrame = $0 }
            // The Maps logo and Legal link follow the map's bottom safe area. The tab bar, the
            // keyboard and the bottom bar all change it, so the map ignores them and gets one
            // fixed bottom margin instead: the logo never moves.
            .safeAreaPadding(.bottom, logoBottomMargin)
            .ignoresSafeArea(.all, edges: .bottom)
            .animation(.snappy, value: selectedSpotID)
            .onChange(of: selectedSpotID) {
                guard let id = selectedSpotID, let spot = spots.first(where: { $0.id == id }) else { return }
                searchFocused = false
                revealAboveCard(spot)
            }
            .mapControls {
                MapCompass()
                MapScaleView()
            }
            .onMapCameraChange(frequency: .continuous) { context in
                center = context.region.center
                visibleSpan = context.region.span
                cameraDistance = context.camera.distance
            }
            .overlay {
                // Hidden while a spot's card is open: adding is off then, and it would sit on the pin.
                CrosshairReticle(center: center)
                    .opacity(selectedSpotID == nil ? 1 : 0)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
            .safeAreaInset(edge: .top, spacing: 8) {
                topOverlay
                    .onGeometryChange(for: CGFloat.self) { $0.frame(in: .global).maxY } action: { topBarBottom = $0 }
            }
            // The bar keeps one fixed height, so the Maps logo and Legal link never move;
            // the spot card floats above them instead of resizing the map's safe area.
            .safeAreaInset(edge: .bottom) {
                bottomBar
            }
            // Outside the bottom bar's inset: the card sits right above the tab bar, with no gap
            // for the hidden Add button. iPad: a side panel at the left, so the map stays visible.
            .overlay(alignment: isRegular ? .bottomLeading : .bottom) {
                spotCard
            }
            // Again each time the tab comes forward: the Forecast tab may have saved a spot's
            // first forecast in the meantime.
            .onAppear { appearances += 1 }
            // From the welcome screen: go to the phone's position, or open the search.
            #if DEBUG
            // `-BCMapSheet YES` opens the first spot's sheet (UI checks without taps).
            .task(id: spots.count) {
                guard UserDefaults.standard.bool(forKey: "BCMapSheet") else { return }
                // After the map has settled, as a real tap would be.
                try? await Task.sleep(for: .seconds(4))
                if selectedSpotID == nil { selectedSpotID = spots.first?.id }
            }
            #endif
            .onChange(of: router.mapRequest, initial: true) {
                guard let request = router.mapRequest else { return }
                router.mapRequest = nil
                switch request {
                case .locate:
                    locationCenter.requestCenter()
                    showLocationHelp = locationCenter.isDenied
                case .search:
                    searchFocused = true
                case .sample(let water):
                    openSample(water)
                }
            }
            .task(id: "\(appearances)|\(lastPrefetch)|\(spots.map(\.scoreKey).joined())") {
                var fresh: [UUID: Double] = [:]
                var freshOutlooks: [UUID: SpotOutlook] = [:]
                for spot in spots where !spot.isGone {
                    // The tide counts at saltwater spots, as on the Forecast tab (saved station first).
                    let tide = spot.isSalt
                        ? await ForecastService.shared.tideStation(latitude: spot.latitude, longitude: spot.longitude) : nil
                    // Deleted while its tide was on the way.
                    if spot.isGone { continue }
                    fresh[spot.id] = currentIndex(for: spot, tide: tide)
                    freshOutlooks[spot.id] = outlook(for: spot, tide: tide)
                }
                indices = fresh
                outlooks = freshOutlooks
            }
            // No bar: the tab already says Map, and the search sits right under the status bar.
            .toolbar(.hidden, for: .navigationBar)
            .alert("Name this spot", isPresented: $showNamePrompt) {
                TextField("Name", text: $newName)
                Button("Save") { addSpot() }
                Button("Cancel", role: .cancel) {}
            } message: {
                if suggestion.looksLikeLand {
                    Text("No lake, river or sea was found at this point. Move the crosshair onto the water, or save it anyway.")
                }
            }
            .alert("Zoom in to your water first.", isPresented: $showZoomIn) {
                Button("OK", role: .cancel) {}
            }
            .onChange(of: locationCenter.centerRequests) {
                withAnimation { position = .userLocation(fallback: .automatic) }
            }
            .alert("Location is off for BiteCurve", isPresented: Binding(get: { locationCenter.isDenied && showLocationHelp },
                                                                         set: { showLocationHelp = $0 })) {
                Button("Open Settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Allow location in Settings to centre the map on where you are. The app works without it.")
            }
            .sheet(isPresented: $showPaywall) { PaywallView() }
            .sheet(item: phoneSheetSpot) { phoneSheet($0) }
                .onAppear { mapProxy = proxy }
            }
        }
    }

    private var isShowingSuggestions: Bool {
        !searchCompleter.results.isEmpty && !searchCompleter.query.trimmingCharacters(in: .whitespaces).isEmpty
    }

    private var topOverlay: some View {
        VStack(spacing: 8) {
            HStack(spacing: 8) {
                SearchBar(completer: searchCompleter, isFocused: $searchFocused, onSubmitFirst: { completion in
                    selectSuggestion(completion)
                }, onSubmitText: {
                    searchFocused = false
                    let typed = searchCompleter.query.trimmingCharacters(in: .whitespaces)
                    guard !typed.isEmpty else { return }
                    find(typed) { await searchCompleter.resolveTyped() }
                })
                Button {
                    isHybrid.toggle()
                } label: {
                    Image(systemName: isHybrid ? "globe.americas.fill" : "map")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(Theme.accent)
                        .frame(width: 44, height: 44)
                        .background(.regularMaterial, in: .circle)
                        .overlay(Circle().strokeBorder(Theme.stroke, lineWidth: 1))
                }
                .accessibilityLabel(Text("Map style"))
                Button {
                    searchFocused = false
                    locationCenter.requestCenter()
                    // Only when it was refused earlier; the first ask is the system's own prompt.
                    showLocationHelp = locationCenter.isDenied
                } label: {
                    Image(systemName: locationCenter.isAuthorized ? "location.fill" : "location")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(Theme.accent)
                        .frame(width: 44, height: 44)
                        .background(.regularMaterial, in: .circle)
                        .overlay(Circle().strokeBorder(Theme.stroke, lineWidth: 1))
                }
                .accessibilityLabel(Text("My location"))
                Button {
                    router.showSettings = true
                } label: {
                    Image(systemName: "gearshape")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(Theme.accent)
                        .frame(width: 44, height: 44)
                        .background(.regularMaterial, in: .circle)
                        .overlay(Circle().strokeBorder(Theme.stroke, lineWidth: 1))
                }
                .accessibilityLabel(Text("Settings"))
            }
            .frame(maxWidth: Theme.readableWidth)

            if let failedSearch {
                // The system's own text, in the app's language.
                ContentUnavailableView.search(text: failedSearch)
                    .fixedSize(horizontal: false, vertical: true)
                    .background(.regularMaterial, in: .rect(cornerRadius: Theme.cardRadius, style: .continuous))
                    .frame(maxWidth: Theme.readableWidth)
            } else if isShowingSuggestions {
                SearchSuggestionsList(results: searchCompleter.results) { completion in
                    selectSuggestion(completion)
                }
                .frame(maxWidth: Theme.readableWidth)
            }

            // Out of the way while suggestions are open, so they sit over clear map.
            // On iPhone the chips step aside while a card is open, so the selected pin has room above it.
            if !spots.isEmpty && !isShowingSuggestions && (isRegular || selectedSpotID == nil) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(spots) { spot in
                            SpotPill(name: spot.name, index: indices[spot.id]) {
                                searchFocused = false
                                flyTo(spot)
                                selectedSpotID = spot.id
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                }
                .padding(.horizontal, -16)
                .frame(maxWidth: Theme.readableWidth)
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 6)
        .onChange(of: searchCompleter.query) { failedSearch = nil }
    }

    private func selectSuggestion(_ completion: MKLocalSearchCompletion) {
        searchFocused = false
        find(completion.title) { await searchCompleter.resolve(completion) }
    }

    /// A search that fails after the field was changed or cleared has nothing more to say.
    private func find(_ name: String, _ search: @escaping () async -> MKCoordinateRegion?) {
        let asked = searchCompleter.query
        Task {
            let region = await search()
            if region != nil || searchCompleter.query == asked { show(region, named: name) }
        }
    }

    /// Moves the map to a place that was found. Without one the map stays where it is, says so,
    /// and the name is not kept: the crosshair is not on that place.
    private func show(_ region: MKCoordinateRegion?, named name: String) {
        searchedName = region == nil ? nil : name
        failedSearch = region == nil ? name : nil
        if let region { withAnimation { position = .region(region) } }
    }

    private var bottomBar: some View {
        // Hidden but still laid out, so the inset (and the Maps attribution above it) never changes height.
        addSpotButton
            .opacity(selectedSpotID == nil && !(searchFocused && isShowingSuggestions) ? 1 : 0)
            .allowsHitTesting(selectedSpotID == nil && !(searchFocused && isShowingSuggestions))
            .accessibilityHidden(selectedSpotID != nil || (searchFocused && isShowingSuggestions))
            .animation(.snappy, value: selectedSpotID)
            .padding()
    }

    /// iPad: a panel at the bottom-left of the map (as Apple Maps on iPad).
    @ViewBuilder private var spotCard: some View {
        if isRegular, let id = selectedSpotID, let spot = spots.first(where: { $0.id == id }) {
            spotCardContent(spot, chrome: true)
                .id(id)
                .frame(maxWidth: Self.sideCardWidth)
                .padding(.horizontal)
                // Clear of the Maps logo and Legal link in the bottom-left corner.
                .padding(.bottom, 36)
                .transition(.move(edge: .bottom).combined(with: .opacity))
        }
    }

    private func spotCardContent(_ spot: Spot, chrome: Bool) -> some View {
        SpeciesNowCard(spot: spot, name: spot.name, isSalt: spot.isSalt, outlook: outlooks[spot.id], onOpen: {
            selectedSpotID = nil
            router.openSpotID = spot.id
            router.selectedTab = AppRouter.Tab.forecast
        }, onEdit: { editingSpot = spot }, chrome: chrome) {
            selectedSpotID = nil
        }
        // From the card itself, so it also opens over the iPhone sheet.
        .sheet(item: $editingSpot, onDismiss: { appearances += 1 }) { SpotEditSheet(spot: $0) }
    }

    /// iPhone: the system sheet, as Apple Maps shows a place. Small, medium and full heights;
    /// the map stays usable behind the small and medium ones.
    private var phoneSheetSpot: Binding<Spot?> {
        Binding(get: { isRegular ? nil : spots.first { $0.id == selectedSpotID } },
                set: { if $0 == nil, !isRegular { selectedSpotID = nil } })
    }

    private func phoneSheet(_ spot: Spot) -> some View {
        ScrollView {
            spotCardContent(spot, chrome: false)
                .padding(.horizontal, 20)
                .padding(.top, 20)
        }
        .scrollBounceBehavior(.basedOnSize)
        .presentationDetents([.height(Self.peekHeight), .medium, .large])
        .presentationBackgroundInteraction(.enabled(upThrough: .medium))
        .presentationDragIndicator(.visible)
    }

    /// The sheet's smallest height: name, score and best window; the Maps logo stays above it.
    private static let peekHeight: CGFloat = 150

    /// Wider than this no single water can be picked out (about 150 km across a phone).
    static func isTooWide(_ span: MKCoordinateSpan) -> Bool {
        min(span.latitudeDelta, span.longitudeDelta) > 2.3
    }

    private var addSpotButton: some View {
        Button {
            if !entitlements.isPro && spots.count >= EntitlementManager.freeSpotLimit {
                showPaywall = true
            } else if let center, Self.isTooWide(visibleSpan) {
                // Seen from this far the crosshair covers a whole region: no water is meant yet.
                showZoomIn = true
                withAnimation {
                    position = .region(MKCoordinateRegion(center: center, span: MKCoordinateSpan(latitudeDelta: 0.5, longitudeDelta: 0.5)))
                }
            } else if let center, !isLookingUp {
                searchFocused = false
                // The water's name, salt or fresh, and whether the point is on water at all;
                // the prompt opens after three seconds at most, with or without an answer.
                isLookingUp = true
                pendingCoordinate = center
                Task {
                    suggestion = await SpotSuggestion.lookup(latitude: center.latitude, longitude: center.longitude)
                    newName = suggestion.waterName ?? searchedName ?? ""
                    isLookingUp = false
                    showNamePrompt = true
                }
            }
        } label: {
            // The water lookup can take a few seconds: the button says it is working.
            Label {
                Text("Add spot at crosshair")
            } icon: {
                if isLookingUp { ProgressView().tint(BiteScale.onSolid) } else { Image(systemName: "plus") }
            }
                .font(.headline)
                .padding(.horizontal, 6)
                .padding(.vertical, 2)
        }
        .buttonStyle(.borderedProminent)
        .foregroundStyle(BiteScale.onSolid)
        .buttonBorderShape(.capsule)
        .tint(Theme.accent)
        .controlSize(.large)
        .shadow(color: .black.opacity(0.2), radius: 8, y: 3)
        // The crosshair position is known once the map has reported its camera.
        .disabled(center == nil)
    }

    private func flyTo(_ spot: Spot) {
        let coordinate = CLLocationCoordinate2D(latitude: spot.latitude, longitude: spot.longitude)
        let span = MKCoordinateSpan(latitudeDelta: 0.04, longitudeDelta: 0.04)
        withAnimation {
            position = .region(MKCoordinateRegion(center: coordinate, span: span))
        }
    }

    /// The index of today's best window, as the Forecast tab shows it, from the forecast saved
    /// on the phone only (no network from the map). Nil without a saved forecast or a window.
    private func currentIndex(for spot: Spot, tide: TideStation?) -> Double? {
        guard let saved = ForecastService.shared.cached(latitude: spot.latitude, longitude: spot.longitude) else {
            return nil
        }
        var context = spot.context
        context.tide = tide
        // Late in the evening today has no window left: the pin shows the next one (tomorrow's)
        // rather than no score at all.
        return DayOutlooks.days(context: context, hours: saved.hours, calendar: spot.calendar, days: 2)
            .lazy.compactMap(\.window).first?.meanIndex
    }

    /// Fish ranked by how well the water suits them now, from the saved forecast only. The
    /// measured water temperature when there is one, else an estimate from the last days' air.
    private func outlook(for spot: Spot, tide: TideStation?) -> SpotOutlook? {
        guard let saved = ForecastService.shared.cached(latitude: spot.latitude, longitude: spot.longitude) else {
            return nil
        }
        let now = Date()
        // Measured, else the saved estimate, else (inland, nothing saved yet) the last days' air.
        var reading = spot.waterReading
        if reading == nil, !spot.isSalt, let rough = Terms.estimatedWaterTempC(hours: saved.hours, now: now) {
            reading = .modelled(rough)
        }
        var context = spot.context
        context.tide = tide
        let ranked = Forecaster.speciesNow(context: context, hours: saved.hours, now: now, waterTempC: reading?.tempC)
        return SpotOutlook(reading: reading, ranked: ranked)
    }

    /// From the welcome screen: the sample water saved as a spot (or the one already saved
    /// there), the map on it and its card open.
    private func openSample(_ water: SampleWater) {
        UsageCounts.record(.sampleOpened)
        let region = MKCoordinateRegion(center: CLLocationCoordinate2D(latitude: water.latitude, longitude: water.longitude),
                                        span: MKCoordinateSpan(latitudeDelta: 0.25, longitudeDelta: 0.25))
        var spot = spots.first { abs($0.latitude - water.latitude) < 0.01 && abs($0.longitude - water.longitude) < 0.01 }
        // Never a paywall from the welcome screen: with the free spots used, the map only
        // moves there and the crosshair is on the water.
        if spot == nil, entitlements.isPro || spots.count < EntitlementManager.freeSpotLimit {
            let new = water.makeSpot()
            modelContext.insert(new)
            try? modelContext.save()
            spot = new
            fetchForecast(for: new)
        }
        withAnimation {
            position = .region(region)
            selectedSpotID = spot?.id
        }
    }

    /// A new spot's weather, downloaded here so its pin and card show a score on the map
    /// without a visit to the Forecast tab; the scores are then worked out again.
    private func fetchForecast(for spot: Spot) {
        let (latitude, longitude, isSalt) = (spot.latitude, spot.longitude, spot.isSalt)
        Task {
            _ = await ForecastService.shared.forecast(latitude: latitude, longitude: longitude)
            appearances += 1
            await ForecastService.shared.waterEstimate(latitude: latitude, longitude: longitude, isSalt: isSalt)
            appearances += 1
        }
    }

    private func addSpot() {
        guard let center = pendingCoordinate ?? center else { return }
        pendingCoordinate = nil
        // Checked again here: the count can change while the name prompt is open.
        guard entitlements.isPro || spots.count < EntitlementManager.freeSpotLimit else {
            showPaywall = true
            return
        }
        let name = newName.trimmingCharacters(in: .whitespaces)
        let spot = Spot(name: name.isEmpty ? String(localized: "Spot \(spots.count + 1)") : name,
                        latitude: center.latitude, longitude: center.longitude)
        // From the geocoder: sea or inland water, the fish usual in that country, the zone.
        if let water = suggestion.water { spot.water = water }
        spot.species = Species.defaultSpecies(forRegion: suggestion.regionCode ?? Locale.current.region?.identifier, water: spot.water,
                                                latitude: spot.latitude, longitude: spot.longitude)
        spot.timeZoneID = suggestion.timeZoneID
        suggestion = SpotSuggestion()
        modelContext.insert(spot)
        // Saved at once: the system's own save can come seconds later, and a spot must not be
        // lost if the app is closed right after it was added.
        try? modelContext.save()
        Task { await SpotTimeZone.resolveIfNeeded(spot) }
        // Mountain or far-north fresh water: cold water and trout. Only while the spot still
        // has the defaults set here, so a choice the user made meanwhile is kept.
        if !spot.water.isSalt {
            let (water, species, latitude, longitude) = (spot.water, spot.species, spot.latitude, spot.longitude)
            Task {
                guard await ColdWaterHint.isCold(latitude: latitude, longitude: longitude) == true,
                      !spot.isGone, spot.water == water, spot.species == species else { return }
                spot.water = .coldFreshwater
                let trout = Species.rainbowTrout
                spot.species = trout.lives(in: .coldFreshwater, latitude: latitude, longitude: longitude) ? trout : .general
                try? modelContext.save()
                appearances += 1
            }
        }
        UsageCounts.record(.spotAdded)
        fetchForecast(for: spot)
        searchedName = nil
        searchCompleter.clear()
        // Stay on the map: the new spot's card opens and fills in as its forecast arrives,
        // rather than the screen switching to another tab.
        withAnimation { selectedSpotID = spot.id }
    }

    /// Pans the map so the selected pin sits in the band between the search bar and the card,
    /// instead of under the card. Keeps the zoom level.
    private func revealAboveCard(_ spot: Spot) {
        // A search or sample may have just set the zoom it wants: keep that span.
        let span = position.region?.span ?? visibleSpan
        let pin = CLLocationCoordinate2D(latitude: spot.latitude, longitude: spot.longitude)
        let frame = mapFrame
        // Where the pin should end up, in screen points.
        let target: CGPoint
        if isRegular, frame.width > Self.sideCardWidth * 1.6 {
            // iPad: the panel covers the left; the pin goes in the middle of the map to its right.
            target = CGPoint(x: frame.minX + (Self.sideCardWidth + 32 + frame.width) / 2, y: frame.midY)
        } else {
            // iPhone: between the search bar and the small sheet.
            // The map's layout frame ends at the fixed logo margin; the map itself reaches the screen bottom.
            let screenBottom = frame.maxY + logoBottomMargin
            target = CGPoint(x: frame.midX, y: (max(topBarBottom, frame.minY) + screenBottom - Self.peekHeight) / 2)
        }
        // MapKit's own projection (the map is Mercator, so degrees are not linear on screen):
        // the new centre is as far from the pin as the screen centre is from the target.
        var center = pin
        if let proxy = mapProxy, let now = self.center, let p = proxy.convert(pin, to: .global),
           let mid = proxy.convert(now, to: .global),
           let c = proxy.convert(CGPoint(x: p.x + mid.x - target.x, y: p.y + mid.y - target.y), from: .global) {
            center = c
        }
        // Same zoom (camera distance), new centre: a region would let MapKit refit the zoom.
        if cameraDistance > 0 {
            withAnimation(.snappy) { position = .camera(MapCamera(centerCoordinate: center, distance: cameraDistance)) }
            return
        }
        withAnimation(.snappy) { position = .region(MKCoordinateRegion(center: center, span: span)) }
    }
}

/// Floating search field over the map with a material background.
private struct SearchBar: View {
    @Bindable var completer: PlaceSearchCompleter
    var isFocused: FocusState<Bool>.Binding
    var onSubmitFirst: (MKLocalSearchCompletion) -> Void
    var onSubmitText: () -> Void = {}

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
            TextField(text: $completer.query, prompt: Text("Search lakes, rivers, bays")) {
                Text("Search lakes, rivers, bays")
            }
            .focused(isFocused)
            .textInputAutocapitalization(.words)
            .autocorrectionDisabled()
            .submitLabel(.search)
            .onSubmit {
                if let first = completer.results.first {
                    onSubmitFirst(first)
                } else {
                    onSubmitText()
                }
            }
            if !completer.query.isEmpty {
                Button {
                    completer.clear()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Cancel"))
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
        .background(.regularMaterial, in: .rect(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Theme.stroke, lineWidth: 1))
    }
}

/// Drop-down suggestions from MKLocalSearchCompleter.
private struct SearchSuggestionsList: View {
    let results: [MKLocalSearchCompletion]
    let onSelect: (MKLocalSearchCompletion) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(results.prefix(5).enumerated()), id: \.offset) { offset, item in
                if offset > 0 {
                    Divider()
                }
                Button {
                    onSelect(item)
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: item.title)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .multilineTextAlignment(.leading)
                        if !item.subtitle.isEmpty {
                            Text(verbatim: item.subtitle)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.leading)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
            }
        }
        .background(.regularMaterial, in: .rect(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Theme.stroke, lineWidth: 1))
    }
}

/// Horizontal pill for one saved spot, showing its current bite index dot and value when cached.
private struct SpotPill: View {
    let name: String
    let index: Double?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let index {
                    Image(systemName: BiteScale.symbol(index))
                        .font(.system(size: 8, weight: .bold))
                        .foregroundStyle(BiteScale.color(index))
                        .accessibilityHidden(true)
                    Text(verbatim: name)
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                    Text(verbatim: "\(Int(index.rounded()))")
                        .font(.subheadline.weight(.bold).monospacedDigit())
                        .foregroundStyle(BiteScale.color(index))
                } else {
                    Text(verbatim: name)
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                }
            }
            .foregroundStyle(.primary)
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(.regularMaterial, in: .capsule)
            .overlay(Capsule().strokeBorder(Theme.stroke, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

/// Which fish the water at a spot suits right now.
struct SpotOutlook: Equatable {
    var reading: Spot.WaterReading?
    /// Best first; empty without a water temperature or at a saltwater spot.
    var ranked: [SpeciesOutlook]
}

private struct CatchMapPin: Identifiable {
    let id: UUID
    let coordinate: CLLocationCoordinate2D
    let title: String
}

/// A small fish marker where a single catch was made.
private struct CatchPin: View {
    var body: some View {
        Image(systemName: "fish.fill")
            .font(.caption2.weight(.bold))
            .foregroundStyle(.white)
            .frame(width: 22, height: 22)
            .background(Theme.accent, in: .circle)
            .overlay(Circle().strokeBorder(.white, lineWidth: 1.5))
            .shadow(color: .black.opacity(0.25), radius: 2, y: 1)
            .accessibilityLabel(Text("Catch"))
    }
}

/// Custom annotation pin for a saved spot on the map.
private struct SpotAnnotationPin: View {
    let name: String
    let index: Double?
    /// The fish the water suits best now; shown under the name when it is biting above average.
    var best: SpeciesOutlook?
    /// Fish logged here on all trips: where it worked, at a glance.
    var catches = 0

    var body: some View {
        VStack(spacing: 3) {
            // Score and name in one capsule, so pins overlap less.
            HStack(spacing: 6) {
                ZStack {
                    Circle()
                        .fill(index != nil ? BiteScale.color(index) : Theme.accent)
                    if let index {
                        Text(verbatim: "\(Int(index.rounded()))")
                            .font(.system(.subheadline, design: .rounded, weight: .bold))
                            .monospacedDigit()
                            .foregroundStyle(BiteScale.onSolid)
                    } else {
                        Image(systemName: "fish.fill")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(BiteScale.onSolid)
                    }
                }
                .frame(width: 30, height: 30)
                Text(verbatim: name)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .padding(.trailing, catches > 0 ? 0 : 8)
                if catches > 0 {
                    HStack(spacing: 2) {
                        Image(systemName: "fish.fill")
                        Text(verbatim: "\(catches)").monospacedDigit()
                    }
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(Theme.accent)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 3)
                    .background(Theme.accent.opacity(0.16), in: .capsule)
                    .padding(.trailing, 5)
                    .accessibilityLabel(Text("Fish caught: \(catches)"))
                }
            }
            .padding(2)
            .background(.regularMaterial, in: .capsule)
            .overlay(Capsule().strokeBorder(.white.opacity(0.9), lineWidth: 1.5))
            .shadow(color: .black.opacity(0.28), radius: 4, y: 2)

            if let best, best.index >= 50 {
                HStack(spacing: 4) {
                    Group {
                        if best.species.hasIllustration {
                            best.species.image.resizable().scaledToFit()
                        } else {
                            Image(systemName: "fish.fill").resizable().scaledToFit().padding(.horizontal, 4)
                        }
                    }
                    .frame(width: 30, height: 16)
                    Text(verbatim: best.species.localizedName)
                        .font(.caption2.weight(.bold))
                        .lineLimit(1)
                }
                .foregroundStyle(BiteScale.onSolid)
                .padding(.leading, 4)
                .padding(.trailing, 8)
                .padding(.vertical, 2)
                .background(BiteScale.color(best.index), in: .capsule)
                .overlay(Capsule().strokeBorder(.white.opacity(0.8), lineWidth: 1))
                .shadow(color: .black.opacity(0.25), radius: 2, y: 1)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: name))
        .accessibilityValue(accessibilityValue)
        .accessibilityAddTraits(.isButton)
    }

    private var accessibilityValue: Text {
        let score = index.map { Text("Bite index") + Text(verbatim: " \(Int($0.rounded()))") } ?? Text(verbatim: "")
        guard let best, best.index >= 50 else { return score }
        return score + Text(verbatim: ", ") + Text("Best match right now") + Text(verbatim: ": \(best.species.localizedName)")
    }
}

/// Card for a tapped spot: the fish the water suits right now, with their bite index.
private struct SpeciesNowCard: View {
    /// The guide opens from the card itself: on iPhone the card is a sheet, and the app's own
    /// guide sheet cannot show over it.
    @State private var guide: GuideRequest?
    let spot: Spot
    @Environment(EntitlementManager.self) private var entitlements
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var snapshot = SpotSnapshot()
    @State private var loaded = false
    @AppStorage(ForecastService.lastPrefetchKey) private var lastPrefetch = 0.0

    /// Today's score, window and curve: the answer first, the fish under it. Its size is the
    /// same while loading, so the sheet does not grow.
    @ViewBuilder private var summary: some View {
        let window = snapshot.today ?? snapshot.tomorrow
        HStack(spacing: 14) {
            IndexGauge(index: window?.meanIndex, size: 64)
            VStack(alignment: .leading, spacing: 2) {
                Group {
                    if snapshot.today == nil, snapshot.tomorrow != nil { Text("Tomorrow") } else { Text("Today") }
                }
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
                .textCase(.uppercase)
                Group {
                    if let window, window.isWorthPlanning {
                        Text(verbatim: "\(window.start.clock(in: spot.timeZone)) – \(window.end.clock(in: spot.timeZone))")
                    } else if window != nil {
                        Text("No good window")
                    } else if loaded {
                        Text("No forecast")
                    } else {
                        Text(verbatim: "00:00 – 00:00")
                    }
                }
                .font(.title3.weight(.bold))
                .monospacedDigit()
                Text(verbatim: BiteScale.label(window?.meanIndex ?? 50))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(BiteScale.color(window?.meanIndex))
            }
            Spacer(minLength: 0)
        }
        .redacted(reason: loaded ? [] : .placeholder)
        .accessibilityElement(children: .combine)
        if entitlements.isPro {
            if snapshot.points.count > 1 {
                MiniCurve(points: snapshot.points, window: snapshot.today, color: BiteScale.color(snapshot.today?.meanIndex))
                    .frame(height: 56)
            } else {
                RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Theme.well)
                    .frame(height: 56)
                    .accessibilityHidden(true)
            }
        }
    }

    let name: String
    let isSalt: Bool
    let outlook: SpotOutlook?
    var onOpen: (() -> Void)? = nil
    var onEdit: (() -> Void)? = nil
    /// Off inside a system sheet, which draws its own (Liquid Glass) background.
    var chrome = true
    let onClose: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: name)
                        .font(.headline)
                        .lineLimit(1)
                    if let reading = outlook?.reading {
                        // °C or °F as the weather strip shows it.
                        let degrees = Measurement(value: reading.tempC, unit: UnitTemperature.celsius)
                            .formatted(.measurement(width: .abbreviated, usage: .weather,
                                                    numberFormatStyle: .number.precision(.fractionLength(0))))
                        Group {
                            switch reading {
                            case .measured: Text("Water \(degrees) · measured")
                            case .satellite: Text("Water about \(degrees) · satellite estimate")
                            case .modelled: Text("Water about \(degrees) · estimated from air")
                            }
                        }
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if let onOpen {
                    // The full forecast for this spot, on the Forecast tab.
                    Button(action: onOpen) {
                        Label("Forecast", systemImage: "chart.line.uptrend.xyaxis")
                            .font(.subheadline.weight(.semibold))
                    }
                    .buttonStyle(.borderedProminent)
                    .foregroundStyle(BiteScale.onSolid)
                    .buttonBorderShape(.capsule)
                    .tint(Theme.accent)
                    .controlSize(.small)
                }
                if let onEdit {
                    Button(action: onEdit) {
                        Image(systemName: "slider.horizontal.3")
                            .font(.subheadline.weight(.semibold))
                            .frame(width: 30, height: 30)
                            .background(Theme.well, in: .circle)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Edit spot"))
                }
                Button(action: onClose) {
                    Image(systemName: "xmark.circle.fill")
                        .font(.title3)
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Close"))
            }

            summary

            // Where it worked: the fish noted here, newest first.
            let catches = spot.catchEntries
            if !catches.isEmpty {
                Text("Your catches here")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .textCase(.uppercase)
                CatchStrip(entries: catches, showsDate: true)
            }

            if let ranked = outlook?.ranked, !ranked.isEmpty {
                Text("Best match right now")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .textCase(.uppercase)
                // On a phone the catches above already take a row: two fish, so the map stays in view.
                ForEach(ranked.prefix(sizeClass == .compact && !catches.isEmpty ? 2 : 3), id: \.species) { item in
                    Button {
                        guide = GuideRequest(species: item.species)
                    } label: {
                        SpeciesNowRow(item: item)
                            .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint(Text("Opens the fish guide"))
                }
                Text("Conditions that suit each fish, not a survey of this water.")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                AppleWeatherAttribution()
            } else if outlook != nil, Species.choices(for: spot.water, latitude: spot.latitude, longitude: spot.longitude).count < 2 {
                // None of the guide's fish is known here: nothing to rank, and no data missing.
                AppleWeatherAttribution()
            } else if isSalt, outlook != nil {
                // Weather is saved but no sea temperature has arrived for this spot yet.
                message("No sea temperature for this spot yet. Open it on the Spots tab while online.")
            } else {
                message("Open this spot on the Spots tab to download weather.")
            }
        }
        .modifier(SpotCardChrome(on: chrome))
        .countsForecastViewed(snapshot.hasWeather)
        .task(id: "\(spot.scoreKey)|\(lastPrefetch)") {
            await SpotSnapshot.load(spot) { snapshot = $0; loaded = true }
            loaded = true
        }
        .sheet(item: $guide) { FishGuideView(request: $0) }
    }

    private func message(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .font(.subheadline)
            .foregroundStyle(.secondary)
    }
}

private struct SpeciesNowRow: View {
    let item: SpeciesOutlook

    var body: some View {
        HStack(spacing: 12) {
            SpeciesThumb(species: item.species)
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: item.species.localizedName)
                    .font(.subheadline.weight(.semibold))
                Text(verbatim: BiteScale.label(item.index))
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(BiteScale.color(item.index))
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2)
                    .background(BiteScale.color(item.index).opacity(0.18), in: .capsule)
                    .overlay(Capsule().strokeBorder(BiteScale.color(item.index).opacity(0.35), lineWidth: 0.5))
            }
            Spacer()
            IndexGauge(index: item.index, size: 36)
        }
        .accessibilityElement(children: .combine)
    }
}

/// Reticle in the centre of the map: a dashed ring with a crosshair and a 4-decimal coordinate
/// capsule above it, clear of the pins that hang below their points.
private struct CrosshairReticle: View {
    let center: CLLocationCoordinate2D?

    private var coordinateText: String? {
        guard let center else { return nil }
        let latHemisphere = center.latitude >= 0 ? "N" : "S"
        let lonHemisphere = center.longitude >= 0 ? "E" : "W"
        let format = FloatingPointFormatStyle<Double>.number.precision(.fractionLength(4...4))
        let lat = abs(center.latitude).formatted(format)
        let lon = abs(center.longitude).formatted(format)
        // Isolated left to right: Arabic and Hebrew lines would move the letters to the wrong number.
        return "\u{2066}\(lat)° \(latHemisphere)  \(lon)° \(lonHemisphere)\u{2069}"
    }

    var body: some View {
        let ringSize: CGFloat = 44
        ZStack {
            Circle()
                .strokeBorder(style: StrokeStyle(lineWidth: 1.5, dash: [4, 4]))
                .frame(width: ringSize, height: ringSize)
            Rectangle()
                .frame(width: 18, height: 1.5)
            Rectangle()
                .frame(width: 1.5, height: 18)
            Circle()
                .frame(width: 4, height: 4)
        }
        .foregroundStyle(.white)
        .shadow(color: .black.opacity(0.55), radius: 2)
        .overlay(alignment: .bottom) {
            if let coordinateText {
                Text(verbatim: coordinateText)
                    .font(.caption2.monospacedDigit().weight(.medium))
                    .foregroundStyle(.primary)
                    .fixedSize()
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(.ultraThinMaterial, in: .capsule)
                    .overlay(Capsule().strokeBorder(Theme.stroke, lineWidth: 0.5))
                    .offset(y: -(ringSize + 6))
            }
        }
    }
}

/// Completes place queries via `MKLocalSearchCompleter` and resolves a chosen completion via `MKLocalSearch` without location permission.
@MainActor
@Observable
private final class PlaceSearchCompleter: NSObject, @MainActor MKLocalSearchCompleterDelegate {
    /// Set while the field is filled with the chosen place's name, which is not a new search.
    @ObservationIgnored private var isShowingChoice = false

    var query = "" {
        didSet {
            guard !isShowingChoice else { return }
            let trimmed = query.trimmingCharacters(in: .whitespaces)
            if trimmed.isEmpty {
                results = []
                completer.cancel()
            } else if completer.queryFragment != trimmed {
                completer.queryFragment = trimmed
            }
        }
    }

    private(set) var results: [MKLocalSearchCompletion] = []
    private let completer = MKLocalSearchCompleter()

    override init() {
        super.init()
        // Lakes, rivers and bays are "physical features", which the completer offers from iOS 18.
        if #available(iOS 18.0, *) {
            completer.resultTypes = [.address, .pointOfInterest, .physicalFeature]
        } else {
            completer.resultTypes = [.address, .pointOfInterest]
        }
        completer.delegate = self
    }

    func clear() {
        query = ""
        results = []
        completer.cancel()
    }

    func resolve(_ completion: MKLocalSearchCompletion) async -> MKCoordinateRegion? {
        let request = MKLocalSearch.Request(completion: completion)
        let search = MKLocalSearch(request: request)
        guard let response = try? await search.start() else { return nil }
        // The chosen name goes in the field without asking for suggestions again.
        completer.cancel()
        isShowingChoice = true
        query = completion.title
        isShowingChoice = false
        results = []
        if let item = response.mapItems.first {
            let coord = item.placemark.coordinate
            let span = response.boundingRegion.span.latitudeDelta > 0
                ? response.boundingRegion.span
                : MKCoordinateSpan(latitudeDelta: 0.08, longitudeDelta: 0.08)
            return MKCoordinateRegion(center: coord, span: span)
        }
        return response.boundingRegion
    }

    /// Return pressed before any suggestion arrived (slow network): a full search for the
    /// typed text, so the key never does nothing.
    func resolveTyped() async -> MKCoordinateRegion? {
        let text = query.trimmingCharacters(in: .whitespaces)
        guard !text.isEmpty else { return nil }
        let request = MKLocalSearch.Request()
        request.naturalLanguageQuery = text
        guard let response = try? await MKLocalSearch(request: request).start() else { return nil }
        completer.cancel()
        results = []
        if let item = response.mapItems.first {
            let span = response.boundingRegion.span.latitudeDelta > 0
                ? response.boundingRegion.span
                : MKCoordinateSpan(latitudeDelta: 0.08, longitudeDelta: 0.08)
            return MKCoordinateRegion(center: item.placemark.coordinate, span: span)
        }
        return nil
    }

    func completerDidUpdateResults(_ completer: MKLocalSearchCompleter) {
        results = completer.results
    }

    func completer(_ completer: MKLocalSearchCompleter, didFailWithError error: any Error) {
        results = []
    }
}


/// The card's own white panel, or none inside a system sheet.
private struct SpotCardChrome: ViewModifier {
    let on: Bool
    func body(content: Content) -> some View {
        if on { content.card(padding: 14) } else { content.frame(maxWidth: .infinity, alignment: .leading) }
    }
}
