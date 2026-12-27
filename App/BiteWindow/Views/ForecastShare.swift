import BiteCore
import CoreTransferable
import SwiftUI
import UIKit

/// The app's reading direction for the shared pictures: ImageRenderer does not take it from the
/// app, so in Arabic, Hebrew and Urdu the pictures were laid out left to right.
enum ShareLayout {
    static var direction: LayoutDirection {
        let language = Bundle.main.preferredLocalizations.first ?? "en"
        return Locale.Language(identifier: language).characterDirection == .rightToLeft ? .rightToLeft : .leftToRight
    }
}

/// A day's forecast at a spot as a picture to send to a fishing partner: the index, the best
/// window and the date on a card, drawn only when the share sheet asks for it.
struct ForecastShare: Transferable {
    let spotName: String
    let day: Date
    let window: BiteWindow
    let timeZone: TimeZone

    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .png) { share in
            try await share.png()
        }
        .suggestedFileName { "BiteCurve \($0.spotName)" }
    }

    enum RenderError: Error { case failed }

    @MainActor
    private func png() throws -> Data {
        guard let data = uiImage(scale: 3)?.pngData() else { throw RenderError.failed }
        return data
    }

    @MainActor
    func uiImage(scale: CGFloat) -> UIImage? {
        let renderer = ImageRenderer(content: ForecastShareCard(share: self).environment(\.colorScheme, .dark)
            .environment(\.layoutDirection, ShareLayout.direction))
        renderer.scale = scale
        return renderer.uiImage
    }

    /// A small copy of the card for the share sheet's header.
    @MainActor
    var thumbnail: Image {
        uiImage(scale: 1).map(Image.init(uiImage:)) ?? Image(systemName: "fish.fill")
    }
}

/// The picture itself. Always the dark palette: it has to read in any chat.
struct ForecastShareCard: View {
    let share: ForecastShare

    var body: some View {
        let index = share.window.meanIndex
        VStack(alignment: .leading, spacing: 18) {
            HStack(spacing: 8) {
                Image(systemName: "fish.fill").foregroundStyle(Theme.accent)
                Text(verbatim: "BiteCurve").font(.headline)
                Spacer()
                Text(verbatim: share.day.formatted(.dateTime.weekday(.wide).month().day(), in: share.timeZone))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            Text(verbatim: share.spotName)
                .font(.title.bold())
                .lineLimit(2)
            HStack(spacing: 18) {
                IndexGauge(index: index, size: 96)
                VStack(alignment: .leading, spacing: 4) {
                    Text("Best window").font(.subheadline).foregroundStyle(.secondary)
                    Text(verbatim: "\(share.window.start.clock(in: share.timeZone)) – \(share.window.end.clock(in: share.timeZone))")
                        .font(.title2.bold())
                        .monospacedDigit()
                    Text(verbatim: BiteScale.label(index))
                        .font(.headline)
                        .foregroundStyle(BiteScale.color(index))
                }
            }
            HStack(alignment: .firstTextBaseline) {
                Text(verbatim: String(localized: "Bite index 0–100. An estimate, not a guarantee.").localDigits)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Spacer(minLength: 8)
                // The index is scored from WeatherKit data, so the picture carries the mark too.
                Text(verbatim: "\u{F8FF}Weather")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            ShareBrandLine()
        }
        .padding(24)
        .frame(width: 380, alignment: .leading)
        .foregroundStyle(.white)
        .background(Color(red: 0.027, green: 0.067, blue: 0.102))
    }
}

/// A finished trip as a picture: what the forecast said and what was caught. No spot name and
/// no place, so sharing it gives nothing away.
struct TripShare: Transferable {
    let day: Date
    let timeZone: TimeZone
    let index: Double
    let catches: Int
    let hours: Double

    /// Nil when the trip has no forecast to show.
    init?(trip: Trip) {
        guard let index = trip.forecastIndex else { return nil }
        day = trip.startedAt
        timeZone = trip.spot?.timeZone ?? .current
        self.index = index
        catches = trip.catchCount
        hours = trip.hours
    }

    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .png) { share in
            try await share.png()
        }
        .suggestedFileName { _ in "BiteCurve" }
    }

    /// The card as a picture; at scale 1 it is the preview in the share sheet.
    @MainActor
    func uiImage(scale: CGFloat) -> UIImage? {
        let renderer = ImageRenderer(content: TripShareCard(share: self).environment(\.colorScheme, .dark)
            .environment(\.layoutDirection, ShareLayout.direction))
        renderer.scale = scale
        return renderer.uiImage
    }

    @MainActor
    private func png() throws -> Data {
        guard let data = uiImage(scale: 3)?.pngData() else { throw ForecastShare.RenderError.failed }
        return data
    }
}

/// The trip picture. Always the dark palette, like the forecast card.
struct TripShareCard: View {
    let share: TripShare

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            HStack(spacing: 8) {
                Image(systemName: "fish.fill").foregroundStyle(Theme.accent)
                Text(verbatim: "BiteCurve").font(.headline)
                Spacer()
                Text(verbatim: share.day.formatted(.dateTime.weekday(.wide).month().day(), in: share.timeZone))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            HStack(spacing: 18) {
                IndexGauge(index: share.index, size: 96)
                VStack(alignment: .leading, spacing: 6) {
                    Text("Forecast \(Int(share.index.rounded())) · \(BiteScale.label(share.index))")
                        .font(.headline)
                        .foregroundStyle(BiteScale.color(share.index))
                    HStack(spacing: 8) {
                        Image(systemName: share.catches == 0 ? "fish" : "fish.fill")
                        if share.catches == 0 {
                            Text("Blank")
                        } else {
                            Text(verbatim: share.catches.localDigits).monospacedDigit()
                        }
                    }
                    .font(.largeTitle.bold())
                    Text(verbatim: Measurement(value: share.hours, unit: UnitDuration.hours)
                        .formatted(.measurement(width: .abbreviated, usage: .asProvided, numberFormatStyle: .number.precision(.fractionLength(1)))))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
            HStack(alignment: .firstTextBaseline) {
                Text(verbatim: String(localized: "Bite index 0–100. An estimate, not a guarantee.").localDigits)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Spacer(minLength: 8)
                // The index is scored from WeatherKit data, so the picture carries the mark too.
                Text(verbatim: "\u{F8FF}Weather")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            ShareBrandLine()
        }
        .padding(24)
        .frame(width: 380, alignment: .leading)
        .foregroundStyle(.white)
        .background(Color(red: 0.027, green: 0.067, blue: 0.102))
    }
}

/// The quiet last line of both pictures: where the app is, for whoever receives one.
private struct ShareBrandLine: View {
    var body: some View {
        Text(verbatim: "BiteCurve · \(Legal.shortStoreLink)")
            .font(.caption2)
            .foregroundStyle(.tertiary)
            .environment(\.layoutDirection, .leftToRight)
    }
}

/// `ShareLink` says nothing when it is pressed. This counts the press, also from VoiceOver or a
/// keyboard, and then opens the share sheet, in the look of `style`.
struct CountedShareStyle<Style: PrimitiveButtonStyle>: PrimitiveButtonStyle {
    let style: Style
    var onPress: () -> Void = {}

    func makeBody(configuration: Configuration) -> some View {
        Button {
            UsageCounts.record(.shareOpened)
            onPress()
            configuration.trigger()
        } label: {
            configuration.label
        }
        .buttonStyle(style)
    }
}
