import BiteCore
import Charts
import SwiftData
import SwiftUI

extension WaterType {
    var localizedName: String {
        switch self {
        case .warmFreshwater: return String(localized: "Warm freshwater")
        case .coldFreshwater: return String(localized: "Cold freshwater")
        case .inshoreSalt: return String(localized: "Inshore saltwater")
        case .offshore: return String(localized: "Offshore")
        }
    }
}

/// The Forecast tab: one card per saved spot with today's index, best window and the weather now.
/// In a wide window (an unfolded iPhone Duo) the cards stand in a column beside the forecast of
/// the spot they open; on a phone, and on the Duo's outer screen, a spot opens over the list.
struct SpotsView: View {
    @Environment(AppRouter.self) private var router
    var onAddSpot: () -> Void = {}
    @Query(sort: \Spot.createdAt) private var spots: [Spot]
    @Environment(\.modelContext) private var modelContext
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var opened: Spot?
    @Environment(EntitlementManager.self) private var entitlements
    @State private var showPlanner = false
    /// The spot whose settings sheet is open.
    @State private var editing: Spot?
    /// The spot whose deletion waits for a confirmation.
    @State private var deleting: Spot?
    /// "added", "today" or "best": the order of the rows.
    @AppStorage("spotSort") private var sortRaw = "added"
    @State private var sortKeys: [UUID: SortKey] = [:]
    @AppStorage(ForecastService.lastPrefetchKey) private var lastPrefetch = 0.0

    private struct SortKey {
        var today: Double
        var best: Double
    }

    /// The rows in the chosen order; spots without a saved forecast go last.
    private var sortedSpots: [Spot] {
        switch sortRaw {
        case "today": spots.sorted { (sortKeys[$0.id]?.today ?? -1) > (sortKeys[$1.id]?.today ?? -1) }
        case "best": spots.sorted { (sortKeys[$0.id]?.best ?? -1) > (sortKeys[$1.id]?.best ?? -1) }
        default: spots
        }
    }

    /// Today's index and the best day's, from the saved forecasts.
    private func loadSortKeys() {
        guard sortRaw != "added" else { return }
        let count = entitlements.isPro ? 10 : EntitlementManager.freeDays
        var keys: [UUID: SortKey] = [:]
        for spot in spots {
            guard let saved = ForecastService.shared.cached(latitude: spot.latitude, longitude: spot.longitude) else { continue }
            var context = spot.context
            // The tide counts at saltwater spots, as on their cards.
            if spot.isSalt { context.tide = ForecastService.shared.cachedTideStation(latitude: spot.latitude, longitude: spot.longitude) }
            let days = DayOutlooks.days(context: context, hours: saved.hours, calendar: spot.calendar, days: count)
                .map { $0.window?.meanIndex ?? 0 }
            keys[spot.id] = SortKey(today: days.first ?? 0, best: days.max() ?? 0)
        }
        withAnimation { sortKeys = keys }
    }
    /// The Pro plans, from the trial offer, the spot screen or the planner.
    @State private var showPaywall = false
    /// The open spot's forecast, day and scroll position, and the card at the top of the list.
    /// Kept here rather than in the screens, which are rebuilt when folding or unfolding the phone
    /// switches between one column and two.
    @State private var detail = SpotDetailState()
    @State private var listTop: UUID?
    /// How far from the leading edge an unfolded iPhone Duo folds; nil without a fold.
    @State private var foldX: CGFloat?
    /// Pushes the open spot again after folding (see `pushAgain`); a newer tap cancels it.
    @State private var pushTask: Task<Void, Never>?
    /// What `pushTask` will push, so unfolding again before it ran puts it back at once.
    @State private var pendingPush: PendingPush?

    private struct PendingPush {
        let spot: Spot?
        let planner: Bool
    }

    /// Two columns: a regular-width window with spots to show.
    private var isWide: Bool { horizontalSizeClass == .regular && !spots.isEmpty }

    /// The spot in the forecast column: the one tapped, else the first. One column shows a spot
    /// only when it was tapped.
    private var shownSpot: Spot? {
        let tapped = opened.flatMap { opened in opened.isGone ? nil : spots.first { $0.id == opened.id } }
        return isWide ? tapped ?? sortedSpots.first { !$0.isDeleted } : tapped
    }

    var body: some View {
        // A ZStack, not a Group: a Group would hand the sheet to each layout, and switching
        // layouts would close it. Here it stays open when the phone is folded or unfolded.
        ZStack {
            if isWide { columns } else { stack }
        }
        .sheet(isPresented: $showPaywall) { PaywallView() }
        .task(id: "\(sortRaw)|\(entitlements.isPro)|\(spots.map(\.scoreKey).joined())|\(lastPrefetch)") { loadSortKeys() }
        .onGeometryChange(for: CGFloat?.self) { Fold.position(in: $0) } action: { foldX = $0 }
        // Folded back to one column: what the forecast column showed is pushed over the list.
        .onChange(of: isWide) { _, wide in
            pushTask?.cancel()
            if wide {
                // Unfolded again before the push ran: back as it was.
                if let pending = pendingPush {
                    opened = pending.spot.flatMap { spot in spot.isGone ? nil : spots.first { $0.id == spot.id } }
                    showPlanner = pending.planner
                }
                pendingPush = nil
            } else {
                pushAgain()
            }
        }
        // The kept state follows the spot on screen: another spot gets a fresh one. Folding to
        // the list (no spot on screen) keeps it, so unfolding shows the same day and place.
        .onChange(of: shownSpot?.id, initial: true) { _, id in
            if let id, detail.spotID != id { detail = SpotDetailState(spotID: id) }
        }
        // From the map's card: this spot's forecast.
        .onChange(of: router.openSpotID, initial: true) {
            guard let id = router.openSpotID else { return }
            router.openSpotID = nil
            if let spot = spots.first(where: { $0.id == id }) { open(spot) }
        }
        // A spot deleted on another tab (the welcome sample, when the first own water replaces
        // it on the map) must not stay open here.
        .onChange(of: spots.map(\.id)) {
            if let spot = opened, spot.isGone { opened = nil }
            if let spot = pendingPush?.spot, spot.isGone { pendingPush = nil }
        }
    }

    /// The pushed spot; nil as soon as it is gone, before anything reads it again.
    private var openedIfAlive: Binding<Spot?> {
        Binding(get: { opened.flatMap { spot in spot.isGone ? nil : spot } }, set: { opened = $0 })
    }

    /// A new navigation stack does not push a spot or the planner that was already open before
    /// it existed; clearing them and setting them again a moment later does.
    private func pushAgain() {
        let spot = opened, planner = showPlanner
        guard spot != nil || planner else { return }
        var instant = Transaction()
        instant.disablesAnimations = true
        withTransaction(instant) {
            opened = nil
            showPlanner = false
        }
        pendingPush = PendingPush(spot: spot, planner: planner)
        pushTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(100))
            // Not if the user tapped something meanwhile, or the spot was deleted.
            guard !Task.isCancelled, opened == nil, !showPlanner else { return }
            pendingPush = nil
            let alive = spot.flatMap { spot in spot.isGone ? nil : spots.first { $0.id == spot.id } }
            withTransaction(instant) {
                opened = alive
                showPlanner = planner
            }
        }
    }

    /// Opens a spot. Another spot than the one shown starts on today, at the top; folding or
    /// unfolding the phone opens nothing, so it keeps the day and the scroll position.
    private func open(_ spot: Spot) {
        pushTask?.cancel()
        pendingPush = nil
        // From the list in one column always fresh, as before; in two columns fresh unless it
        // is the spot already shown with its own state.
        if spot.id != shownSpot?.id || detail.spotID != spot.id { detail = SpotDetailState(spotID: spot.id) }
        opened = spot
        showPlanner = false
    }

    /// In one column the planner is pushed over the list; in two it takes the forecast column.
    /// Either way no spot stays open under it, so folding shows the planner, not a spot.
    private func openPlanner() {
        pushTask?.cancel()
        pendingPush = nil
        detail = SpotDetailState()
        opened = nil
        showPlanner = true
    }

    /// One column: the cards, and a spot or the planner pushed over them.
    private var stack: some View {
        NavigationStack {
            Group {
                if spots.isEmpty {
                    ContentUnavailableView {
                        Label("No spots yet", systemImage: "mappin.and.ellipse")
                    } description: {
                        Text("Add a fishing spot from the Map tab to see its bite windows.")
                    } actions: {
                        Button("Add your first spot", action: onAddSpot)
                            .buttonStyle(.borderedProminent)
                            .foregroundStyle(BiteScale.onSolid)
                    }
                    .background(Theme.background.ignoresSafeArea())
                } else {
                    cardList(marking: nil)
                }
            }
            .navigationTitle("Spots")
            .navigationDestination(item: openedIfAlive) { spot in
                SpotDetailView(spot: spot, keeper: detail, paywall: $showPaywall)
            }
            .navigationDestination(isPresented: $showPlanner) { PlannerView(paywall: $showPaywall) }
            .toolbar { toolbarItems }
            // Once, for someone who came through the welcome screen: after the first spot of
            // their own has had time to show its forecast, offer the Pro trial.
            // By id, not by count: the first own water can replace the sample, one spot for one.
            .task(id: spots.map(\.id)) {
                guard trialOfferIsDue else { return }
                try? await Task.sleep(for: .seconds(8))
                // Not over a spot or the planner: wait until the list is in front again.
                while !Task.isCancelled, opened != nil || showPlanner {
                    try? await Task.sleep(for: .seconds(2))
                }
                guard !Task.isCancelled, !entitlements.isPro else { return }
                UserDefaults.standard.set(false, forKey: WelcomeView.offerTrialKey)
                showPaywall = true
            }
        }
    }

    /// See `WelcomeView.trialOfferIsDue`: one water of the person's own, the sample apart.
    private var trialOfferIsDue: Bool {
        WelcomeView.trialOfferIsDue(spotIDs: spots.map(\.id),
                                    sampleSpotID: UserDefaults.standard.string(forKey: WelcomeView.sampleSpotKey),
                                    isPro: entitlements.isPro,
                                    isArmed: UserDefaults.standard.bool(forKey: WelcomeView.offerTrialKey))
    }

    /// Two columns: the cards beside the forecast of the spot they open, or the planner.
    private var columns: some View {
        NavigationSplitView {
            cardList(marking: showPlanner ? nil : shownSpot)
                .navigationTitle("Spots")
                .toolbar { toolbarItems }
                // The list on one half of an unfolded Duo, the forecast on the other.
                .navigationSplitViewColumnWidth(min: 320, ideal: max(foldX ?? 380, 320), max: max(foldX ?? 0, 440))
        } detail: {
            NavigationStack {
                if showPlanner {
                    PlannerView(paywall: $showPaywall)
                } else if let spot = shownSpot {
                    SpotDetailView(spot: spot, keeper: detail, paywall: $showPaywall)
                }
            }
            // A spot or the planner starts with nothing pushed over it.
            .id(showPlanner ? "planner" : shownSpot?.id.uuidString ?? "")
            .environment(\.showsBesideList, true)
        }
        .navigationSplitViewStyle(.balanced)
        // As in one column, but the list is always in view beside the forecast: wait only while
        // the plans are already open or the planner is.
        .task(id: spots.map(\.id)) {
            guard trialOfferIsDue else { return }
            try? await Task.sleep(for: .seconds(8))
            while !Task.isCancelled, showPaywall || showPlanner {
                try? await Task.sleep(for: .seconds(2))
            }
            guard !Task.isCancelled, !entitlements.isPro else { return }
            UserDefaults.standard.set(false, forKey: WelcomeView.offerTrialKey)
            showPaywall = true
        }
    }

    /// The cards: a grid in one column, a single column beside the forecast in two, where the
    /// spot shown beside them is marked.
    private func cardList(marking shown: Spot?) -> some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 320, maximum: Theme.readableWidth), spacing: Theme.gap)],
                      spacing: Theme.gap) {
                ForEach(sortedSpots) { spot in
                    Button {
                        open(spot)
                    } label: {
                        SpotCard(spot: spot, isShown: spot.id == shown?.id)
                    }
                    .buttonStyle(.plain)
                    .contextMenu {
                        Button {
                            editing = spot
                        } label: {
                            Label("Edit spot", systemImage: "slider.horizontal.3")
                        }
                        Button(role: .destructive) {
                            deleting = spot
                        } label: {
                            Label("Delete", systemImage: "trash")
                        }
                    }
                    .accessibilityAction(named: Text("Edit spot")) { editing = spot }
                    .accessibilityAction(named: Text("Delete")) { deleting = spot }
                    .confirmationDialog("Delete this spot?", isPresented: Binding(get: { deleting?.id == spot.id }, set: { if !$0 { deleting = nil } }),
                                        titleVisibility: .visible) {
                        Button("Delete spot", role: .destructive) { delete(spot) }
                    } message: {
                        Text("Its trips stay in the Journal.")
                    }
                }
            }
            .scrollTargetLayout()
            .padding(.horizontal, 16)
            .padding(.top, 8)
            // The cards show WeatherKit readings (5.2.5). Outside the cards: each card is
            // one button, and a link inside it could not be tapped on its own.
            AppleWeatherAttribution()
                .frame(maxWidth: Theme.readableWidth, alignment: .leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 20)
                .padding(.vertical, 8)
        }
        .scrollPosition(id: $listTop)
        .screenBackground()
        .sheet(item: $editing) { spot in
            SpotEditSheet(spot: spot) { delete(spot) }
        }
        #if DEBUG
        // `-BCEditSpot YES` opens the first spot's settings (UI checks without taps).
        .onAppear { if UserDefaults.standard.bool(forKey: "BCEditSpot"), editing == nil { editing = sortedSpots.first } }
        #endif
    }

    @ToolbarContentBuilder private var toolbarItems: some ToolbarContent {
        if !spots.isEmpty {
            ToolbarItem(placement: .topBarLeading) {
                Menu {
                    Picker("Sort", selection: $sortRaw) {
                        Text("Date added").tag("added")
                        Text("Best today").tag("today")
                        Text("Best day ahead").tag("best")
                    }
                    Button(action: openPlanner) {
                        Label("Planner", systemImage: "calendar")
                    }
                } label: {
                    Label("Sort", systemImage: "arrow.up.arrow.down")
                }
            }
        }
        ToolbarItem(placement: .topBarTrailing) { GuideButton() }
        ToolbarItem(placement: .topBarTrailing) { SettingsButton() }
        ToolbarItem(placement: .primaryAction) {
            Button(action: onAddSpot) {
                Label("Add spot", systemImage: "plus")
            }
        }
    }

    /// The spot shown beside the list can be deleted from it: the forecast column moves on first,
    /// and with the last spot gone the planner closes too.
    private func delete(_ spot: Spot) {
        pushTask?.cancel()
        pendingPush = nil
        if spot.id == shownSpot?.id { detail = SpotDetailState() }
        if opened?.id == spot.id { opened = nil }
        if spots.count <= 1 { showPlanner = false }
        // Nothing on screen may still read the spot once it is gone.
        editing = nil
        deleting = nil
        modelContext.delete(spot)
        try? modelContext.save()
    }
}

extension EnvironmentValues {
    /// True in the forecast column beside the spot list, where the tab bar stays in view.
    @Entry var showsBesideList = false
}

/// The fold of an unfolded iPhone Duo, which content should keep off when the phone is half open.
enum Fold {
    /// The middle of a fold running top to bottom, in the proxy's space; nil without one.
    static func position(in proxy: GeometryProxy) -> CGFloat? {
        guard #available(iOS 27.1, *),
              let fold = proxy.reservedRegions(kind: .division, options: .includeInactive).first,
              fold.frame.height > fold.frame.width else { return nil }
        return fold.frame.midX
    }
}

/// What a spot card shows, worked out from one forecast.
struct SpotSnapshot {
    var today: BiteWindow?
    var tomorrow: BiteWindow?
    /// Today's curve, for the small chart.
    var points: [ScorePoint] = []
    /// Each day's index from today, as far as the forecast reaches.
    var days: [Double?] = []
    /// The day `days` starts with; the letters under the bars count from it, also after midnight.
    var firstDay = Date()
    var conditions: Conditions?
    /// Why the card shows a saved forecast; nil while it is live (or still loading).
    var unavailable: Forecast.Unavailable?
    var savedAt: Date?
    /// False before the first download, when the score rests on sun, moon and tide alone.
    var hasWeather = false

    init() {}

    init(spot: Spot, context: SpotContext, forecast: Forecast, now: Date = Date(), calendar: Calendar = .current) {
        let days = DayOutlooks.days(context: context, hours: forecast.hours, calendar: calendar, days: 10, now: now)
        guard days.count >= 2 else { return }
        self.days = days.map { $0.window?.meanIndex }
        firstDay = now
        hasWeather = !forecast.hours.isEmpty
        points = days[0].points
        self.today = days[0].window
        self.tomorrow = days[1].window
        conditions = Conditions(at: now, hours: forecast.hours, latitude: spot.latitude, longitude: spot.longitude, calendar: calendar)
        if forecast.source == .cached {
            unavailable = forecast.unavailable
            savedAt = forecast.fetchedAt
        }
    }
}

/// One spot on the Forecast tab.
private struct SpotCard: View {
    let spot: Spot
    /// Its forecast is the one in the column beside the list.
    var isShown = false
    @Environment(EntitlementManager.self) private var entitlements
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var snapshot = SpotSnapshot()
    @State private var loaded = false
    /// Changes when forecasts are downloaded again, so the card reloads.
    @AppStorage(ForecastService.lastPrefetchKey) private var lastPrefetch = 0.0

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: spot.name)
                        .font(.title3.weight(.bold))
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                    if spot.isGuestSample { SampleSpotLabel() }
                    Text(verbatim: "\(spot.species.localizedName) · \(spot.water.localizedName)")
                        .font(.subheadline)
                        .foregroundStyle(Theme.ink2)
                        .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 2)
                }
                Spacer(minLength: 8)
                IndexGauge(index: (snapshot.today ?? snapshot.tomorrow)?.meanIndex, size: 56)
            }
            windowPill
            // The days ahead at a glance; the free tier's days only, the rest as stubs.
            OutlookBars(days: snapshot.days.enumerated().map { entitlements.isPro || $0.offset < EntitlementManager.freeDays ? $0.element : nil }, firstDay: snapshot.firstDay, timeZone: spot.timeZone)
            if let unavailable = snapshot.unavailable {
                Group {
                    if let saved = snapshot.savedAt {
                        let ago = saved.formatted(.relative(presentation: .named))
                        if unavailable == .serviceBusy {
                            Label("Weather service busy — forecast saved \(ago)", systemImage: "clock.arrow.circlepath")
                        } else {
                            Label("Offline — forecast saved \(ago)", systemImage: "wifi.slash")
                        }
                    } else if unavailable == .serviceBusy {
                        Label("Weather service busy — no saved forecast. Sun, moon and tide only.", systemImage: "clock.arrow.circlepath")
                    } else {
                        Label("No weather data — sun, moon and tide only", systemImage: "wifi.slash")
                    }
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }
        }
        .card()
        .overlay {
            if isShown {
                RoundedRectangle(cornerRadius: Theme.cardRadius, style: .continuous).strokeBorder(Theme.accent, lineWidth: 2)
            }
        }
        .contentShape(.rect(cornerRadius: Theme.cardRadius))
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isShown ? .isSelected : [])
        .countsForecastViewed(snapshot.hasWeather)
        .task(id: "\(spot.scoreKey)|\(lastPrefetch)") { await load() }
    }

    /// Today's best window, or why there is none.
    @ViewBuilder private var windowPill: some View {
        if let window = snapshot.today, !window.isWorthPlanning {
            // A slow day has no window worth planning around: say so instead of naming one.
            Label("Slow day", systemImage: "moon.zzz.fill")
                .font(.callout.weight(.bold))
                .foregroundStyle(Theme.ink2)
                .padding(.vertical, 8)
                .padding(.horizontal, 12)
                .background(Theme.well, in: .capsule)
        } else if let window = snapshot.today {
            let color = BiteScale.color(window.meanIndex)
            Label {
                Text(verbatim: "\(window.start.clock(in: spot.timeZone)) – \(window.end.clock(in: spot.timeZone))")
                    .monospacedDigit()
            } icon: {
                Image(systemName: "clock.fill")
            }
            .font(.callout.weight(.bold))
            .foregroundStyle(color)
            .padding(.vertical, 8)
            .padding(.horizontal, 12)
            .background(color.opacity(0.14), in: .capsule)
            .accessibilityLabel(Text("Best today \(window.start.clock(in: spot.timeZone)) – \(window.end.clock(in: spot.timeZone))"))
        } else if let tomorrow = snapshot.tomorrow {
            // Today is nearly over: the next window, tomorrow's, instead of an empty card.
            let color = BiteScale.color(tomorrow.meanIndex)
            Label {
                Text("Tomorrow") + Text(verbatim: " · \(tomorrow.start.clock(in: spot.timeZone)) – \(tomorrow.end.clock(in: spot.timeZone))")
            } icon: {
                Image(systemName: "clock")
            }
            .monospacedDigit()
            .font(.callout.weight(.bold))
            .foregroundStyle(color)
            .padding(.vertical, 8)
            .padding(.horizontal, 12)
            .background(color.opacity(0.14), in: .capsule)
        } else {
            // Sun and moon fill any gap in the weather, so a missing window means the day is nearly over.
            if loaded {
                Text("Not enough forecast left for today.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            } else {
                // The pill's own shape while loading, so nothing moves when the times arrive.
                Label { Text(verbatim: "00:00 – 00:00").monospacedDigit() } icon: { Image(systemName: "clock.fill") }
                    .font(.callout.weight(.bold))
                    .padding(.vertical, 8)
                    .padding(.horizontal, 12)
                    .redacted(reason: .placeholder)
                    .accessibilityLabel(Text("Loading…"))
            }
        }
    }

    private func load() async {
        await SpotSnapshot.load(spot) { snapshot = $0; loaded = true }
    }
}

/// Today's curve without axes: the best window shaded, so the peak lines up with the times
/// beside it, a dashed neutral 50, and a dot at the current time.
struct MiniCurve: View {
    let points: [ScorePoint]
    let window: BiteWindow?
    let color: Color

    var body: some View {
        let now = Date()
        let current = points.min { abs($0.time.timeIntervalSince(now)) < abs($1.time.timeIntervalSince(now)) }
        Chart {
            if let window {
                RectangleMark(xStart: .value("Window start", window.start), xEnd: .value("Window end", window.end))
                    .foregroundStyle(color.opacity(0.16))
            }
            RuleMark(y: .value("Neutral", 50))
                .lineStyle(StrokeStyle(lineWidth: 1, dash: [2, 3]))
                .foregroundStyle(Color.secondary.opacity(0.45))
            ForEach(points, id: \.time) { point in
                AreaMark(x: .value("Time", point.time), y: .value("Index", point.index))
                    .interpolationMethod(.monotone)
                    .foregroundStyle(LinearGradient(colors: [color.opacity(0.25), color.opacity(0.0)], startPoint: .top, endPoint: .bottom))
                LineMark(x: .value("Time", point.time), y: .value("Index", point.index))
                    .interpolationMethod(.monotone)
                    .foregroundStyle(color)
                    .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round))
            }
            if let current, abs(current.time.timeIntervalSince(now)) < 3600 {
                PointMark(x: .value("Time", current.time), y: .value("Index", current.index))
                    .symbolSize(36)
                    .foregroundStyle(color)
            }
        }
        .chartYScale(domain: 0...100)
        .chartXAxis(.hidden)
        .chartYAxis(.hidden)
        .chartLegend(.hidden)
        .accessibilityHidden(true)
    }
}

extension SpotSnapshot {
    /// Fills a spot's snapshot in steps: the saved forecast at once, then the download, then
    /// again with the water estimate. Shared by the Spots rows and the map's spot sheet.
    @MainActor static func load(_ spot: Spot, update: (SpotSnapshot) -> Void) async {
        var context = spot.context
        if let saved = ForecastService.shared.cached(latitude: spot.latitude, longitude: spot.longitude) {
            update(SpotSnapshot(spot: spot, context: context, forecast: saved, calendar: spot.calendar))
        }
        // Tide and forecast at the same time: with no signal each can take the full timeout.
        let (latitude, longitude, isSalt) = (spot.latitude, spot.longitude, spot.isSalt)
        async let tideRequest = isSalt ? ForecastService.shared.tideStation(latitude: latitude, longitude: longitude) : nil
        async let forecastRequest = ForecastService.shared.forecast(latitude: latitude, longitude: longitude)
        let (tide, forecast) = await (tideRequest, forecastRequest)
        // Deleted during the download: there is no card to fill any more.
        guard !spot.isGone else { return }
        context.tide = tide
        update(SpotSnapshot(spot: spot, context: context, forecast: forecast, calendar: spot.calendar))
        // The water estimate feeds the score; the context is rebuilt once it is in.
        await ForecastService.shared.waterEstimate(latitude: latitude, longitude: longitude, isSalt: isSalt)
        guard !spot.isGone else { return }
        context = spot.context
        context.tide = tide
        update(SpotSnapshot(spot: spot, context: context, forecast: forecast, calendar: spot.calendar))
        await SpotTimeZone.resolveIfNeeded(spot)
    }
}
