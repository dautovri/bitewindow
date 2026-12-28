import Foundation

/// The time zone at a point, from a table inside the app: no network and no permission. A spot
/// has it before (or without) Apple's geocoder, with daylight saving and the date line right.
///
/// The table and the lookup are tz-lookup 6.1.25 by Dark Sky (public domain, CC0), the same as
/// Android's: right away from zone borders, and it can name the neighbouring zone within a few
/// kilometres of one.
struct TzLookup: Sendable {
    private let data: [UInt8]
    private let zones: [String]

    /// `text` is tzlookup.txt: the packed tree on the first line, the zone ids on the second.
    init?(text: String) {
        let lines = text.split(whereSeparator: \.isNewline)
        guard lines.count >= 2 else { return nil }
        data = Array(lines[0].utf8)
        zones = lines[1].split(separator: ",").map(String.init)
    }

    /// The IANA zone id at a point; nil for coordinates off the globe.
    func identifier(latitude: Double, longitude: Double) -> String? {
        guard (-90...90).contains(latitude), (-180...180).contains(longitude) else { return nil }
        if latitude >= 90 { return "Etc/GMT" }
        // A line-by-line port of tzlookup() in tz.js; the variable names follow tz_template.js.
        var n = -1
        var x = 48 * (180 + longitude) / 360.00000000000006
        var y = 24 * (90 - latitude) / 180.00000000000003
        var u = Int(x), v = Int(y)
        func pair(_ i: Int) -> Int { 56 * Int(data[i]) + Int(data[i + 1]) - 1995 }
        var i = pair(96 * v + 2 * u)
        while i + zones.count < 3136 {
            n += i + 1
            y = (2 * (y - Double(v))).truncatingRemainder(dividingBy: 2)
            v = Int(y)
            x = (2 * (x - Double(u))).truncatingRemainder(dividingBy: 2)
            u = Int(x)
            i = pair(8 * n + 4 * v + 2 * u + 2304)
        }
        return zones[i + zones.count - 3136]
    }

    static let bundled: TzLookup? = Bundle.main.url(forResource: "tzlookup", withExtension: "txt")
        .flatMap { try? String(contentsOf: $0, encoding: .utf8) }
        .flatMap(TzLookup.init(text:))

    static func zone(latitude: Double, longitude: Double) -> TimeZone? {
        bundled?.identifier(latitude: latitude, longitude: longitude).flatMap(TimeZone.init(identifier:))
    }

    /// The zone people fish by at a point on the water. The table knows only GMT offsets at sea,
    /// without daylight saving, so within about 100 km of a coast it is the coast's zone.
    static func waterZone(latitude: Double, longitude: Double) -> TimeZone? {
        guard let table = bundled, let own = table.identifier(latitude: latitude, longitude: longitude) else { return nil }
        guard own.hasPrefix("Etc/") else { return TimeZone(identifier: own) }
        let wide = max(0.2, cos(latitude * .pi / 180))
        for distance in [0.15, 0.35, 0.6, 1] {
            for direction in 0..<8 {
                let angle = Double(direction) * .pi / 4
                if let near = table.identifier(latitude: latitude + distance * sin(angle), longitude: (longitude + distance * cos(angle) / wide).wrappedLongitude),
                   !near.hasPrefix("Etc/") { return TimeZone(identifier: near) }
            }
        }
        return TimeZone(identifier: own)
    }
}
