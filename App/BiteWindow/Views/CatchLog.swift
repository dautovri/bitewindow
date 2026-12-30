import CoreLocation
import BiteCore
import ImageIO
import PhotosUI
import SwiftData
import SwiftUI
import UIKit

/// What the angler noted about one fish of a trip: a photo, the fish, its size, the bait.
/// Optional detail on top of the trip's count: a fish logged with one tap has none.
/// Kept inside the trip (`Trip.catchDetailsData`); the photo is a file on the phone.
struct CatchDetail: Codable, Identifiable, Equatable {
    var id = UUID()
    var time: Date
    /// `Species` raw value; nil when not chosen.
    var species: String?
    var lengthCm: Double?
    var weightKg: Double?
    var bait = ""
    var note = ""
    var hasPhoto = false
    var released: Bool?
    /// Goes up each time the photo is replaced, so tiles load the new file.
    var photoVersion: Int?
    /// Where the fish was caught; nil when not saved.
    var latitude: Double?
    var longitude: Double?

    var coordinate: CLLocationCoordinate2D? {
        guard let latitude, let longitude else { return nil }
        return CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }

    var speciesName: String? { species.flatMap(Species.init(rawValue:))?.localizedName }

    /// "Pike · 62 cm" as far as it is known.
    var caption: String? {
        let parts = [speciesName, CatchUnits.length(lengthCm), lengthCm == nil ? CatchUnits.weight(weightKg) : nil].compactMap { $0 }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }
}

/// Numbers as the angler types them, in the digits of any keyboard.
enum TypedNumber {
    /// The text with plain digits, "." as the decimal mark and "-" as the minus: Arabic, Persian
    /// or Hindi digits and their decimal mark come from the keyboard and from formatted numbers.
    static func ascii(_ text: String) -> String {
        String(text.compactMap { character -> Character? in
            switch character {
            case ",", "\u{066B}": return "."
            case "\u{2212}": return "-"
            // Direction marks around numbers in right-to-left languages.
            case "\u{200E}", "\u{200F}", "\u{061C}": return nil
            default:
                guard let digit = character.wholeNumberValue, (0...9).contains(digit) else { return character }
                return Character(String(digit))
            }
        })
    }

    static func value(_ text: String) -> Double? {
        Double(ascii(text).trimmingCharacters(in: .whitespaces)).flatMap { $0.isFinite ? $0 : nil }
    }
}

/// Lengths and weights as the angler measures them: inches and pounds in the US.
enum CatchUnits {
    static var isUS: Bool { Locale.current.measurementSystem == .us }
    static var lengthUnit: UnitLength { isUS ? .inches : .centimeters }
    static var weightUnit: UnitMass { isUS ? .pounds : .kilograms }

    static func length(_ cm: Double?) -> String? {
        guard let cm else { return nil }
        return Measurement(value: cm, unit: UnitLength.centimeters).converted(to: lengthUnit)
            .formatted(.measurement(width: .abbreviated, usage: .asProvided, numberFormatStyle: .number.precision(.fractionLength(0...1))))
    }

    static func weight(_ kg: Double?) -> String? {
        guard let kg else { return nil }
        return Measurement(value: kg, unit: UnitMass.kilograms).converted(to: weightUnit)
            .formatted(.measurement(width: .abbreviated, usage: .asProvided, numberFormatStyle: .number.precision(.fractionLength(0...2))))
    }

    /// A typed number in the shown unit, stored in the metric one. Comma and dot both count.
    static func parse(_ text: String, from unit: Dimension, to base: Dimension, range: ClosedRange<Double>) -> Double? {
        guard let value = TypedNumber.value(text), value > 0 else { return nil }
        let stored = Measurement(value: value, unit: unit).converted(to: base).value
        return range.contains(stored) ? stored : nil
    }

    /// `decimals`: as many as the size is shown with elsewhere.
    static func field(_ value: Double?, base: Dimension, shown: Dimension, decimals: Int) -> String {
        guard let value else { return "" }
        return Measurement(value: value, unit: base).converted(to: shown).value
            .formatted(.number.precision(.fractionLength(0...decimals)).grouping(.never))
    }

    /// What an edited field stores. The field shows a rounded value, so while its text is
    /// unchanged the stored one stays exactly as it is.
    static func edited(_ text: String, stored: Double?, from unit: Dimension, to base: Dimension, decimals: Int,
                       range: ClosedRange<Double>) -> Double? {
        if stored != nil, text == field(stored, base: base, shown: unit, decimals: decimals) { return stored }
        return parse(text, from: unit, to: base, range: range)
    }
}

extension Trip {
    /// The noted fish of this trip, oldest first.
    var catchDetails: [CatchDetail] {
        get {
            guard let catchDetailsData else { return [] }
            return (try? JSONDecoder().decode([CatchDetail].self, from: catchDetailsData)) ?? []
        }
        set {
            // Details this build cannot read are kept rather than overwritten.
            guard catchDetailsAreReadable else { return }
            catchDetailsData = newValue.isEmpty ? nil : try? JSONEncoder().encode(newValue.sorted { $0.time < $1.time })
        }
    }

    var catchDetailsAreReadable: Bool {
        guard let catchDetailsData else { return true }
        return (try? JSONDecoder().decode([CatchDetail].self, from: catchDetailsData)) != nil
    }

    /// Whether another fish of this trip can still get details. A running trip always can (the
    /// fish is counted with it); a finished one only up to its count, which stays as it was
    /// logged because the forecast check was filed with it.
    var canAddCatchDetail: Bool { !catchDetailsAreReadable ? false : isActive ? catchCount < 500 : catchDetails.count < catchCount }

    /// The time a new detail gets: now on a running trip, else the time of the next fish
    /// without details when the fish were timed.
    var nextDetailTime: Date {
        if isActive { return Date() }
        let noted = catchDetails.count
        if let times = completeCatchTimes, noted < times.count { return times[noted] }
        return endedAt ?? startedAt
    }

    func saveCatchDetail(_ detail: CatchDetail) {
        var all = catchDetails
        if let index = all.firstIndex(where: { $0.id == detail.id }) {
            all[index] = detail
        } else {
            // On a running trip the fish is counted with its details.
            if isActive { logCatch(at: detail.time) }
            all.append(detail)
        }
        catchDetails = all
    }

    /// Removes the notes and the photo; the fish stays counted.
    func removeCatchDetail(_ detail: CatchDetail) {
        CatchPhotos.remove(detail.id)
        catchDetails = catchDetails.filter { $0.id != detail.id }
    }

    /// After a fish was taken back: no more details than fish.
    func trimCatchDetails() {
        var all = catchDetails
        guard all.count > catchCount else { return }
        while all.count > catchCount, let last = all.popLast() { CatchPhotos.remove(last.id) }
        catchDetails = all
    }
}

/// Catch photos as JPEG files in Application Support, named by the catch. They stay on the phone.
enum CatchPhotos {
    private static let folder: URL = {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let folder = base.appendingPathComponent("CatchPhotos", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }()

    private nonisolated(unsafe) static let cache = NSCache<NSString, UIImage>()

    static func url(_ id: UUID) -> URL { folder.appendingPathComponent(id.uuidString + ".jpg") }

    /// Saved at 1600 px on the long side: sharp on an iPad, a few hundred kilobytes.
    static func save(_ image: UIImage, for id: UUID) -> Bool {
        let longest = max(image.size.width, image.size.height)
        let scale = min(1, 1600 / max(longest, 1))
        let size = CGSize(width: (image.size.width * scale).rounded(), height: (image.size.height * scale).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let resized = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            image.draw(in: CGRect(origin: .zero, size: size))
        }
        guard let data = resized.jpegData(compressionQuality: 0.82) else { return false }
        cache.removeAllObjects()
        return (try? data.write(to: url(id), options: .atomic)) != nil
    }

    static func remove(_ id: UUID) {
        try? FileManager.default.removeItem(at: url(id))
        cache.removeAllObjects()
    }

    static func remove(_ details: [CatchDetail]) {
        details.forEach { remove($0.id) }
    }

    /// The photo scaled down to `pixels` on the long side, decoded off the main thread.
    static func image(_ id: UUID, pixels: Int) async -> UIImage? {
        let key = "\(id.uuidString)-\(pixels)" as NSString
        if let hit = cache.object(forKey: key) { return hit }
        let file = url(id)
        let image = await Task.detached(priority: .userInitiated) { () -> UIImage? in
            guard let source = CGImageSourceCreateWithURL(file as CFURL, nil) else { return nil }
            let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true,
                                            kCGImageSourceCreateThumbnailWithTransform: true,
                                            kCGImageSourceThumbnailMaxPixelSize: pixels]
            return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary).map { UIImage(cgImage: $0) }
        }.value
        if let image { cache.setObject(image, forKey: key) }
        return image
    }
}

/// A catch photo from its file, or a fish on a tile when there is none.
struct CatchPhoto: View {
    let detail: CatchDetail
    var pixels = 360
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Theme.well
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "fish.fill")
                    .font(.title2)
                    .foregroundStyle(Theme.ink2.opacity(0.6))
            }
        }
        .task(id: "\(detail.id)|\(detail.hasPhoto)|\(detail.photoVersion ?? 0)") {
            image = detail.hasPhoto ? await CatchPhotos.image(detail.id, pixels: pixels) : nil
        }
        .accessibilityHidden(true)
    }
}

/// The noted fish as a row of tiles: photo, fish and size. A tile opens the catch; the last
/// tile adds one where the trip allows it.
struct CatchStrip: View {
    struct Entry: Identifiable {
        let trip: Trip
        let detail: CatchDetail
        var id: UUID { detail.id }
    }

    let entries: [Entry]
    /// The trip a new catch goes to; nil shows no add tile.
    var addTo: Trip? = nil
    /// Shows the day under each tile (across trips) instead of the time.
    var showsDate = false

    private struct Editing: Identifiable {
        let trip: Trip
        let detail: CatchDetail?
        var id: String { detail?.id.uuidString ?? "new" }
    }

    @State private var editing: Editing?
    private static let side: CGFloat = 84
    #if DEBUG
    @MainActor private static var didAutoOpen = false
    #endif

    var body: some View {
        ScrollView(.horizontal) {
            HStack(alignment: .top, spacing: 8) {
                if let addTo, addTo.canAddCatchDetail {
                    Button {
                        editing = Editing(trip: addTo, detail: nil)
                    } label: {
                        VStack(spacing: 6) {
                            Image(systemName: "camera.fill")
                                .font(.title3)
                            Group { if addTo.isActive { Text("Fish with photo") } else { Text("Add details") } }
                                .font(.caption2.weight(.semibold))
                                .multilineTextAlignment(.center)
                                .lineLimit(2)
                                .minimumScaleFactor(0.8)
                        }
                        .foregroundStyle(Theme.accent)
                        .padding(6)
                        .frame(width: Self.side, height: Self.side)
                        .background(Theme.accent.opacity(0.12), in: .rect(cornerRadius: Theme.wellRadius, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: Theme.wellRadius, style: .continuous)
                            .strokeBorder(Theme.accent.opacity(0.5), style: StrokeStyle(lineWidth: 1.2, dash: [4, 3])))
                    }
                    .buttonStyle(.plain)
                }
                ForEach(entries) { entry in
                    Button {
                        editing = Editing(trip: entry.trip, detail: entry.detail)
                    } label: {
                        tile(entry)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .scrollIndicators(.hidden)
        .sheet(item: $editing) { item in
            CatchEditor(trip: item.trip, existing: item.detail)
        }
        #if DEBUG
        // `-BCEditCatch YES` opens the first noted fish once (UI checks without taps).
        .onAppear {
            if UserDefaults.standard.bool(forKey: "BCEditCatch"), !Self.didAutoOpen, let first = entries.first {
                Self.didAutoOpen = true
                editing = Editing(trip: first.trip, detail: first.detail)
            }
        }
        #endif
    }

    private func tile(_ entry: Entry) -> some View {
        let zone = entry.trip.spot?.timeZone ?? .current
        let when = showsDate
            ? entry.detail.time.formatted(Date.FormatStyle(timeZone: zone).month(.abbreviated).day())
            : entry.detail.time.clock(in: zone)
        return VStack(alignment: .leading, spacing: 3) {
            CatchPhoto(detail: entry.detail)
                .frame(width: Self.side, height: Self.side)
                .clipShape(.rect(cornerRadius: Theme.wellRadius, style: .continuous))
            // The fish on one line, its size and the time on the next: nothing is cut off.
            let size = CatchUnits.length(entry.detail.lengthCm) ?? CatchUnits.weight(entry.detail.weightKg)
            Text(verbatim: entry.detail.speciesName ?? size ?? when)
                .font(.caption2.weight(.semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text(verbatim: entry.detail.speciesName == nil ? (size == nil ? " " : when) : [size, when].compactMap { $0 }.joined(separator: " · "))
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(width: Self.side, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: [entry.detail.caption, when].compactMap { $0 }.joined(separator: ", ")))
        .accessibilityAddTraits(.isButton)
    }
}

extension Spot {
    /// Every noted fish at this spot, newest first.
    var catchEntries: [CatchStrip.Entry] {
        (trips ?? []).flatMap { trip in trip.catchDetails.map { CatchStrip.Entry(trip: trip, detail: $0) } }
            .sorted { $0.detail.time > $1.detail.time }
    }

    /// Fish counted on all finished and running trips here.
    var totalCatches: Int { (trips ?? []).reduce(0) { $0 + $1.catchCount } }
}

/// One fish: photo, species, size, bait and a note. Nothing is required.
struct CatchEditor: View {
    let trip: Trip
    let existing: CatchDetail?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var modelContext

    @State private var id = UUID()
    @State private var species: Species?
    @State private var lengthText = ""
    @State private var weightText = ""
    @State private var bait = ""
    @State private var note = ""
    @State private var released = false
    /// A photo picked or taken in this sheet, not saved yet.
    @State private var newPhoto: UIImage?
    @State private var removesPhoto = false
    @State private var pickerItem: PhotosPickerItem?
    /// The picked photo is still on its way, from iCloud perhaps.
    @State private var isLoadingPhoto = false
    /// Why a photo could not be loaded or saved, in the system's words.
    @State private var photoError: String?
    @State private var showCamera = false
    @State private var confirmsDelete = false
    @FocusState private var focused: Bool
    @State private var didLoad = false
    @State private var locator = CatchLocator()
    @State private var place: CLLocationCoordinate2D?
    @State private var showLocationHelp = false
    /// Set when the angler removes the place: a late automatic fix must not bring it back.
    @State private var placeRemoved = false

    private var water: WaterType? { trip.spot?.water }
    private var speciesChoices: [Species] {
        var list = (trip.spot?.speciesChoices ?? Species.allCases.sorted {
            $0.localizedName.localizedStandardCompare($1.localizedName) == .orderedAscending
        }).filter { $0 != .general }
        // A catch of a fish from elsewhere keeps it, so the picker never shows blank.
        if let species, species != .general, !list.contains(species) { list.insert(species, at: 0) }
        return list
    }

    /// Every other fish of this water, offered below the local ones: a rare catch is still a catch.
    private var otherSpecies: [Species] {
        guard let water else { return [] }
        let local = Set(speciesChoices)
        return Species.choices(for: water).filter { $0 != .general && !local.contains($0) }
            .sorted { $0.localizedName.localizedStandardCompare($1.localizedName) == .orderedAscending }
    }

    private var hasPhoto: Bool { newPhoto != nil || (existing?.hasPhoto == true && !removesPhoto) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Theme.gap) {
                    photoCard
                    fieldsCard
                    if existing != nil {
                        Button(role: .destructive) {
                            confirmsDelete = true
                        } label: {
                            Label("Remove details", systemImage: "trash")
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
            .scrollDismissesKeyboard(.interactively)
            .screenBackground()
            .navigationTitle(existing == nil ? Text("New catch") : Text("Catch"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("Save") { save() }.fontWeight(.semibold).disabled(isLoadingPhoto) }
            }
            .confirmationDialog("Remove the photo and notes of this fish?", isPresented: $confirmsDelete, titleVisibility: .visible) {
                Button("Remove details", role: .destructive) {
                    if let existing { trip.removeCatchDetail(existing) }
                    try? modelContext.save()
                    dismiss()
                }
            } message: {
                Text("The fish stays counted in the trip.")
            }
        }
        .onAppear(perform: load)
        .onChange(of: pickerItem) {
            guard let item = pickerItem else {
                isLoadingPhoto = false
                return
            }
            isLoadingPhoto = true
            Task {
                let image = (try? await item.loadTransferable(type: Data.self)).flatMap { UIImage(data: $0) }
                // Another photo was chosen or taken meanwhile, or this one was called off.
                guard pickerItem == item else { return }
                isLoadingPhoto = false
                if let image {
                    newPhoto = image
                    removesPhoto = false
                } else {
                    // So that choosing the same photo again is a change.
                    pickerItem = nil
                    photoError = CocoaError(.fileReadUnknown).localizedDescription
                }
            }
        }
        .alert(Text(verbatim: photoError ?? ""), isPresented: Binding(get: { photoError != nil }, set: { if !$0 { photoError = nil } })) {
            Button("OK", role: .cancel) {}
        }
        .fullScreenCover(isPresented: $showCamera) {
            CameraPicker { image in
                pickerItem = nil
                newPhoto = image
                removesPhoto = false
            }
            .ignoresSafeArea()
        }
    }

    private var photoCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            ZStack {
                if let newPhoto {
                    Image(uiImage: newPhoto)
                        .resizable()
                        .scaledToFill()
                } else if let existing, hasPhoto {
                    CatchPhoto(detail: existing, pixels: 1200)
                } else {
                    VStack(spacing: 8) {
                        Image(systemName: "fish.fill")
                            .font(.largeTitle)
                            .foregroundStyle(Theme.ink2.opacity(0.5))
                        Text("No photo yet")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Theme.well)
                }
                if isLoadingPhoto {
                    ProgressView()
                        .controlSize(.large)
                        .padding(14)
                        .background(.regularMaterial, in: .circle)
                        .accessibilityLabel(Text("Loading…"))
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: hasPhoto ? 260 : 130)
            .clipShape(.rect(cornerRadius: Theme.wellRadius, style: .continuous))

            HStack(spacing: 8) {
                #if !targetEnvironment(macCatalyst) // A catch is not held up to a webcam.
                if UIImagePickerController.isSourceTypeAvailable(.camera) {
                    Button {
                        showCamera = true
                    } label: {
                        Label("Take photo", systemImage: "camera.fill").frame(maxWidth: .infinity)
                    }
                }
                #endif
                PhotosPicker(selection: $pickerItem, matching: .images) {
                    Label("Choose photo", systemImage: "photo.on.rectangle").frame(maxWidth: .infinity)
                }
                if hasPhoto || isLoadingPhoto {
                    Button(role: .destructive) {
                        // While one loads, this calls it off and nothing else.
                        if isLoadingPhoto {
                            pickerItem = nil
                            return
                        }
                        newPhoto = nil
                        pickerItem = nil
                        removesPhoto = true
                    } label: {
                        Image(systemName: "trash")
                    }
                    .accessibilityLabel(Text("Remove photo"))
                }
            }
            .buttonStyle(.bordered)
            .tint(Theme.accent)
            .font(.subheadline.weight(.semibold))

            Text("Photos stay on this device.")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .card()
    }

    private var fieldsCard: some View {
        VStack(spacing: 6) {
            LabeledContent("Fish") {
                Picker("Fish", selection: $species) {
                    Text("Not set").tag(Species?.none)
                    ForEach(speciesChoices, id: \.self) { Text(verbatim: $0.localizedName).tag(Species?.some($0)) }
                    Divider()
                    ForEach(otherSpecies, id: \.self) { Text(verbatim: $0.localizedName).tag(Species?.some($0)) }
                }
                .labelsHidden()
                .pickerStyle(.menu)
                .fixedSize()
            }
            Divider().overlay(Theme.stroke)
            numberRow("Length", text: $lengthText, unit: CatchUnits.lengthUnit.symbol)
            Divider().overlay(Theme.stroke)
            numberRow("Weight", text: $weightText, unit: CatchUnits.weightUnit.symbol)
            Divider().overlay(Theme.stroke)
            LabeledContent("Bait or lure") {
                TextField("Optional", text: $bait)
                    .multilineTextAlignment(.trailing)
                    .foregroundStyle(Theme.accent)
                    .focused($focused)
            }
            .padding(.vertical, 6)
            Divider().overlay(Theme.stroke)
            Toggle("Released", isOn: $released)
                .padding(.vertical, 2)
            Divider().overlay(Theme.stroke)
            TextField("Note", text: $note, axis: .vertical)
                .lineLimit(2...5)
                .focused($focused)
                .padding(.vertical, 6)
            Divider().overlay(Theme.stroke)
            placeRow
        }
        .tint(Theme.accent)
        .card()
    }

    private var placeRow: some View {
        LabeledContent("Place") {
            if let place {
                HStack(spacing: 8) {
                    Label(placeText(place), systemImage: "mappin.and.ellipse")
                        .foregroundStyle(Theme.accent)
                    Button {
                        self.place = nil
                        placeRemoved = true
                    } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Remove place"))
                }
            } else if locator.isLocating {
                ProgressView()
            } else {
                VStack(alignment: .trailing, spacing: 2) {
                    Button {
                        placeRemoved = false
                        locator.locate()
                        showLocationHelp = locator.isDenied
                    } label: {
                        Label("Add where I am", systemImage: "location")
                    }
                    if locator.failed {
                        Text("No precise position. Try again in the open.")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.trailing)
                    }
                }
                .foregroundStyle(Theme.accent)
                .accessibilityIdentifier("addCatchPlace")
            }
        }
        .padding(.vertical, 6)
        .onChange(of: locator.fixes) {
            if !placeRemoved, let c = locator.coordinate { place = c }
        }
        .alert("Location is off for BiteCurve", isPresented: $showLocationHelp) {
            Button("Open Settings") {
                if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Allow location in Settings to pin a catch where you caught it. The app works without it.")
        }
    }

    /// "120 m from the spot", or "At the spot" when within 30 m.
    private func placeText(_ c: CLLocationCoordinate2D) -> String {
        guard let spot = trip.spot else { return String(localized: "Place saved") }
        let meters = CLLocation(latitude: c.latitude, longitude: c.longitude)
            .distance(from: CLLocation(latitude: spot.latitude, longitude: spot.longitude))
        if meters < 30 { return String(localized: "At the spot") }
        let distance = Measurement(value: meters, unit: UnitLength.meters)
            .formatted(.measurement(width: .abbreviated, usage: .road))
        return String(localized: "\(distance) from the spot")
    }

    private func numberRow(_ title: LocalizedStringKey, text: Binding<String>, unit: String) -> some View {
        LabeledContent(title) {
            HStack(spacing: 4) {
                TextField(text: text, prompt: Text("Optional")) { Text(title) }
                    .keyboardType(.decimalPad)
                    .multilineTextAlignment(.trailing)
                    .foregroundStyle(Theme.accent)
                    .frame(maxWidth: 90)
                    .focused($focused)
                Text(verbatim: unit).foregroundStyle(.secondary)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(Theme.well, in: .rect(cornerRadius: Theme.wellRadius, style: .continuous))
        }
        .padding(.vertical, 4)
    }

    private func load() {
        // Runs again when the camera cover closes; typed changes must survive that.
        guard !didLoad else { return }
        didLoad = true
        if let existing {
            id = existing.id
            species = existing.species.flatMap(Species.init(rawValue:))
            lengthText = CatchUnits.field(existing.lengthCm, base: UnitLength.centimeters, shown: CatchUnits.lengthUnit, decimals: 1)
            weightText = CatchUnits.field(existing.weightKg, base: UnitMass.kilograms, shown: CatchUnits.weightUnit, decimals: 2)
            bait = existing.bait
            note = existing.note
            released = existing.released ?? false
            place = existing.coordinate
        } else if let target = trip.spot?.species, target != .general {
            // The fish the spot is set to is the likely one.
            species = target
        }
        // A new fish on a running trip: pin it where the angler stands, if location was allowed before.
        if existing == nil, trip.isActive, locator.isAuthorized { locator.locate() }
    }

    private func save() {
        var detail = existing ?? CatchDetail(id: id, time: trip.nextDetailTime)
        detail.species = species?.rawValue
        detail.lengthCm = CatchUnits.edited(lengthText, stored: detail.lengthCm, from: CatchUnits.lengthUnit, to: UnitLength.centimeters,
                                            decimals: 1, range: 1...500)
        detail.weightKg = CatchUnits.edited(weightText, stored: detail.weightKg, from: CatchUnits.weightUnit, to: UnitMass.kilograms,
                                            decimals: 2, range: 0.005...1000)
        detail.bait = bait.trimmingCharacters(in: .whitespacesAndNewlines)
        detail.note = note.trimmingCharacters(in: .whitespacesAndNewlines)
        detail.released = released ? true : nil
        detail.latitude = place?.latitude
        detail.longitude = place?.longitude
        if let newPhoto {
            // The new photo stays on the screen after a failed write: a camera shot is nowhere else,
            // and Save works again once there is space. The earlier photo is untouched.
            guard CatchPhotos.save(newPhoto, for: detail.id) else {
                photoError = CocoaError(.fileWriteUnknown).localizedDescription
                return
            }
            detail.hasPhoto = true
            detail.photoVersion = (detail.photoVersion ?? 0) + 1
        } else if removesPhoto {
            CatchPhotos.remove(detail.id)
            detail.hasPhoto = false
        }
        trip.saveCatchDetail(detail)
        try? modelContext.save()
        dismiss()
    }
}

/// The system camera, for a photo at the water.
private struct CameraPicker: UIViewControllerRepresentable {
    let onImage: (UIImage) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: CameraPicker
        init(_ parent: CameraPicker) { self.parent = parent }

        func imagePickerController(_ picker: UIImagePickerController,
                                   didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            if let image = info[.originalImage] as? UIImage { parent.onImage(image) }
            parent.dismiss()
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            parent.dismiss()
        }
    }
}
