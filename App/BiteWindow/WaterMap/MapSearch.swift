import MapKit
import SwiftUI

/// Floating search field over the map with a material background.
struct SearchBar: View {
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
struct SearchSuggestionsList: View {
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

/// Completes place queries via `MKLocalSearchCompleter` and resolves a chosen completion via `MKLocalSearch` without location permission.
@MainActor
@Observable
final class PlaceSearchCompleter: NSObject, @MainActor MKLocalSearchCompleterDelegate {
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
