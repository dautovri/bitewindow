import Foundation
#if os(Linux)
import CZlib
#endif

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
              let raw = inflated(file.subdata(in: headerEnd..<file.count), size: number(8)) else { return nil }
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

    /// Raw deflate data unpacked; nil unless it gives exactly `size` bytes.
    private static func inflated(_ data: Data, size: Int) -> Data? {
        #if os(Linux)
        var input = [UInt8](data), output = [UInt8](repeating: 0, count: size)
        var stream = z_stream()
        guard inflateInit2_(&stream, -MAX_WBITS, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size)) == Z_OK else { return nil }
        defer { inflateEnd(&stream) }
        let status = input.withUnsafeMutableBufferPointer { from in
            output.withUnsafeMutableBufferPointer { to in
                stream.next_in = from.baseAddress
                stream.avail_in = UInt32(from.count)
                stream.next_out = to.baseAddress
                stream.avail_out = UInt32(to.count)
                return inflate(&stream, Z_FINISH)
            }
        }
        return status == Z_STREAM_END && Int(stream.total_out) == size ? Data(output) : nil
        #else
        guard let raw = try? (data as NSData).decompressed(using: .zlib) as Data, raw.count == size else { return nil }
        return raw
        #endif
    }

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
