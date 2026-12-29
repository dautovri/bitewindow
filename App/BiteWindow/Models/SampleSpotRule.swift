import Foundation

/// The welcome screen's sample water is saved as a spot so a first forecast shows at once. It
/// is a guest: it never uses up one of the free spots, and the first water a free user saves
/// takes its place. With Pro the own water is saved next to it.
///
/// A sample the person has fished at (a trip in the Journal) is theirs: it counts like any
/// other spot, is never removed, and no longer says "Sample spot".
enum SampleSpotRule {
    /// A saved spot, as far as this rule looks at it.
    struct Saved: Equatable, Sendable {
        let id: UUID
        /// Saved by the welcome screen's sample, not by the person.
        var isSample: Bool
        /// Trips were logged there.
        var hasTrips = false

        /// Still the untouched sample: labelled, not counted, replaced by the first own water.
        var isGuest: Bool { isSample && !hasTrips }
    }

    enum Outcome: Equatable, Sendable {
        /// Save the new spot and delete these (the sample, for a free user; nothing with Pro).
        case add(replacing: [UUID])
        /// The free spots are used: the plans are shown, as before.
        case limitReached
    }

    /// The spots that count toward the free limit: every one but the untouched sample.
    static func ownCount(_ spots: [Saved]) -> Int {
        spots.filter { !$0.isGuest }.count
    }

    /// What saving a water of the person's own does.
    static func addingOwnSpot(to spots: [Saved], isUnlimited: Bool, freeLimit: Int) -> Outcome {
        if isUnlimited { return .add(replacing: []) }
        if ownCount(spots) >= freeLimit { return .limitReached }
        return .add(replacing: spots.filter(\.isGuest).map(\.id))
    }

    /// Whether the welcome screen may save its sample: always with Pro, else while a free spot
    /// is left, so a full free list is not made longer by it.
    static func savesSample(with spots: [Saved], isUnlimited: Bool, freeLimit: Int) -> Bool {
        isUnlimited || ownCount(spots) < freeLimit
    }

    // MARK: - Samples saved before the flag existed

    /// A water the welcome screen has offered, in any version.
    struct KnownSample: Equatable, Sendable {
        let name: String
        let latitude: Double
        let longitude: Double
    }

    /// A spot from a store written before spots were flagged.
    struct Unflagged: Equatable, Sendable {
        let id: UUID
        let name: String
        let latitude: Double
        let longitude: Double
    }

    /// The spots that were saved by the welcome screen's sample in a version that did not flag
    /// them. `rememberedID` is the id newer versions kept; without it, a spot is the sample when
    /// it still has the sample's exact name and coordinates. A pin set by hand does not land on
    /// those coordinates, and a renamed sample is the person's own spot.
    static func unflaggedSamples(among spots: [Unflagged], rememberedID: String?, known: [KnownSample]) -> [UUID] {
        spots.filter { spot in
            if spot.id.uuidString == rememberedID { return true }
            return known.contains { $0.name == spot.name && abs($0.latitude - spot.latitude) < 1e-6 && abs($0.longitude - spot.longitude) < 1e-6 }
        }.map(\.id)
    }
}
