import BiteCore
import Foundation

/// Which fish live where, in half-degree cells, sea and fresh water apart. Built by
/// `tools/ranges/range.py` from GBIF sightings (CC0 and CC BY), sea areas and a hand-checked table.
final class FishRanges: Sendable {
    static let shared = FishRanges()

    struct Water {
        let species: Set<Species>
        /// Few sightings of any fish around here, so the list may miss some.
        let isUncertain: Bool
        /// The enclosed sea the cell is in, e.g. "Black Sea"; nil in the open ocean and on land.
        let sea: String?
    }

    private let bytes: [UInt8]
    private let species: [Species?]
    private let bit: [Species: Int]
    private let seas: [String]
    private let maskBytes: Int
    private let recordCount: Int

    /// Reads the engine's own file ("FRG2"), so the map and the fish lists always agree.
    private init() {
        func number(_ data: [UInt8], _ at: Int) -> Int { (0..<4).reduce(0) { $0 | Int(data[at + $1]) << (8 * $1) } }
        guard let bundle = Bundle.main.url(forResource: "BiteCore_BiteCore", withExtension: "bundle").flatMap(Bundle.init(url:)),
              let url = bundle.url(forResource: "fish-ranges", withExtension: "bin"),
              let file = try? Data(contentsOf: url), file.count > 16, file.prefix(4) == Data("FRG2".utf8),
              case let data = [UInt8](file), case let headerEnd = 16 + number(data, 4), headerEnd < data.count,
              let raw = try? (file.subdata(in: headerEnd..<file.count) as NSData).decompressed(using: .zlib) as Data else {
            bytes = []; species = []; bit = [:]; seas = []; maskBytes = 0; recordCount = 0
            return
        }
        let lines = String(decoding: data[16..<headerEnd], as: UTF8.self).split(separator: "\n", omittingEmptySubsequences: false)
        species = lines[0].split(separator: ",").map { Species(rawValue: String($0)) }
        seas = lines[1].split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        bit = Dictionary(uniqueKeysWithValues: species.enumerated().compactMap { i, s in s.map { ($0, i) } })
        maskBytes = (species.count + 7) / 8
        recordCount = number(data, 12)
        bytes = [UInt8](raw)
    }

    private func cell(_ latitude: Double, _ longitude: Double) -> Int? {
        guard !bytes.isEmpty else { return nil }
        let row = min(359, max(0, Int((90 - latitude) * 2))), column = min(719, max(0, Int((longitude.wrappedLongitude + 180) * 2)))
        let at = recordCount * (maskBytes * 2 + 2) + (row * 720 + column) * 2
        return (Int(bytes[at]) | Int(bytes[at + 1]) << 8) * (maskBytes * 2 + 2)
    }

    func lives(_ fish: Species, latitude: Double, longitude: Double, salt: Bool) -> Bool {
        guard fish != .general else { return true }
        guard let at = cell(latitude, longitude), let i = bit[fish] else { return false }
        return (bytes[at + (salt ? 0 : maskBytes) + (i >> 3)] >> UInt8(i & 7)) & 1 == 1
    }

    func water(latitude: Double, longitude: Double, salt: Bool) -> Water {
        guard let at = cell(latitude, longitude) else { return Water(species: [], isUncertain: true, sea: nil) }
        var found = Set<Species>()
        for (i, fish) in species.enumerated() {
            if let fish, (bytes[at + (salt ? 0 : maskBytes) + (i >> 3)] >> UInt8(i & 7)) & 1 == 1 { found.insert(fish) }
        }
        let flags = bytes[at + maskBytes * 2], sea = seas[Int(bytes[at + maskBytes * 2 + 1])]
        return Water(species: found, isUncertain: flags & (salt ? 1 : 2) != 0, sea: sea.isEmpty || sea == "Open ocean" ? nil : sea)
    }

    /// Seas with a tide of a few centimetres. The engine assumes one from the moon wherever no
    /// tide station is near, which is wrong here.
    static func isTideless(latitude: Double, longitude: Double) -> Bool {
        let sea = shared.water(latitude: latitude, longitude: longitude, salt: true).sea
        return ["Black Sea", "Sea of Marmara", "Baltic Sea", "Western Baltic", "Caspian Sea"].contains(sea)
    }

    /// The names in the file are English.
    static func seaName(_ name: String) -> String {
        switch name {
        case "Baltic Sea": String(localized: "Baltic Sea")
        case "Black Sea": String(localized: "Black Sea")
        case "Caspian Sea": String(localized: "Caspian Sea")
        case "Mediterranean Sea": String(localized: "Mediterranean Sea")
        case "Persian Gulf": String(localized: "Persian Gulf")
        case "Red Sea": String(localized: "Red Sea")
        case "Sea of Marmara": String(localized: "Sea of Marmara")
        case "Western Baltic": String(localized: "Western Baltic")
        default: name
        }
    }
}
