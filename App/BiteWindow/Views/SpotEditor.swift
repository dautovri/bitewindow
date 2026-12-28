import BiteCore
import SwiftData
import SwiftUI

/// The spot's own settings: name, fish, water, bank and water temperature. One card, shown at
/// the bottom of the day screen and in `SpotEditSheet` (from the map and the Spots list).
struct SpotEditor: View {
    @Bindable var spot: Spot
    /// The day screen has the name in its title bar; the sheet edits it here.
    var showsName = false
    /// Where the water temperature in the score comes from.
    @State private var waterReading: Spot.WaterReading?
    /// What is typed in the water temperature field (see `storeWaterTemperature`).
    @State private var waterText = ""
    @FocusState private var editsWater: Bool
    /// The reading before this edit, which a number out of range goes back to.
    @State private var earlierWaterTempC: Double?

    /// The side of the water the angler stands on, as the bearing from open water to that bank.
    private static let banks: [(degrees: Double, name: LocalizedStringKey)] = [
        (0, "North bank"), (45, "Northeast bank"), (90, "East bank"), (135, "Southeast bank"),
        (180, "South bank"), (225, "Southwest bank"), (270, "West bank"), (315, "Northwest bank"),
    ]

    /// The unit the forecast shows temperatures in (°F in the US), so the field matches it.
    private var temperatureUnit: UnitTemperature { UnitTemperature(forLocale: .current, usage: .weather) }

    /// The measured water temperature as the angler types it, in that unit. Kept as text
    /// while typing ("68." must not lose its dot); every valid state is stored in °C at once,
    /// an empty field goes back to the estimate, and anything else to the reading before the edit
    /// ("45" °C must not leave the "4" typed on the way). Comma and dot both count as the decimal mark.
    private func storeWaterTemperature(_ text: String) {
        // The shown value is rounded; storing it unchanged would drift the reading.
        guard !spot.isGone, text != waterTemperatureString() else { return }
        if text.trimmingCharacters(in: .whitespaces).isEmpty {
            spot.waterTempC = nil
            return
        }
        let celsius = TypedNumber.value(text).map { Measurement(value: $0, unit: temperatureUnit).converted(to: .celsius).value }
        // Liquid water an angler can fish in.
        spot.waterTempC = celsius.flatMap { (-3...40).contains($0) ? $0 : nil } ?? earlierWaterTempC
    }

    private func waterTemperatureString() -> String {
        guard let celsius = spot.waterTempC else { return "" }
        let value = Measurement(value: celsius, unit: UnitTemperature.celsius).converted(to: temperatureUnit).value
        return value.formatted(.number.precision(.fractionLength(0...1)).grouping(.never))
    }

    /// The estimate in use, shown greyed in the empty field ("≈ 6").
    private var estimatePrompt: String? {
        guard let waterReading, !waterReading.isMeasured else { return nil }
        let value = Measurement(value: waterReading.tempC, unit: UnitTemperature.celsius).converted(to: temperatureUnit).value
        return "≈ " + value.formatted(.number.precision(.fractionLength(0)))
    }

    /// Says where the temperature in the score comes from.
    private var waterSourceNote: String? {
        switch waterReading {
        case .satellite: return String(localized: "Estimated from NOAA satellite sea-surface data. Type your own reading to replace it.")
        case .modelled: return String(localized: "Estimated from the last 30 days of air temperature. Type your own reading to replace it.").localDigits
        case .measured: return String(localized: "Your reading. Clear the field to go back to the estimate.")
        case nil: return nil
        }
    }

    var body: some View {
        VStack(spacing: 6) {
            if showsName {
                LabeledContent("Name") {
                    TextField("Name", text: $spot.name)
                        .multilineTextAlignment(.trailing)
                        .foregroundStyle(Theme.accent)
                        .submitLabel(.done)
                }
                .padding(.vertical, 6)
                Divider().overlay(Theme.stroke)
            }
            LabeledContent("Target species") {
                Picker("Target species", selection: $spot.species) {
                    ForEach(spot.speciesChoices, id: \.self) { Text(verbatim: $0.localizedName).tag($0) }
                }
                .labelsHidden()
                .pickerStyle(.menu)
                .fixedSize()
            }
            Divider().overlay(Theme.stroke)
            LabeledContent("Water") {
                Picker("Water", selection: $spot.water) {
                    ForEach(WaterType.allCases, id: \.self) { Text(verbatim: $0.localizedName).tag($0) }
                }
                .labelsHidden()
                .pickerStyle(.menu)
                .fixedSize()
            }
            Divider().overlay(Theme.stroke)
            // Wind blowing onto the bank you stand on scores higher than wind off it.
            LabeledContent("Bank you fish from") {
                Picker("Bank you fish from", selection: $spot.bankBearingDeg) {
                    Text("Not set").tag(Double?.none)
                    ForEach(Self.banks, id: \.degrees) { bank in
                        Text(bank.name).tag(Double?.some(bank.degrees))
                    }
                }
                .labelsHidden()
                .pickerStyle(.menu)
                .fixedSize()
            }
            Divider().overlay(Theme.stroke)
            LabeledContent("Water temperature") {
                HStack(spacing: 4) {
                    TextField(text: $waterText, prompt: Text(verbatim: estimatePrompt ?? String(localized: "Optional"))) {
                        Text("Water temperature")
                    }
                    .keyboardType(.decimalPad)
                    .focused($editsWater)
                    .multilineTextAlignment(.trailing)
                    .foregroundStyle(Theme.accent)
                    .frame(maxWidth: 80)
                    Text(verbatim: temperatureUnit.symbol)
                        .foregroundStyle(.secondary)
                }
                // Looks like a field to type in, next to the pickers above it.
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Theme.well, in: .rect(cornerRadius: Theme.wellRadius, style: .continuous))
            }
            .padding(.vertical, 6)
            if let waterSourceNote {
                Text(verbatim: waterSourceNote)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .tint(Theme.accent)
        .card()
        .task(id: spot.waterRaw) {
            // A water changed to another habitat cannot keep its fish.
            spot.alignSpeciesWithWater()
            waterReading = spot.waterReading
            await ForecastService.shared.waterEstimate(latitude: spot.latitude, longitude: spot.longitude, isSalt: spot.isSalt)
            guard !Task.isCancelled else { return }
            waterReading = spot.waterReading
        }
        .onChange(of: spot.waterTempC) { waterReading = spot.waterReading }
        .onChange(of: editsWater) {
            guard !spot.isGone else { return }
            // Done: the field shows what is stored, not a number that was refused.
            if editsWater { earlierWaterTempC = spot.waterTempC } else { waterText = waterTemperatureString() }
        }
        .onChange(of: waterText) { storeWaterTemperature(waterText) }
        .onAppear { waterText = waterTemperatureString() }
    }
}

/// The spot's settings as a sheet, so they can be changed from the map and the Spots list
/// without opening the day screen and scrolling to its end.
struct SpotEditSheet: View {
    @Bindable var spot: Spot
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var modelContext
    /// Removes the spot; without it (on the map) the sheet offers no delete.
    var onDelete: (() -> Void)? = nil
    @State private var confirmsDelete = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Theme.gap) {
                    SpotEditor(spot: spot, showsName: true)
                    if onDelete != nil {
                        Button(role: .destructive) {
                            confirmsDelete = true
                        } label: {
                            Label("Delete spot", systemImage: "trash")
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 6)
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.large)
                    }
                }
                .padding(.horizontal, Theme.cardPadding)
                .padding(.top, 8)
                .frame(maxWidth: Theme.readableWidth)
                .frame(maxWidth: .infinity)
            }
            .screenBackground()
            .navigationTitle("Edit spot")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .confirmationDialog("Delete this spot?", isPresented: $confirmsDelete, titleVisibility: .visible) {
                Button("Delete spot", role: .destructive) {
                    dismiss()
                    onDelete?()
                }
            } message: {
                Text("Its trips stay in the Journal.")
            }
        }
        .presentationDetents([.medium, .large])
        .onDisappear {
            // Done or swiped away: a spot never ends up without a name.
            guard spot.modelContext != nil, !spot.isDeleted else { return }
            if spot.name.trimmingCharacters(in: .whitespaces).isEmpty { spot.name = String(localized: "Spot") }
            try? modelContext.save()
        }
    }
}
