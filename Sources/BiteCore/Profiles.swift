import Foundation

public struct ThermalParameters: Sendable, Equatable {
    public let optimum: Double
    public let sigmaLow: Double
    public let criticalMax: Double
}

/// Where a species lives, by broad region, for the fish guide. What a spot offers comes from its
/// coordinates (`Species.lives(in:latitude:longitude:)`).
public enum FishRegion: String, CaseIterable, Codable, Sendable {
    case northAmerica, europe, australia, asia, africa, southAmerica

    /// The region of a country code (ISO 3166-1 alpha-2).
    public init?(regionCode: String?) {
        guard let code = regionCode?.uppercased() else { return nil }
        if Species.northAmericanRegions.contains(code) { self = .northAmerica }
        else if code == "AU" { self = .australia }
        else if Species.europeanRegions.contains(code) { self = .europe }
        else if Species.asianRegions.contains(code) { self = .asia }
        else if Species.africanRegions.contains(code) { self = .africa }
        else if Species.southAmericanRegions.contains(code) { self = .southAmerica }
        else { return nil }
    }
}

/// Whether a species is native to a region or was brought there.
public enum Origin: String, Codable, Sendable { case native, introduced }

/// Species thermal curves are heuristic (see docs/SCIENCE.md); the table is generated from
/// tools/fishguide/catalog.tsv into SpeciesCatalog.swift.
public enum Species: String, CaseIterable, Codable, Sendable {
    // Raw values are stored on each spot (SwiftData): never rename a case, only add.
    // `general` is "Any fish": no particular fish, the thermal term stays neutral. The default at sea.
    // BEGIN GENERATED species (tools/fishguide/build.py)
    case largemouthBass, walleye, northernPike, rainbowTrout, crucianCarp, commonCarp
    case europeanPerch, commonBream, general, europeanSeaBass, atlanticCod, atlanticMackerel
    case seaTrout, flounder, stripedBass, redDrum, smallmouthBass, muskellunge
    case yellowPerch, bluegill, blackCrappie, channelCatfish, blueCatfish, flatheadCatfish
    case brownTrout, brookTrout, lakeTrout, chinookSalmon, cohoSalmon, whiteBass
    case zander, tench, roach, rudd, chub, barbel
    case ide, asp, welsCatfish, grayling, atlanticSalmon, arcticChar
    case burbot, murrayCod, goldenPerch, australianBass, barramundi, pollack
    case saithe, plaice, giltheadBream, garfish, ballanWrasse, whiting
    case spottedSeatrout, snook, tarpon, bluefish, summerFlounder, blackSeaBass
    case sheepshead, redSnapper, kingMackerel, mahiMahi, yellowfinTuna, australasianSnapper
    case duskyFlathead, yellowfinBream, kingGeorgeWhiting, yellowtailKingfish, japaneseSeabass, redSeabream
    case blackSeabream, largeheadHairtail, japaneseHorseMackerel, japaneseAmberjack, japaneseSpanishMackerel, oliveFlounder
    case orangeSpottedGrouper, mangroveJack, narrowBarredMackerel, cobia, giantTrevally, talangQueenfish
    case sailfish, wahoo, skipjackTuna, greaterAmberjack, bonefish, permit
    case greatBarracuda, roosterfish, coralTrout, mulloway, australianSalmon, silverTrevally
    case blackBream, grassCarp, stripedSnakehead, northernSnakehead, giantSnakehead, goldenMahseer
    case rohu, catla, mandarinFish, taimen, amurPike, lenok
    case ayu, whiteSpottedChar, masuSalmon, gibelCarp, amurCatfish, crevalleJack
    case leerfish, galjoen, whitemouthCroaker, fineFlounder, corvinaDrum, turbot
    case horseMackerel, mediterraneanHorseMackerel, redMullet, goldenGreyMullet, flatheadGreyMullet, roundGoby
    case ponticShad, atlanticBonito, commonDentex, whiteSeabream, meagre, haddock
    case ling, atlanticHalibut, commonDab, pacificHalibut, lingcod, pinkSalmon
    case sockeyeSalmon, chumSalmon, californiaHalibut, kelpBass, pacificCod, nileTilapia
    case nilePerch, africanTigerfish, sharptoothCatfish, smallmouthYellowfish, mozambiqueTilapia, peacockBass
    case goldenDorado, pacu, redBelliedPiranha, spottedSorubim, tambaqui, trahira
    case pejerrey, arapaima
    // END GENERATED species

    public enum Habitat: String, Sendable { case fresh, salt, both, any }

    struct Entry {
        let english: String
        let scientific: String
        let habitat: Habitat
        let thermal: ThermalParameters
        let cyprinid: Bool
        let coldWater: Bool
        let regions: [FishRegion: Origin]
    }

    private var entry: Entry? { Self.catalog[self] }

    public var habitat: Habitat { entry?.habitat ?? .any }

    /// Native or introduced, per region; empty for "Any fish".
    public var regions: [FishRegion: Origin] { entry?.regions ?? [:] }

    public var scientificName: String { entry?.scientific ?? "" }

    /// Trout, salmon, char, grayling and burbot: fish of cold water.
    public var isColdWater: Bool { entry?.coldWater ?? false }

    /// Whether the species belongs on a spot with this water.
    public func lives(in water: WaterType) -> Bool {
        switch habitat {
        case .any, .both: return true
        case .salt: return water.isSalt
        case .fresh: return !water.isSalt
        }
    }

    /// Whether the species is found around this coordinate, in this water. In fresh water that
    /// is the area (about 130 km), not the single lake or river.
    public func lives(in water: WaterType, latitude: Double, longitude: Double) -> Bool {
        guard lives(in: water) else { return false }
        return self == .general || FishRanges.lives(self, salt: water.isSalt, latitude: latitude, longitude: longitude)
    }

    /// Every fish of this water anywhere, the general profile first.
    public static func choices(for water: WaterType) -> [Species] {
        [.general] + allCases.filter { $0 != .general && $0.lives(in: water) }
    }

    /// The fish a spot offers: those of its water found around it, the general profile first.
    public static func choices(for water: WaterType, latitude: Double, longitude: Double) -> [Species] {
        choices(for: water).filter { $0.lives(in: water, latitude: latitude, longitude: longitude) }
    }

    public var displayName: String { entry?.english ?? "Any fish" }

    public var thermal: ThermalParameters {
        // "Any fish" is not used for scoring (`Terms.thermal` is neutral for it); a mild curve for depth advice.
        entry?.thermal ?? .init(optimum: 20, sigmaLow: 10, criticalMax: 32)
    }

    /// Carp and their kin, for which no lunar effect is documented.
    public var isCyprinid: Bool { entry?.cyprinid ?? false }

    public var defaultWater: WaterType {
        if habitat == .salt { return .inshoreSalt }
        return isColdWater ? .coldFreshwater : .warmFreshwater
    }

    static let northAmericanRegions: Set<String> = [
        "AG", "AI", "AW", "BB", "BL", "BM", "BQ", "BS", "BZ", "CA", "CR", "CU",
        "CW", "DM", "DO", "GD", "GL", "GP", "GT", "HN", "HT", "JM", "KN", "KY",
        "LC", "MF", "MQ", "MS", "MX", "NI", "PA", "PM", "PR", "SV", "SX", "TC",
        "TT", "US", "VC", "VG", "VI",
    ]

    static let europeanRegions: Set<String> = [
        "AD", "AL", "AT", "BA", "BE", "BG", "BY", "CH", "CY", "CZ", "DE", "DK", "EE", "ES", "FI", "FO",
        "FR", "GB", "GG", "GI", "GR", "HR", "HU", "IE", "IM", "IS", "IT", "JE", "LI", "LT", "LU", "LV",
        "MC", "MD", "ME", "MK", "MT", "NL", "NO", "PL", "PT", "RO", "RS", "RU", "SE", "SI", "SK", "SM",
        "UA", "VA", "XK",
    ]

    static let asianRegions: Set<String> = [
        "AE", "AF", "AM", "AZ", "BD", "BH", "BN", "BT", "CN", "GE", "HK", "ID", "IL", "IN", "IQ", "IR",
        "JO", "JP", "KG", "KH", "KP", "KR", "KW", "KZ", "LA", "LB", "LK", "MM", "MN", "MO", "MV", "MY",
        "NP", "OM", "PH", "PK", "PS", "QA", "SA", "SG", "SY", "TH", "TJ", "TL", "TM", "TR", "TW", "UZ",
        "VN", "YE",
    ]

    static let africanRegions: Set<String> = [
        "AO", "BF", "BI", "BJ", "BW", "CD", "CF", "CG", "CI", "CM", "CV", "DJ", "DZ", "EG", "EH", "ER",
        "ET", "GA", "GH", "GM", "GN", "GQ", "GW", "KE", "KM", "LR", "LS", "LY", "MA", "MG", "ML", "MR",
        "MU", "MW", "MZ", "NA", "NE", "NG", "RE", "RW", "SC", "SD", "SL", "SN", "SO", "SS", "ST", "SZ",
        "TD", "TG", "TN", "TZ", "UG", "YT", "ZA", "ZM", "ZW",
    ]

    static let southAmericanRegions: Set<String> = [
        "AR", "BO", "BR", "CL", "CO", "EC", "FK", "GF", "GY", "PE", "PY", "SR", "UY", "VE",
    ]

    /// The fish a new spot starts with: the general profile at sea, else by the region the
    /// spot is in (see `defaultSpecies(forRegion:)`).
    public static func defaultSpecies(forRegion regionCode: String?, water: WaterType) -> Species {
        water.isSalt ? .general : defaultSpecies(forRegion: regionCode)
    }

    /// The same for a spot on the map: "Any fish" where the usual fish of the country is not found.
    public static func defaultSpecies(forRegion regionCode: String?, water: WaterType, latitude: Double, longitude: Double) -> Species {
        let usual = defaultSpecies(forRegion: regionCode, water: water)
        return usual.lives(in: water, latitude: latitude, longitude: longitude) ? usual : .general
    }

    /// North America defaults to walleye, Australia to golden perch, New Zealand to brown trout;
    /// everywhere else to northern pike.
    public static func defaultSpecies(forRegion regionCode: String? = Locale.current.region?.identifier) -> Species {
        switch regionCode?.uppercased() {
        case "AU": return .goldenPerch
        case "NZ": return .brownTrout
        case let code? where northAmericanRegions.contains(code): return .walleye
        default: return .northernPike
        }
    }
}

public enum WaterType: String, CaseIterable, Codable, Sendable {
    case warmFreshwater, coldFreshwater, inshoreSalt, offshore

    public var isSalt: Bool { self == .inshoreSalt || self == .offshore }

    /// Salt water whose level follows the moon. In the Black Sea, the Baltic and a few others
    /// the tide is too small to matter, so nothing about tides is scored or shown.
    public func hasTide(latitude: Double, longitude: Double) -> Bool {
        isSalt && !FishRanges.isTideless(latitude: latitude, longitude: longitude)
    }
}

/// Prior factor weights. The ordering is evidence-informed; the numbers are heuristic.
public struct Weights: Sendable, Equatable {
    public var light: Double
    public var thermal: Double
    public var wind: Double
    public var pressure: Double
    public var solunar: Double
    public var tide: Double

    public init(light: Double, thermal: Double, wind: Double, pressure: Double, solunar: Double, tide: Double) {
        self.light = light; self.thermal = thermal; self.wind = wind
        self.pressure = pressure; self.solunar = solunar; self.tide = tide
    }

    public static func prior(water: WaterType, species: Species? = nil) -> Weights {
        switch water {
        case .warmFreshwater:
            // Lunar evidence exists for walleye/muskie, not for bass or carp.
            let solunar = species == .largemouthBass || species?.isCyprinid == true ? 0.05 : 0.10
            return .init(light: 0.25, thermal: 0.20, wind: 0.20, pressure: 0.15, solunar: solunar, tide: 0)
        case .coldFreshwater:
            // Trout: solunar tables did not predict catch rate; keep near zero.
            return .init(light: 0.25, thermal: 0.25, wind: 0.15, pressure: 0.10, solunar: 0.02, tide: 0)
        case .inshoreSalt:
            return .init(light: 0.20, thermal: 0.15, wind: 0.10, pressure: 0.10, solunar: 0.05, tide: 0.35)
        case .offshore:
            return .init(light: 0.20, thermal: 0.25, wind: 0.10, pressure: 0.05, solunar: 0.05, tide: 0.10)
        }
    }
}
