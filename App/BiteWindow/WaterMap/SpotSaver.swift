import BiteCore
import Foundation
import SwiftData

/// Saves a water from the map as a spot, with the country's usual fish and the right time zone.
@MainActor
enum SpotSaver {
    @discardableResult
    /// `replacing`: the welcome screen's sample, which a free user's first own water takes the
    /// place of (`SampleSpotRule`); deleted in the same save. `count`: the spots that stay.
    static func save(_ water: WaterMapModel.Picked, name: String, count: Int, replacing: [Spot] = [], in context: ModelContext) -> Spot {
        let name = name.trimmingCharacters(in: .whitespaces)
        let spot = Spot(name: name.isEmpty ? String(localized: "Spot \(count + 1)") : name, latitude: water.latitude, longitude: water.longitude)
        // The map knows sea from fresh water; the geocoder may know more about the kind.
        if let kind = water.place.water, kind.isSalt == water.isSalt { spot.water = kind }
        else { spot.water = WaterMapModel.water(latitude: water.latitude, isSalt: water.isSalt) }
        spot.species = Species.defaultSpecies(forRegion: water.place.regionCode ?? Locale.current.region?.identifier, water: spot.water,
                                              latitude: spot.latitude, longitude: spot.longitude)
        spot.timeZoneID = water.place.timeZoneID
        context.insert(spot)
        replacing.forEach { context.delete($0) }
        // Saved at once: a spot must not be lost if the app is closed right after it was added.
        try? context.save()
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
                try? context.save()
            }
        }
        UsageCounts.record(.spotAdded)
        return spot
    }
}
