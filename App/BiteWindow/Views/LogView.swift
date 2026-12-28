import BiteCore
import StoreKit
import SwiftData
import SwiftUI

/// Trip log. Ending a trip with zero fish is a single tap, because blank trips
/// are what make the catch-rate model honest.
struct LogView: View {
    @Query(sort: \Trip.startedAt, order: .reverse) private var trips: [Trip]
    @Query(sort: \Spot.createdAt) private var spots: [Spot]
    @Environment(\.modelContext) private var modelContext
    @Environment(\.requestReview) private var requestReview
    @Environment(\.scenePhase) private var scenePhase

    /// The trip with fish that just ended, offered for sharing for an hour or until the next one starts.
    @State private var justEnded: Trip?

    private var active: Trip? { trips.first { $0.isActive } }
    private var finished: [Trip] { trips.filter { !$0.isActive } }

    @Environment(\.horizontalSizeClass) private var sizeClass

    var body: some View {
        NavigationStack {
            ScrollView {
                // iPad and wide windows: the trip and totals beside the history, so the
                // screen is used rather than a phone-wide column in the middle.
                if sizeClass == .regular {
                    HStack(alignment: .top, spacing: Theme.gap * 1.5) {
                        VStack(alignment: .leading, spacing: Theme.gap) { tripSection; summarySections }
                            .frame(maxWidth: .infinity)
                        VStack(alignment: .leading, spacing: Theme.gap) { historySection }
                            .frame(maxWidth: .infinity)
                    }
                    .padding(.horizontal, Theme.cardPadding * 1.5)
                    .padding(.top, 8)
                } else {
                    LazyVStack(alignment: .leading, spacing: Theme.gap) {
                        tripSection
                        summarySections
                        historySection
                    }
                    .padding(.horizontal, Theme.cardPadding)
                    .padding(.top, 8)
                    .frame(maxWidth: Theme.readableWidth)
                    .frame(maxWidth: .infinity)
                }
            }
            .screenBackground()
            .onChange(of: scenePhase) {
                // Back after more than an hour: the moment to share has passed.
                if let trip = justEnded, trip.isGone || (trip.endedAt?.timeIntervalSinceNow ?? 0) < -3600 { justEnded = nil }
            }
            .navigationTitle("Journal")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { GuideButton() }
                ToolbarItem(placement: .topBarTrailing) { SettingsButton() }
            }
        }
    }

    @ViewBuilder private var tripSection: some View {
        if let trip = active {
            VStack(alignment: .leading, spacing: 8) {
                CardHeader(title: "Current trip")
                ActiveTripRow(trip: trip) { ended in
                    justEnded = nil
                    // After the card has moved to the history, never over a running
                    // trip; checked right before asking.
                    Task {
                        try? await Task.sleep(for: .milliseconds(800))
                        if ReviewPrompt.isDue(after: ended) {
                            requestReview()
                            UsageCounts.record(.ratingAsked)
                        } else if active == nil, !ended.isGone, ended.catchCount > 0 {
                            // One ask at a time: a rating request or Share, never both.
                            withAnimation { justEnded = ended }
                        }
                    }
                }
            }
        } else {
            // Waits for the forecast record, which may still be loading when the trip ends.
            if let trip = justEnded, !trip.isGone, trip.endedAt.map({ $0.timeIntervalSinceNow > -3600 }) == true,
               let share = TripShare(trip: trip) {
                EndedTripCard(share: share) { withAnimation { justEnded = nil } }
            }
            StartTripMenu(spots: spots) { spot in
                justEnded = nil
                modelContext.insert(Trip(spot: spot))
                try? modelContext.save()
                // No "how did it go?" for this spot while the trip runs.
                Task { await BiteAlerts.reschedule() }
            }
        }
    }

    @ViewBuilder private var summarySections: some View {
        if !finished.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                CardHeader(title: "Totals")
                TotalsGrid(finished: finished)
            }
            VStack(alignment: .leading, spacing: 8) {
                CardHeader(title: "Was the forecast right?")
                ForecastCheckCard(summary: Scorecard.summary(finished.compactMap(\.scoreRecord)))
            }
        }
    }

    private var historySection: some View {
        VStack(alignment: .leading, spacing: 8) {
            CardHeader(title: "History")
            if finished.isEmpty {
                Text("No finished trips yet. Log every trip, blank ones included.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .card()
            } else {
                LazyVStack(spacing: 10) {
                    ForEach(finished) { trip in
                        TripHistoryCard(trip: trip) {
                            CatchPhotos.remove(trip.catchDetails)
                            modelContext.delete(trip)
                            try? modelContext.save()
                        }
                    }
                }
            }
        }
    }
}

/// Right after a trip with fish: what it was and one big Share button.
private struct EndedTripCard: View {
    let share: TripShare
    let onClose: () -> Void
    @State private var thumbnail: Image?

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .top, spacing: 14) {
                Label {
                    Text(verbatim: share.catches.localDigits).monospacedDigit()
                } icon: {
                    Image(systemName: "fish.fill")
                }
                .font(.largeTitle.bold())
                .foregroundStyle(Theme.accent)
                .accessibilityLabel(Text("Fish caught: \(share.catches)"))
                Spacer(minLength: 8)
                Button("Close", systemImage: "xmark", action: onClose)
                    .labelStyle(.iconOnly)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(.rect)
                    .buttonStyle(.plain)
            }
            Text("Forecast \(Int(share.index.rounded())) · \(BiteScale.label(share.index))")
                .font(.subheadline)
                .foregroundStyle(.secondary)
            ShareLink(item: share,
                      message: Text(verbatim: AppAbout.app.storeLink(place: "win").absoluteString),
                      preview: SharePreview(Text(verbatim: "BiteCurve"), image: thumbnail ?? Image(systemName: "fish.fill"))) {
                Label("Share", systemImage: "square.and.arrow.up")
                    .font(.headline)
                    .padding(.vertical, 6)
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(CountedShareStyle(style: .bordered))
            .controlSize(.large)
            .tint(Theme.accent)
            .accessibilityIdentifier("ended-trip-share")
            .task { thumbnail = share.uiImage(scale: 1).map { Image(uiImage: $0) } }
        }
        .card()
    }
}

private struct StartTripMenu: View {
    let spots: [Spot]
    let onStart: (Spot?) -> Void

    var body: some View {
        Menu {
            ForEach(spots) { spot in
                Button(spot.name) { onStart(spot) }
            }
            Button("No spot") { onStart(nil) }
        } label: {
            Label("Start trip", systemImage: "play.fill")
                .font(.title3.weight(.semibold))
                // White on the light-mode teal, near-black on the bright dark-mode teal.
                .foregroundStyle(BiteScale.onSolid)
                .padding(.vertical, 16)
                .padding(.horizontal, 20)
                .frame(maxWidth: .infinity, minHeight: 56)
                .background(Theme.accent, in: .rect(cornerRadius: Theme.cardRadius, style: .continuous))
                .contentShape(.rect(cornerRadius: Theme.cardRadius, style: .continuous))
        }
    }
}

private struct ActiveTripRow: View {
    @Bindable var trip: Trip
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// Told when the trip ends (the Log tab may ask for a rating).
    var onEnded: (Trip) -> Void = { _ in }
    @State private var confirmsTakingBack = false

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: trip.spot?.name ?? String(localized: "No spot"))
                    .font(.headline)
                Text(trip.startedAt, style: .timer)
                    .font(.system(.largeTitle, design: .rounded).weight(.bold))
                    .monospacedDigit()
                    .foregroundStyle(Theme.accent)
                // On the spot's clock, like the fish times below it.
                Text("Started \(trip.startedAt.clock(in: trip.spot?.timeZone ?? .current))")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            VStack(alignment: .leading, spacing: 8) {
                // Each tap stamps the fish with the time, for the forecast check. One big
                // target for wet hands on a moving boat, and a separate small one to take a fish back.
                // Side by side normally; stacked at accessibility text sizes so the count stays whole.
                let large = dynamicTypeSize.isAccessibilitySize
                (large ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))) {
                    Button {
                        if trip.catchCount < 500 { trip.logCatch() }
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "plus")
                                .font(.title3.weight(.heavy))
                            Label("Fish caught: \(trip.catchCount)", systemImage: "fish.fill")
                                .font(.title3.weight(.bold))
                                .monospacedDigit()
                                .lineLimit(large ? nil : 1)
                                .minimumScaleFactor(0.7)
                                .fixedSize(horizontal: false, vertical: large)
                        }
                        .foregroundStyle(BiteScale.onSolid)
                        .padding(.vertical, 8)
                        .padding(.horizontal, 16)
                        .frame(maxWidth: .infinity, minHeight: 64)
                        .background(Theme.accent, in: .rect(cornerRadius: Theme.wellRadius, style: .continuous))
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .sensoryFeedback(.impact, trigger: trip.catchCount)
                    .accessibilityAdjustableAction { direction in
                        switch direction {
                        case .increment: if trip.catchCount < 500 { trip.logCatch() }
                        case .decrement: takeBack()
                        @unknown default: break
                        }
                    }

                    Button {
                        takeBack()
                    } label: {
                        Image(systemName: "minus")
                            .font(.title3.weight(.bold))
                            .frame(maxWidth: large ? .infinity : 52)
                            .frame(height: large ? 52 : 64)
                            .background(Theme.card, in: .rect(cornerRadius: Theme.wellRadius, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: Theme.wellRadius, style: .continuous).strokeBorder(Theme.stroke, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                    .disabled(trip.catchCount == 0)
                    // The photo is gone for good, so one bumped tap must not take it.
                    .confirmationDialog("Remove the photo and notes of this fish?", isPresented: $confirmsTakingBack, titleVisibility: .visible) {
                        Button("Remove details", role: .destructive) { removeLast() }
                    }
                    // The minus symbol carries the system's own spoken label, so Voice Control
                    // and Switch Control reach it too; VoiceOver can also swipe down on the catch button.
                }
                if let times = trip.completeCatchTimes, !times.isEmpty {
                    CatchTimesLine(times: times, timeZone: trip.spot?.timeZone ?? .current)
                }
                // A fish with its photo, size and bait; the plain plus stays the fast way.
                CatchStrip(entries: trip.catchDetails.reversed().map { .init(trip: trip, detail: $0) }, addTo: trip)
                    .padding(.top, 2)
            }
            .well()

            PlannedQuestion(planned: $trip.planned)

            Button {
                end()
            } label: {
                Group {
                    if trip.catchCount == 0 { Text("End trip — no fish") } else { Text("End trip") }
                }
                .font(.headline)
                .padding(.vertical, 6)
                .frame(maxWidth: .infinity)
            }
            // Secondary and set apart, so a bumped thumb never ends the trip.
            .buttonStyle(.bordered)
            .controlSize(.large)
            .tint(Theme.ink2)
            .padding(.top, 4)
        }
        .card()
    }

    private func takeBack() {
        if trip.takingBackLosesDetails { confirmsTakingBack = true } else { removeLast() }
    }

    private func removeLast() {
        trip.removeLastCatch()
        trip.trimCatchDetails()
    }

    private func end() {
        let ended = trip
        TripRecorder.end(ended)
        UsageCounts.record(.tripLogged)
        try? ended.modelContext?.save()
        onEnded(ended)
    }
}

/// "Planned from forecast?" with Yes and No. Optional: tapping the chosen answer again clears it.
private struct PlannedQuestion: View {
    @Binding var planned: Bool?

    var body: some View {
        HStack(spacing: 8) {
            Text("Planned from forecast?")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
            pill(true, Text("Yes"))
            pill(false, Text("No"))
        }
        .accessibilityElement(children: .contain)
    }

    private func pill(_ value: Bool, _ label: Text) -> some View {
        let on = planned == value
        return Button {
            planned = on ? nil : value
        } label: {
            label
                .font(.subheadline.weight(.semibold))
                .padding(.horizontal, 14)
                .frame(minHeight: 44)
                .foregroundStyle(on ? BiteScale.onSolid : Theme.ink2)
                .background(on ? AnyShapeStyle(Theme.accent) : AnyShapeStyle(Theme.well), in: .capsule)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// The times the fish came, on the spot's clock.
private struct CatchTimesLine: View {
    let times: [Date]
    let timeZone: TimeZone

    var body: some View {
        Text(verbatim: times.map { $0.clock(in: timeZone) }.joined(separator: " · "))
            .font(.footnote)
            .monospacedDigit()
            .foregroundStyle(.secondary)
            .lineLimit(3)
            .accessibilityLabel(Text("Fish caught at"))
            .accessibilityValue(Text(verbatim: times.map { $0.clock(in: timeZone) }.joined(separator: ", ")))
    }
}

/// Was the forecast right? Fishing hours and fish from the log, filed under the bite index the
/// forecast gave for each moment.
private struct ForecastCheckCard: View {
    let summary: Scorecard.Summary

    private func rate(_ value: Double?) -> String {
        value.map { $0.formatted(.number.precision(.fractionLength(1))) } ?? "–"
    }

    private func hours(_ value: Double) -> String {
        value.formatted(.number.precision(.fractionLength(value < 10 ? 1 : 0)))
    }

    private var verdict: String {
        let good = rate(summary.goodRate), slow = rate(summary.slowRate)
        switch summary.verdict {
        case .notEnough:
            return String(localized: "Tap plus each time you land a fish. After three hours in good forecasts and three in slow ones, this shows whether the forecast holds for you.")
        case .tracks:
            return String(localized: "The forecast holds for you: \(good) fish per hour when it was above 50, \(slow) when it was below.").localDigits
        case .flat:
            return String(localized: "No clear difference so far: \(good) fish per hour when the forecast was above 50, \(slow) when it was below.").localDigits
        case .inverse:
            return String(localized: "So far you catch more in slow forecasts: \(slow) fish per hour below 50, \(good) above.").localDigits
        }
    }

    private var verdictSymbol: (name: String, color: Color) {
        switch summary.verdict {
        case .notEnough: return ("hourglass", .secondary)
        case .tracks: return ("checkmark.seal.fill", BiteScale.color(70))
        case .flat: return ("equal.circle.fill", .secondary)
        case .inverse: return ("arrow.up.arrow.down.circle.fill", BiteScale.color(40))
        }
    }

    var body: some View {
        let peak = Scorecard.bandFloors.indices.compactMap { summary.rate(band: $0) }.max() ?? 0
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 10) {
                Image(systemName: verdictSymbol.name)
                    .font(.title3)
                    .foregroundStyle(verdictSymbol.color)
                    .accessibilityHidden(true)
                Text(verbatim: verdict)
                    .font(.subheadline)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if summary.trips > 0 {
                Grid(alignment: .leading, horizontalSpacing: 10, verticalSpacing: 8) {
                    GridRow {
                        Text("Forecast")
                        Text("Hours").gridColumnAlignment(.trailing)
                        Text("Fish").gridColumnAlignment(.trailing)
                        Text("Per hour").gridColumnAlignment(.trailing)
                    }
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .textCase(.uppercase)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)

                    ForEach(Scorecard.bandFloors.indices.reversed(), id: \.self) { band in
                        let sample = Scorecard.bandFloors[band] + 1
                        GridRow {
                            VStack(alignment: .leading, spacing: 4) {
                                HStack(spacing: 6) {
                                    Image(systemName: BiteScale.symbol(sample))
                                        .font(.caption2.weight(.bold))
                                        .imageScale(.small)
                                        .foregroundStyle(BiteScale.color(sample))
                                    // Two lines rather than a cut-off label ("Au-dessus de la moyenne").
                                    Text(verbatim: BiteScale.label(sample))
                                        .lineLimit(2)
                                        .minimumScaleFactor(0.85)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                                // The bar is the catch rate, so a forecast that holds reads as a staircase.
                                GeometryReader { proxy in
                                    let share = peak > 0 ? (summary.rate(band: band) ?? 0) / peak : 0
                                    // On a visible track, so a band with no fish reads as zero, not as missing.
                                    ZStack(alignment: .leading) {
                                        Capsule().fill(Theme.well)
                                        Capsule().fill(BiteScale.color(sample))
                                            .frame(width: max(share > 0 ? 4 : 0, proxy.size.width * share))
                                    }
                                }
                                .frame(height: 6)
                                .accessibilityHidden(true)
                            }
                            Text(verbatim: hours(summary.hours[band]))
                            Text(verbatim: summary.catches[band].localDigits)
                            Text(verbatim: rate(summary.rate(band: band)))
                                .fontWeight(.semibold)
                        }
                        .font(.subheadline)
                        .monospacedDigit()
                        // Read as one row with its column names, which VoiceOver would otherwise skip.
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(Text(verbatim: BiteScale.label(sample)))
                        .accessibilityValue(Text(verbatim: "\(String(localized: "Hours")) \(hours(summary.hours[band])), \(String(localized: "Fish")) \(summary.catches[band].localDigits), \(String(localized: "Per hour")) \(rate(summary.rate(band: band)))"))
                    }
                }

                Text("Counts trips with timed fish and a saved forecast: \(summary.trips).")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .card()
    }
}

private struct TotalsGrid: View {
    let finished: [Trip]

    private let columns = Array(repeating: GridItem(.flexible(minimum: 80), spacing: 10), count: 3)

    var body: some View {
        let fish = finished.reduce(0) { $0 + $1.catchCount }
        let blanks = finished.filter { $0.catchCount == 0 }.count
        let blankShare = Double(blanks) / Double(finished.count)

        LazyVGrid(columns: columns, spacing: 10) {
            TotalStatCard(symbol: "figure.fishing", value: finished.count.localDigits, label: String(localized: "Trips"))
            TotalStatCard(symbol: "fish.fill", value: fish.localDigits, label: String(localized: "Fish"))
            TotalStatCard(symbol: "circle.dashed", value: blankShare.formatted(.percent.precision(.fractionLength(0))), label: String(localized: "Blank trips"))
        }
    }
}

private struct TotalStatCard: View {
    let symbol: String
    let value: String
    let label: String

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Image(systemName: symbol)
                .font(.subheadline.weight(.semibold))
                .symbolRenderingMode(.hierarchical)
                .foregroundStyle(Theme.accent)
                .accessibilityHidden(true)
            Text(verbatim: value)
                .font(.system(.title2, design: .rounded).weight(.bold))
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            Text(verbatim: label)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(2)
                .minimumScaleFactor(0.75)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .card(padding: 12)
        .accessibilityElement(children: .combine)
    }
}

private struct TripHistoryCard: View {
    let trip: Trip
    let onDelete: () -> Void
    /// Asked first: the trip's photos go with it for good.
    @State private var confirmsDelete = false

    private var spotName: String {
        trip.spot?.name ?? String(localized: "No spot")
    }

    private var dateAndDuration: String {
        let dateText = trip.startedAt.formatted(Date.FormatStyle(date: .abbreviated, time: .shortened), in: trip.spot?.timeZone ?? .current)
        let durationText = Measurement(value: trip.hours, unit: UnitDuration.hours)
            .formatted(.measurement(width: .abbreviated, usage: .asProvided, numberFormatStyle: .number.precision(.fractionLength(1))))
        return "\(dateText) · \(durationText)"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .top, spacing: 12) {
                    details
                    Spacer(minLength: 8)
                    badge
                }
                VStack(alignment: .leading, spacing: 10) {
                    details
                    badge
                }
            }
            if let times = trip.completeCatchTimes, !times.isEmpty {
                CatchTimesLine(times: times, timeZone: trip.spot?.timeZone ?? .current)
            }
            if trip.catchCount > 0 {
                CatchStrip(entries: trip.catchDetails.map { .init(trip: trip, detail: $0) }, addTo: trip)
            }
        }
        .card()
        .accessibilityElement(children: .contain)
        .accessibilityAction(named: Text("Delete")) { confirmsDelete = true }
        .contextMenu {
            Button(role: .destructive) {
                confirmsDelete = true
            } label: {
                Label("Delete", systemImage: "trash")
            }
        }
        .confirmationDialog(Text(verbatim: "\(spotName) · \(dateAndDuration)"), isPresented: $confirmsDelete, titleVisibility: .visible) {
            Button("Delete", role: .destructive, action: onDelete)
        }
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(verbatim: spotName)
                .font(.headline)
            Text(verbatim: dateAndDuration)
                .font(.footnote)
                .foregroundStyle(.secondary)
            if let index = trip.forecastIndex {
                HStack(spacing: 6) {
                    Image(systemName: BiteScale.symbol(index))
                        .font(.caption2.weight(.bold))
                        .imageScale(.small)
                        .foregroundStyle(BiteScale.color(index))
                        .accessibilityHidden(true)
                    Text("Forecast \(Int(index.rounded())) · \(BiteScale.label(index))")
                    if let share = TripShare(trip: trip) {
                        ShareLink(item: share,
                                  message: Text(verbatim: AppAbout.app.storeLink().absoluteString),
                                  preview: SharePreview(Text(verbatim: "BiteCurve"))) {
                            Image(systemName: "square.and.arrow.up")
                                .frame(minWidth: 44, minHeight: 32)
                                .contentShape(.rect)
                        }
                        .buttonStyle(CountedShareStyle(style: .automatic))
                        .labelStyle(.iconOnly)
                        // The card reads as one element; this names the button among its actions.
                        .accessibilityLabel(Text("Share"))
                    }
                }
                .font(.footnote)
                .foregroundStyle(.secondary)
            }
        }
    }

    @ViewBuilder
    private var badge: some View {
        if trip.catchCount == 0 {
            // Same shape as a catch badge, outlined: a blank trip counts too.
            Label {
                Text("Blank")
            } icon: {
                Image(systemName: "fish")
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(.secondary)
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .overlay(Capsule().strokeBorder(Color.secondary.opacity(0.45), style: StrokeStyle(lineWidth: 1.2, dash: [4, 3])))
        } else {
            Label {
                Text(verbatim: trip.catchCount.localDigits)
            } icon: {
                Image(systemName: "fish.fill")
            }
            .font(.headline)
            .monospacedDigit()
            .foregroundStyle(Theme.accent)
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(Theme.accent.opacity(0.15), in: .capsule)
        }
    }
}

