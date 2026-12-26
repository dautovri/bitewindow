import Foundation

/// Which fish live at a coordinate, in half-degree cells, sea and fresh water apart, and which
/// seas have almost no tide. The file is built by tools/ranges/range.py from open sightings and
/// hand-set limits; its format is described there. The Kotlin engine reads the same file.
enum FishRanges {
    private struct Table: Sendable {
        let bytes: [UInt8]
        let bit: [Species: Int]
        let maskBytes: Int
        let recordBytes: Int
        let recordCount: Int
        let tideless: Set<UInt8>

        /// Where the record of a coordinate's cell starts.
        func record(_ latitude: Double, _ longitude: Double) -> Int {
            let row = min(359, max(0, Int(((90 - latitude) * 2).rounded(.down))))
            let east = (longitude + 180).truncatingRemainder(dividingBy: 360)
            let column = min(719, max(0, Int(((east < 0 ? east + 360 : east) * 2).rounded(.down))))
            let at = recordCount * recordBytes + (row * 720 + column) * 2
            return (Int(bytes[at]) | Int(bytes[at + 1]) << 8) * recordBytes
        }
    }

    private static let table: Table? = {
        guard let url = Bundle.module.url(forResource: "fish-ranges", withExtension: "bin"),
              let file = try? Data(contentsOf: url), file.count > 16, file.prefix(4) == Data("FRG2".utf8) else { return nil }
        let data = [UInt8](file)
        func number(_ at: Int) -> Int { (0..<4).reduce(0) { $0 | Int(data[at + $1]) << (8 * $1) } }
        let headerEnd = 16 + number(4), count = number(12)
        guard headerEnd < data.count,
              let raw = try? (file.subdata(in: headerEnd..<file.count) as NSData).decompressed(using: .zlib) as Data,
              raw.count == number(8) else { return nil }
        let lines = String(decoding: data[16..<headerEnd], as: UTF8.self).split(separator: "\n", omittingEmptySubsequences: false)
        let names = lines[0].split(separator: ",").map(String.init)
        let seas = lines[1].split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        let maskBytes = (names.count + 7) / 8, recordBytes = maskBytes * 2 + 2
        guard raw.count == count * recordBytes + 360 * 720 * 2 else { return nil }
        let still: Set = ["Black Sea", "Sea of Marmara", "Baltic Sea", "Western Baltic", "Caspian Sea"]
        return Table(bytes: [UInt8](raw),
                     bit: Dictionary(uniqueKeysWithValues: names.enumerated().compactMap { i, name in Species(rawValue: name).map { ($0, i) } }),
                     maskBytes: maskBytes, recordBytes: recordBytes, recordCount: count,
                     tideless: Set(seas.indices.filter { still.contains(seas[$0]) }.map(UInt8.init)))
    }()

    static func lives(_ species: Species, salt: Bool, latitude: Double, longitude: Double) -> Bool {
        guard let table else { return true }
        guard let i = table.bit[species] else { return false }
        let at = table.record(latitude, longitude) + (salt ? 0 : table.maskBytes)
        return table.bytes[at + i / 8] >> UInt8(i % 8) & 1 == 1
    }

    static func isTideless(latitude: Double, longitude: Double) -> Bool {
        guard let table else { return false }
        return table.tideless.contains(table.bytes[table.record(latitude, longitude) + table.maskBytes * 2 + 1])
    }
}
