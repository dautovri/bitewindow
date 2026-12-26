import Foundation

/// Which pixels of the map are water, and whether that water is sea or fresh. Bundled 1° tiles
/// made by `tools/ranges/water.py` from ESA WorldCover 2021 (CC BY 4.0).
final class WaterTiles: @unchecked Sendable {
    enum Kind: UInt8 { case land = 0, fresh = 1, salt = 2 }

    /// About 150 m per pixel.
    static let fine = WaterTiles(resource: "water750")
    /// About 1.5 km per pixel, for wide views.
    static let coarse = WaterTiles(resource: "water75")

    final class Tile {
        /// Four pixels a byte, as in the file: the whole world's coarse tiles fit the cache.
        let packed: [UInt8]
        init(_ packed: [UInt8]) { self.packed = packed }
        func pixel(_ i: Int) -> UInt8 { (packed[i >> 2] >> UInt8((i & 3) * 2)) & 3 }
    }

    /// Pixels per degree.
    let resolution: Int
    private let data: Data
    private let index: [Int: Range<Int>]
    /// Thread safe; map tiles are drawn on several threads at once.
    private let cache = NSCache<NSNumber, Tile>()

    private init(resource: String) {
        guard let url = Bundle.main.url(forResource: resource, withExtension: "pack"),
              let data = try? Data(contentsOf: url, options: .alwaysMapped), data.count > 12 else {
            self.data = Data()
            resolution = 75
            index = [:]
            return
        }
        self.data = data
        resolution = Int(data.uint32(at: 4))
        var index: [Int: Range<Int>] = [:]
        for i in 0..<Int(data.uint32(at: 8)) {
            let at = 12 + i * 12
            let latitude = Int(Int16(bitPattern: data.uint16(at: at)))
            let longitude = Int(Int16(bitPattern: data.uint16(at: at + 2)))
            let offset = Int(data.uint32(at: at + 4))
            index[Self.key(latitude, longitude)] = offset..<(offset + Int(data.uint32(at: at + 8)))
        }
        self.index = index
        cache.totalCostLimit = 90_000_000
    }

    private static func key(_ latitude: Int, _ longitude: Int) -> Int { (latitude + 90) * 1000 + longitude + 180 }

    private func tile(_ latitude: Int, _ longitude: Int) -> Tile? {
        let key = Self.key(latitude, longitude)
        guard let range = index[key] else { return nil }
        if let hit = cache.object(forKey: key as NSNumber) { return hit }
        guard let packed = try? (data.subdata(in: range) as NSData).decompressed(using: .zlib) as Data else { return nil }
        let count = resolution * resolution
        guard packed.count * 4 >= count else { return nil }
        let tile = Tile([UInt8](packed))
        cache.setObject(tile, forKey: key as NSNumber, cost: packed.count)
        return tile
    }

    /// Reads pixels by their number counted from 90° S, 180° W, around the 180° meridian too;
    /// keeps the last tile at hand. Where a fine tile is not bundled the coarse one answers.
    struct Reader {
        let tiles: WaterTiles
        private var row = Int.min
        private var column = Int.min
        private var tile: Tile?
        private var standIn: Tile?

        init(_ tiles: WaterTiles) { self.tiles = tiles }

        mutating func pixel(x: Int, y: Int) -> UInt8 {
            let r = tiles.resolution
            let tileRow = Int((Double(y) / Double(r)).rounded(.down)), tileColumn = Int((Double(x) / Double(r)).rounded(.down))
            if tileRow != row || tileColumn != column {
                row = tileRow
                column = tileColumn
                let longitude = ((tileColumn % 360) + 360) % 360 - 180
                tile = tiles.tile(tileRow - 90, longitude)
                standIn = tile == nil && tiles !== WaterTiles.coarse ? WaterTiles.coarse.tile(tileRow - 90, longitude) : nil
            }
            let inX = x - tileColumn * r, inY = y - tileRow * r
            if let tile { return tile.pixel(inY * r + inX) }
            guard let standIn else { return 0 }
            let c = WaterTiles.coarse.resolution
            return standIn.pixel(inY * c / r * c + inX * c / r)
        }

        mutating func kind(latitude: Double, longitude: Double) -> Kind {
            let r = Double(tiles.resolution)
            return Kind(rawValue: pixel(x: Int(((longitude + 180) * r).rounded(.down)), y: Int((latitude + 90) * r))) ?? .land
        }
    }

    /// The fine tiles where they are bundled (Europe, parts of North America and Australia),
    /// the coarse ones everywhere else.
    static func best(latitude: Double, longitude: Double) -> WaterTiles {
        let la = Int(latitude.rounded(.down)), lo = Int(longitude.wrappedLongitude.rounded(.down))
        for a in -1...1 { for b in -1...1 where fine.index[key(la + a, (lo + b + 540) % 360 - 180)] != nil { return fine } }
        return coarse
    }

    /// The water closest to a point, within `kilometers`.
    static func nearestWater(latitude: Double, longitude: Double, kilometers: Double) -> (latitude: Double, longitude: Double, kind: Kind)? {
        let tiles = best(latitude: latitude, longitude: longitude)
        var reader = Reader(tiles)
        let r = Double(tiles.resolution)
        let squeeze = max(0.15, cos(latitude * .pi / 180))
        let x0 = Int((longitude + 180) * r), y0 = Int((latitude + 90) * r)
        let reach = max(1, Int(kilometers / 111.2 * r))
        var best: (d: Double, x: Int, y: Int, kind: Kind)?
        func look(_ dx: Int, _ dy: Int) {
            let x = x0 + dx, y = y0 + dy
            guard let kind = Kind(rawValue: reader.pixel(x: x, y: y)), kind != .land else { return }
            let d = hypot(Double(dx) * squeeze, Double(dy))
            if d < (best?.d ?? Double(reach) + 0.5) { best = (d, x, y, kind) }
        }
        look(0, 0)
        // On the water already: the exact point stays.
        if let best { return (latitude, longitude.wrappedLongitude, best.kind) }
        var ring = 1
        while ring <= Int(Double(reach) / squeeze), best == nil || Double(ring) * squeeze <= best!.d {
            for i in -ring...ring {
                look(i, -ring)
                look(i, ring)
                look(-ring, i)
                look(ring, i)
            }
            ring += 1
        }
        return best.map { ((Double($0.y) + 0.5) / r - 90, ((Double($0.x) + 0.5) / r - 180).wrappedLongitude, $0.kind) }
    }
}

extension Double {
    /// The same meridian between -180 and 180; also turns a difference into the short way round.
    var wrappedLongitude: Double {
        guard self < -180 || self >= 180 else { return self }
        return self - 360 * ((self + 180) / 360).rounded(.down)
    }
}

extension Data {
    func uint16(at offset: Int) -> UInt16 { UInt16(self[startIndex + offset]) | UInt16(self[startIndex + offset + 1]) << 8 }
    func uint32(at offset: Int) -> UInt32 { UInt32(uint16(at: offset)) | UInt32(uint16(at: offset + 2)) << 16 }
}
