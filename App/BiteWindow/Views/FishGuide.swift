import BiteCore
import Charts
import SwiftUI
import UIKit

/// The fish guide's text, read once from `FishGuide/fishguide.json` and the phone's language
/// file (built by tools/fishguide/build.py). English fills anything a translation lacks.
final class FishGuide: Sendable {
    static let shared = FishGuide()

    struct Credit: Decodable, Hashable {
        let author: String
        let license: String
        let source: String?
    }

    struct LookAlike: Decodable, Hashable {
        let id: String
        let tell: String
    }

    struct Length: Decodable, Hashable {
        let typical: [Double]
        let max: Double
    }

    struct Entry: Decodable, Hashable {
        let id: String
        let scientific: String
        let regions: [String: String]
        let iucn: String?
        let wikidata: String?
        let lengthCm: Length
        var lookAlikes: [LookAlike]
        var baits: [String]
        var lures: [String]
        let photo: Bool
        let photoCredit: Credit?
        var name: String
        var summary: String
        var identify: String
        var `where`: String
        var when: String
        var tactics: String
        var eating: String
        var care: String
    }

    private struct File: Decodable { let species: [Entry] }

    /// One language's overrides: any field may be missing.
    private struct Translation: Decodable {
        let name: String?, summary: String?, identify: String?, `where`: String?, when: String?
        let tactics: String?, eating: String?, care: String?
        let baits: [String]?, lures: [String]?
        let lookAlikes: [String: String]?
    }

    let entries: [String: Entry]

    private init() {
        var entries: [String: Entry] = [:]
        if let url = Bundle.main.url(forResource: "fishguide", withExtension: "json"),
           let data = try? Data(contentsOf: url),
           let file = try? JSONDecoder().decode(File.self, from: data) {
            for entry in file.species { entries[entry.id] = entry }
        }
        if let language = Self.language(),
           let url = Bundle.main.url(forResource: "fishguide.\(language)", withExtension: "json"),
           let data = try? Data(contentsOf: url),
           let translations = try? JSONDecoder().decode([String: [String: Translation]].self, from: data)["species"] {
            for (id, t) in translations {
                guard var e = entries[id] else { continue }
                if let v = t.name, !v.isEmpty { e.name = v }
                if let v = t.summary { e.summary = v }
                if let v = t.identify { e.identify = v }
                if let v = t.where { e.where = v }
                if let v = t.when { e.when = v }
                if let v = t.tactics { e.tactics = v }
                if let v = t.eating { e.eating = v }
                if let v = t.care { e.care = v }
                if let v = t.baits, v.count == e.baits.count { e.baits = v }
                if let v = t.lures, v.count == e.lures.count { e.lures = v }
                if let tells = t.lookAlikes {
                    e.lookAlikes = e.lookAlikes.map { LookAlike(id: $0.id, tell: tells[$0.id] ?? $0.tell) }
                }
                entries[id] = e
            }
        }
        self.entries = entries
    }

    /// The app's language as the guide files name it (`de`, `pt-BR`, `zh-Hans`); nil for English.
    private static func language() -> String? {
        guard let code = Bundle.main.preferredLocalizations.first, code != "en", !code.hasPrefix("en-") else { return nil }
        return code
    }

    func entry(_ species: Species) -> Entry? { entries[species.rawValue] }

    /// The fish in the guide, in the app's language and alphabet order. Sorted once: the app's
    /// language only changes with a relaunch.
    var species: [Species] { Self.sorted }

    private static let sorted: [Species] = Species.allCases.filter { shared.entries[$0.rawValue] != nil }
        .sorted { $0.localizedName.localizedStandardCompare($1.localizedName) == .orderedAscending }
}

extension Species {
    /// The guide photo when there is no painted side view.
    var hasIllustration: Bool { Self.illustrated.contains(self) }

    /// Looked up once, not per pin and row.
    private static let illustrated = Set(allCases.filter { UIImage(named: "Fish/\($0.rawValue)") != nil })

    /// Where this region's fish came from, as the guide says it.
    func originLabel(in region: FishRegion) -> String? {
        switch regions[region] {
        case .native?: return String(localized: "Native")
        case .introduced?: return String(localized: "Introduced")
        case nil: return nil
        }
    }
}

extension FishRegion {
    var localizedName: String {
        switch self {
        case .northAmerica: return String(localized: "North America")
        case .europe: return String(localized: "Europe")
        case .australia: return String(localized: "Australia")
        // The system names the continents (UN M49 codes) in every language.
        case .asia: return Locale.current.localizedString(forRegionCode: "142") ?? "Asia"
        case .africa: return Locale.current.localizedString(forRegionCode: "002") ?? "Africa"
        case .southAmerica: return Locale.current.localizedString(forRegionCode: "005") ?? "South America"
        }
    }
}

/// A fish's picture on a light tile: the painted side view, else the guide photo filling the tile.
struct SpeciesThumb: View {
    let species: Species
    var width: CGFloat = 72
    var height: CGFloat = 44

    var body: some View {
        Group {
            if species.hasIllustration {
                species.image
                    .resizable()
                    .scaledToFit()
                    .padding(.horizontal, 6)
                    .padding(.vertical, 4)
            } else if FishGuide.shared.entry(species)?.photo == true {
                Image(decorative: "Guide/\(species.rawValue)")
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "fish")
                    .font(.title3)
                    .foregroundStyle(Theme.ink2)
            }
        }
        .frame(width: width, height: height)
        // A light tile, so dark fish (perch, pike) still read in dark mode.
        .background(Color(light: 0xEEF3F6, dark: 0xDCE6EC))
        .clipShape(.rect(cornerRadius: Theme.wellRadius, style: .continuous))
        .accessibilityHidden(true)
    }
}

/// What the guide should open with: the whole list, or one fish.
struct GuideRequest: Identifiable, Hashable {
    let id = UUID()
    var species: Species?
}

/// Every fish the app knows, with how to recognise it, where and when to find it and how to catch
/// it. Free: it is the guide, not the forecast.
struct FishGuideView: View {
    let request: GuideRequest
    @Environment(\.dismiss) private var dismiss
    @State private var path: [Species] = []
    @State private var query = ""
    /// "all", "fresh" or "salt".
    @AppStorage("guideWater") private var water = "all"
    /// A `FishRegion` raw value, or "all"; empty until chosen, then the phone's region.
    @AppStorage("guideRegion") private var regionRaw = ""

    private var region: FishRegion? {
        if regionRaw.isEmpty { return FishRegion(regionCode: Locale.current.region?.identifier) }
        return FishRegion(rawValue: regionRaw)
    }

    private var shown: [Species] {
        let words = query.trimmingCharacters(in: .whitespaces)
        return FishGuide.shared.species.filter { species in
            if let region, species.regions[region] == nil { return false }
            switch water {
            case "fresh": if species.habitat == .salt { return false }
            case "salt": if species.habitat == .fresh { return false }
            default: break
            }
            guard !words.isEmpty else { return true }
            return species.localizedName.localizedStandardContains(words)
                || species.scientificName.localizedStandardContains(words)
                || species.displayName.localizedStandardContains(words)
        }
    }

    var body: some View {
        NavigationStack(path: $path) {
            List {
                Section {
                    Picker("Water", selection: $water) {
                        Text("All").tag("all")
                        Text("Freshwater").tag("fresh")
                        Text("Saltwater").tag("salt")
                    }
                    .pickerStyle(.segmented)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
                }
                Section {
                    Picker(selection: Binding(get: { region?.rawValue ?? "all" }, set: { regionRaw = $0 })) {
                        ForEach(FishRegion.allCases, id: \.self) { Text(verbatim: $0.localizedName).tag($0.rawValue) }
                        Text("All regions").tag("all")
                    } label: {
                        Label("Fish of", systemImage: "globe")
                    }
                    .pickerStyle(.menu)
                }
                let shown = shown
                Section {
                    ForEach(shown, id: \.self) { species in
                        NavigationLink(value: species) { GuideRow(species: species, region: region) }
                    }
                } footer: {
                    if shown.isEmpty {
                        Text("No fish match.")
                    } else {
                        Text("Names and conservation status from Wikidata. Always check local size limits, bag limits and closed seasons before you keep a fish.")
                    }
                }
            }
            .listStyle(.insetGrouped)
            .screenBackground()
            .searchable(text: $query, prompt: Text("Search fish"))
            .navigationTitle(Text("Fish guide"))
            .navigationBarTitleDisplayMode(.large)
            .navigationDestination(for: Species.self) { FishDetailView(species: $0, path: $path) }
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }.fontWeight(.semibold)
                }
            }
        }
        .onAppear { if let species = request.species, path.isEmpty { path = [species] } }
    }
}

private struct GuideRow: View {
    let species: Species
    let region: FishRegion?

    var body: some View {
        HStack(spacing: 12) {
            SpeciesThumb(species: species)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: species.localizedName)
                    .font(.body.weight(.semibold))
                Text(verbatim: species.scientificName)
                    .font(.caption)
                    .italic()
                    .foregroundStyle(.secondary)
                if let region, species.regions[region] == .introduced {
                    Text("Introduced")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(Theme.ink2)
                }
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// One fish: picture, how to recognise it, where and when, baits, lures, size, rules.
struct FishDetailView: View {
    let species: Species
    @Binding var path: [Species]
    @Environment(\.openURL) private var openURL

    private var entry: FishGuide.Entry? { FishGuide.shared.entry(species) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Theme.gap) {
                if let entry {
                    hero(entry)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(verbatim: species.localizedName)
                            .font(.largeTitle.bold())
                        Text(verbatim: entry.scientific)
                            .font(.subheadline)
                            .italic()
                            .foregroundStyle(.secondary)
                        tags(entry)
                            .padding(.top, 4)
                        Text(verbatim: entry.summary)
                            .font(.body)
                            .padding(.top, 6)
                    }
                    .padding(.horizontal, 4)
                    TemperatureCard(species: species)
                    section("How to recognise it", entry.identify)
                    if !entry.lookAlikes.isEmpty { lookAlikes(entry) }
                    section("Where to find it", entry.where)
                    section("When to fish", entry.when)
                    if !entry.baits.isEmpty { list("Baits", entry.baits) }
                    if !entry.lures.isEmpty { list("Lures and flies", entry.lures) }
                    section("How to catch it", entry.tactics)
                    size(entry)
                    section("On the table", entry.eating)
                    if !entry.care.isEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            Label("Rules and care", systemImage: "exclamationmark.shield")
                                .font(.headline)
                            Text(verbatim: entry.care)
                            Text("Limits and seasons differ by state and country. Check the local rules before you keep a fish.")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                        .card()
                    }
                    regions
                    sources(entry)
                }
            }
            .padding(.horizontal)
            .frame(maxWidth: Theme.readableWidth)
            .frame(maxWidth: .infinity)
        }
        .screenBackground()
        .navigationTitle(Text(verbatim: species.localizedName))
        .navigationBarTitleDisplayMode(.inline)
    }

    @ViewBuilder private func hero(_ entry: FishGuide.Entry) -> some View {
        if species.hasIllustration {
            species.image
                .resizable()
                .scaledToFit()
                .padding(20)
                .frame(maxWidth: .infinity)
                .frame(height: 200)
                .background(Color(light: 0xEEF3F6, dark: 0xDCE6EC), in: .rect(cornerRadius: Theme.cardRadius, style: .continuous))
                .accessibilityHidden(true)
        } else if entry.photo {
            Color.clear
                .frame(maxWidth: .infinity)
                .frame(height: 230)
                .overlay {
                    Image("Guide/\(species.rawValue)")
                        .resizable()
                        .scaledToFill()
                }
                .clipShape(.rect(cornerRadius: Theme.cardRadius, style: .continuous))
                .accessibilityLabel(Text("Photo of \(species.localizedName)"))
        }
    }

    private func tags(_ entry: FishGuide.Entry) -> some View {
        HStack(spacing: 6) {
            tag(habitatName, systemImage: species.habitat == .salt ? "water.waves" : "drop")
            if let status = iucnName(entry.iucn) {
                tag(status, systemImage: "leaf")
            }
        }
    }

    private var habitatName: String {
        switch species.habitat {
        case .fresh: return String(localized: "Freshwater")
        case .salt: return String(localized: "Saltwater")
        case .both, .any: return String(localized: "Fresh and salt water")
        }
    }

    private func iucnName(_ code: String?) -> String? {
        switch code {
        case "LC": return String(localized: "Least concern")
        case "NT": return String(localized: "Near threatened")
        case "VU": return String(localized: "Vulnerable")
        case "EN": return String(localized: "Endangered")
        case "CR": return String(localized: "Critically endangered")
        default: return nil
        }
    }

    private func tag(_ text: String, systemImage: String) -> some View {
        Label(text, systemImage: systemImage)
            .font(.caption.weight(.semibold))
            .foregroundStyle(Theme.ink2)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(Theme.well, in: .capsule)
    }

    private func section(_ title: LocalizedStringKey, _ text: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.headline).accessibilityAddTraits(.isHeader)
            Text(verbatim: text)
                .fixedSize(horizontal: false, vertical: true)
        }
        .card()
    }

    private func list(_ title: LocalizedStringKey, _ items: [String]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.headline).accessibilityAddTraits(.isHeader)
            ForEach(items, id: \.self) { item in
                Label {
                    Text(verbatim: item)
                } icon: {
                    Image(systemName: "circle.fill").font(.caption2).imageScale(.small).foregroundStyle(Theme.accent)
                }
            }
        }
        .card()
    }

    private func lookAlikes(_ entry: FishGuide.Entry) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Easily confused with").font(.headline).accessibilityAddTraits(.isHeader)
            ForEach(entry.lookAlikes, id: \.id) { other in
                if let otherSpecies = Species(rawValue: other.id) {
                    Button {
                        path.append(otherSpecies)
                    } label: {
                        HStack(alignment: .top, spacing: 12) {
                            SpeciesThumb(species: otherSpecies, width: 60, height: 38)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: otherSpecies.localizedName).font(.subheadline.weight(.semibold))
                                Text(verbatim: other.tell).font(.footnote).foregroundStyle(.secondary)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            Spacer(minLength: 0)
                            Image(systemName: "chevron.right").font(.footnote).foregroundStyle(.tertiary)
                        }
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .card()
    }

    private func size(_ entry: FishGuide.Entry) -> some View {
        let typical = entry.lengthCm.typical
        return VStack(alignment: .leading, spacing: 6) {
            Text("Size").font(.headline).accessibilityAddTraits(.isHeader)
            if typical.count == 2 {
                Text("Usually \(Self.length(typical[0])) to \(Self.length(typical[1]))")
            }
            Text("Largest recorded: about \(Self.length(entry.lengthCm.max))")
                .foregroundStyle(.secondary)
        }
        .card()
    }

    /// Centimetres, or inches where the phone uses them.
    static func length(_ cm: Double) -> String {
        let usesInches = Locale.current.measurementSystem == .us
        let value = Measurement(value: cm, unit: UnitLength.centimeters).converted(to: usesInches ? .inches : .centimeters)
        return value.formatted(.measurement(width: .abbreviated, usage: .asProvided,
                                            numberFormatStyle: .number.precision(.fractionLength(0))))
    }

    private var regions: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Range").font(.headline).accessibilityAddTraits(.isHeader)
            ForEach(FishRegion.allCases.filter { species.regions[$0] != nil }, id: \.self) { region in
                HStack {
                    Text(verbatim: region.localizedName)
                    Spacer()
                    Text(verbatim: species.originLabel(in: region) ?? "")
                        .foregroundStyle(.secondary)
                }
            }
        }
        .card()
    }

    private func sources(_ entry: FishGuide.Entry) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            if let credit = entry.photoCredit {
                Group {
                    if let source = credit.source, let url = URL(string: source) {
                        Button { openURL(url) } label: {
                            Text("Photo: \(credit.author), \(credit.license), Wikimedia Commons")
                                .multilineTextAlignment(.leading)
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(Theme.accent)
                    } else {
                        Text("Photo: \(credit.author), \(credit.license), Wikimedia Commons")
                    }
                }
            }
            Text("Names and conservation status: Wikidata (CC0).")
        }
        .font(.caption)
        .foregroundStyle(.secondary)
        .padding(.horizontal, 4)
        .padding(.bottom, 12)
    }
}

/// How well the water temperature suits the fish, as the forecast scores it: the same curve.
private struct TemperatureCard: View {
    let species: Species

    private static let unit = UnitTemperature(forLocale: .current, usage: .weather)

    private static func degrees(_ c: Double) -> String {
        Measurement(value: c, unit: UnitTemperature.celsius)
            .formatted(.measurement(width: .abbreviated, usage: .weather,
                                    numberFormatStyle: .number.precision(.fractionLength(0))))
    }

    private static func display(_ c: Double) -> Double {
        Measurement(value: c, unit: UnitTemperature.celsius).converted(to: unit).value
    }

    var body: some View {
        let p = species.thermal
        let points = stride(from: 0.0, through: 40.0, by: 0.5).map { t in
            (t: t, fit: (Terms.thermal(waterTempC: t, species: species) + 1) / 2)
        }
        let low = max(0, p.optimum - p.sigmaLow)
        VStack(alignment: .leading, spacing: 8) {
            Text("Water temperature").font(.headline).accessibilityAddTraits(.isHeader)
            Text("Feeds best near \(Self.degrees(p.optimum)). Slows below about \(Self.degrees(low)) and stops near \(Self.degrees(p.criticalMax)).")
                .fixedSize(horizontal: false, vertical: true)
            Chart(points, id: \.t) { point in
                AreaMark(x: .value("Water", Self.display(point.t)), y: .value("Fit", point.fit))
                    .foregroundStyle(Theme.accent.opacity(0.18))
                LineMark(x: .value("Water", Self.display(point.t)), y: .value("Fit", point.fit))
                    .foregroundStyle(Theme.accent)
            }
            .chartYAxis(.hidden)
            .chartXAxis {
                AxisMarks(values: .automatic(desiredCount: 6)) { value in
                    AxisGridLine()
                    AxisValueLabel {
                        if let v = value.as(Double.self) { Text(verbatim: "\(Int(v.rounded()).localDigits)°") }
                    }
                }
            }
            .frame(height: 90)
            .accessibilityHidden(true)
            Text("The bite forecast scores this fish with this curve.")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
        .card()
    }
}
