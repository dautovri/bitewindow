import BiteCore
import MapKit
import SwiftUI

/// The bite index over an area at one moment: a small grid, read with bilinear interpolation.
struct ScoreField: Equatable, Sendable {
    var south = 0.0, west = 0.0, step = 1.0
    var rows = 0, columns = 0
    var salt: [Float] = []
    var fresh: [Float] = []

    func value(latitude: Double, longitude: Double, isSalt: Bool) -> Float? {
        guard rows > 0, columns > 0 else { return nil }
        let grid = isSalt ? salt : fresh
        // Up to one step beyond the grid its edge answers; further out nothing is known.
        let up = (latitude - south) / step, middle = Double(columns - 1) / 2
        let right = (longitude - west - middle * step).wrappedLongitude / step + middle
        guard up >= -1, up <= Double(rows), right >= -1, right <= Double(columns) else { return nil }
        let y = min(Double(rows - 1), max(0, up)), x = min(Double(columns - 1), max(0, right))
        let r = min(rows - 1, Int(y)), c = min(columns - 1, Int(x))
        let fy = Float(y - Double(r)), fx = Float(x - Double(c))
        var sum: Float = 0, weight: Float = 0
        for (dr, dc, w) in [(0, 0, (1 - fy) * (1 - fx)), (0, 1, (1 - fy) * fx), (1, 0, fy * (1 - fx)), (1, 1, fy * fx)] where w > 0 {
            let v = grid[min(rows - 1, r + dr) * columns + min(columns - 1, c + dc)]
            if !v.isNaN { sum += v * w; weight += w }
        }
        return weight > 0.05 ? sum / weight : nil
    }
}

/// Colours for water by bite index: quiet slate when slow, then amber, then green. No blue, so
/// coloured water never looks like plain map water.
enum WaterRamp {
    private static let stops: [(Double, (Double, Double, Double))] = [
        (30, (112, 118, 146)), (43, (150, 134, 140)), (52, (244, 178, 62)), (61, (150, 196, 58)), (74, (20, 160, 92)),
    ]

    static func rgb(_ index: Double) -> (Double, Double, Double) {
        guard index > stops[0].0 else { return stops[0].1 }
        for (a, b) in zip(stops, stops.dropFirst()) where index <= b.0 {
            let f = (index - a.0) / (b.0 - a.0)
            return (a.1.0 + (b.1.0 - a.1.0) * f, a.1.1 + (b.1.1 - a.1.1) * f, a.1.2 + (b.1.2 - a.1.2) * f)
        }
        return stops[stops.count - 1].1
    }

    static func color(_ index: Double) -> Color {
        let c = rgb(index)
        return Color(red: c.0 / 255, green: c.1 / 255, blue: c.2 / 255)
    }

    static let gradient = LinearGradient(colors: stride(from: 30.0, through: 74, by: 4).map(color), startPoint: .leading, endPoint: .trailing)
}

final class WaterOverlay: NSObject, MKOverlay {
    let coordinate = CLLocationCoordinate2D(latitude: 0, longitude: 0)
    let boundingMapRect = MKMapRect.world
}

/// Paints water pixels in the colour of the bite index. Called by MapKit on its own threads.
final class WaterRenderer: MKOverlayRenderer {
    struct Look: Equatable { var field = ScoreField(); var species = Species.general }

    private let lock = NSLock()
    private var current = Look()
    var look: Look {
        get { lock.withLock { current } }
        set {
            let changed = lock.withLock { () -> Bool in
                guard current != newValue else { return false }
                current = newValue
                painted = []
                needsAll = true
                return true
            }
            guard changed else { return }
            setNeedsDisplay()
            settle()
        }
    }

    // MapKit loses tiles in two ways when the look changes: it drops the request for a tile it is
    // drawing at that moment, and it can stop refreshing before the last drawn tile is on the
    // screen. So once drawing has been quiet for a moment, everything is asked for once more, and
    // then the last tile again, which brings its finished picture to the screen.
    private var drawing = 0
    private var lastDrawn = ContinuousClock.now
    private var lastRect = MKMapRect.null
    /// Tiles drawn with the current look since the map last moved.
    private var painted: Set<[Double]> = []
    private var needsAll = false
    private var needsLast = false
    private var isWaiting = false

    /// Tiles thrown away on the way are drawn anew when the map comes back to them.
    func mapWillMove() { lock.withLock { painted = [] } }

    private func settle() {
        guard lock.withLock({ defer { isWaiting = true }; return !isWaiting }) else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in
            guard let self else { return }
            enum Step { case wait, all, last(MKMapRect), done }
            let step = lock.withLock { () -> Step in
                self.isWaiting = false
                guard self.drawing == 0, self.lastDrawn.duration(to: .now) > .milliseconds(400) else { return .wait }
                if self.needsAll { self.needsAll = false; self.painted = []; return .all }
                if self.needsLast { self.needsLast = false; return .last(self.lastRect) }
                return .done
            }
            switch step {
            case .wait: settle()
            case .all: setNeedsDisplay(); settle()
            case .last(let rect): setNeedsDisplay(rect.insetBy(dx: rect.width / 4, dy: rect.height / 4))
            case .done: break
            }
        }
    }

    /// RGB for the index 0...100 in steps of a tenth, so a slope shows no bands.
    private static let palette: [(UInt8, UInt8, UInt8)] = (0...1000).map {
        let c = WaterRamp.rgb(Double($0) / 10)
        return (UInt8(c.0), UInt8(c.1), UInt8(c.2))
    }

    override func draw(_ mapRect: MKMapRect, zoomScale: MKZoomScale, in context: CGContext) {
        let look = lock.withLock {
            drawing += 1
            if painted.insert([mapRect.minX, mapRect.minY, mapRect.width]).inserted { needsLast = true }
            return current
        }
        defer {
            let isNew = lock.withLock {
                drawing -= 1
                lastDrawn = .now
                lastRect = mapRect
                return needsLast
            }
            if isNew { settle() }
        }
        guard let image = image(mapRect, look: look, width: min(512, max(64, Int((mapRect.width * zoomScale * contentScaleFactor).rounded())))) else { return }
        let rect = rect(for: mapRect)
        context.saveGState()
        context.interpolationQuality = .medium
        context.translateBy(x: rect.minX, y: rect.maxY)
        context.scaleBy(x: 1, y: -1)
        context.draw(image, in: CGRect(origin: .zero, size: rect.size))
        context.restoreGState()
    }

    private func image(_ mapRect: MKMapRect, look: Look, width: Int) -> CGImage? {
        let height = max(1, Int(Double(width) * mapRect.height / mapRect.width))
        let west = mapRect.minX / MKMapSize.world.width * 360 - 180
        let degrees = mapRect.width / MKMapSize.world.width * 360 / Double(width)
        let tiles = degrees < 0.006 ? WaterTiles.best(latitude: MKMapPoint(x: mapRect.midX, y: mapRect.midY).coordinate.latitude, longitude: west + mapRect.width / MKMapSize.world.width * 180) : WaterTiles.coarse
        let r = Double(tiles.resolution)
        let perPixel = degrees * r
        let samples = min(4, max(1, Int(perPixel.rounded(.up))))
        var reader = WaterTiles.Reader(tiles)
        var out = [UInt8](repeating: 0, count: width * height * 4)
        var painted = false
        let ranges = FishRanges.shared
        for row in 0..<height {
            let latitude = MKMapPoint(x: mapRect.minX, y: mapRect.minY + (Double(row) + 0.5) / Double(height) * mapRect.height).coordinate.latitude
            let y = (latitude + 90) * r
            // The range is the same for a whole half-degree cell: looked up once per cell and row.
            var livesCell = Int.min, livesKind: UInt8 = 0, lives = true
            for column in 0..<width {
                let longitude = west + (Double(column) + 0.5) * degrees
                let x = (longitude + 180) * r
                var cover: Float = 0
                var kind: UInt8 = 0
                if perPixel < 1 {
                    // Closer than one water pixel: soften the steps along the shore.
                    let bx = x - 0.5, by = y - 0.5
                    let x0 = Int(bx.rounded(.down)), y0 = Int(by.rounded(.down))
                    let fx = Float(bx - Double(x0)), fy = Float(by - Double(y0))
                    for (dx, dy, w) in [(0, 0, (1 - fx) * (1 - fy)), (1, 0, fx * (1 - fy)), (0, 1, (1 - fx) * fy), (1, 1, fx * fy)] {
                        let k = reader.pixel(x: x0 + dx, y: y0 + dy)
                        if k != 0 { cover += w; kind = max(kind, k) }
                    }
                    cover = min(1, max(0, (cover - 0.3) / 0.4))
                } else {
                    // Further out: a river one pixel wide still shows.
                    var hits = 0
                    for a in 0..<samples {
                        for b in 0..<samples {
                            let k = reader.pixel(x: Int((x + (Double(a) + 0.5) / Double(samples) * perPixel - perPixel / 2).rounded(.down)),
                                                 y: Int(y + (Double(b) + 0.5) / Double(samples) * perPixel - perPixel / 2))
                            if k != 0 { hits += 1; kind = max(kind, k) }
                        }
                    }
                    if hits > 0 { cover = max(0.55, Float(hits) / Float(samples * samples)) }
                }
                guard cover > 0.01 else { continue }
                painted = true
                let isSalt = kind == 2
                if look.species != .general {
                    let cell = Int(((longitude + 180) * 2).rounded(.down))
                    if cell != livesCell || kind != livesKind {
                        livesCell = cell
                        livesKind = kind
                        lives = ranges.lives(look.species, latitude: latitude, longitude: longitude, salt: isSalt)
                    }
                }
                var color: (UInt8, UInt8, UInt8) = (120, 130, 145)
                // Grey over Apple's blue: no data yet, or the chosen fish does not live here.
                var alpha: Float = lives ? 0.30 : 0.62
                if lives, let value = look.field.value(latitude: latitude, longitude: longitude, isSalt: isSalt) {
                    color = Self.palette[min(1000, max(0, Int(value * 10)))]
                    alpha = 0.80
                }
                let a = alpha * cover, at = (row * width + column) * 4
                out[at] = UInt8(Float(color.0) * a)
                out[at + 1] = UInt8(Float(color.1) * a)
                out[at + 2] = UInt8(Float(color.2) * a)
                out[at + 3] = UInt8(255 * a)
            }
        }
        guard painted, let provider = CGDataProvider(data: Data(out) as CFData) else { return nil }
        return CGImage(width: width, height: height, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: width * 4,
                       space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue),
                       provider: provider, decode: nil, shouldInterpolate: true, intent: .defaultIntent)
    }
}

/// A saved spot or a logged catch on the map.
struct MapMark: Equatable, Identifiable {
    enum Kind { case spot, grab }
    let id: UUID
    let kind: Kind
    let name: String
    let latitude: Double
    let longitude: Double
    /// The bite index at the shown hour, for spots.
    let index: Int?
    /// Fish logged at a spot.
    var catches = 0
}

final class MarkAnnotation: NSObject, MKAnnotation {
    let mark: MapMark
    init(_ mark: MapMark) { self.mark = mark }
    var coordinate: CLLocationCoordinate2D { .init(latitude: mark.latitude, longitude: mark.longitude) }
    var title: String? { mark.name }
    var subtitle: String? { mark.catches > 0 ? String(localized: "Fish caught: \(mark.catches)") : nil }
}

/// The map itself: Apple's muted map with the coloured water on top.
struct WaterMapCanvas: UIViewRepresentable {
    let look: WaterRenderer.Look
    let pin: CLLocationCoordinate2D?
    let pinIndex: Double?
    let marks: [MapMark]
    let isSatellite: Bool
    let barHeight: CGFloat
    /// Counts up when the map should move to `target`.
    let moves: Int
    let target: MKCoordinateRegion
    let showsUser: Bool
    let onRegion: (MKCoordinateRegion) -> Void
    let onTap: (CLLocationCoordinate2D, _ toleranceKilometers: Double) -> Void
    let onSpot: (UUID) -> Void
    let onUser: (CLLocation) -> Void

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> MKMapView {
        let map = MKMapView()
        context.coordinator.setStyle(isSatellite, on: map)
        map.isPitchEnabled = false
        map.isRotateEnabled = false
        map.showsCompass = false
        map.delegate = context.coordinator
        map.addOverlay(WaterOverlay(), level: .aboveRoads)
        map.setRegion(target, animated: false)
        context.coordinator.moves = moves
        let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tapped))
        // Double-tap to zoom keeps working.
        for case let double as UITapGestureRecognizer in map.gestureRecognizers ?? [] where double.numberOfTapsRequired == 2 {
            tap.require(toFail: double)
        }
        map.addGestureRecognizer(tap)
        return map
    }

    func updateUIView(_ map: MKMapView, context: Context) {
        let coordinator = context.coordinator
        coordinator.onRegion = onRegion
        coordinator.onTap = onTap
        coordinator.onSpot = onSpot
        coordinator.onUser = onUser
        coordinator.look = look
        coordinator.renderer?.look = look
        coordinator.setStyle(isSatellite, on: map)
        map.showsUserLocation = showsUser
        let margins = UIEdgeInsets(top: 8, left: 16, bottom: barHeight + 4, right: 16)
        if map.layoutMargins != margins {
            map.insetsLayoutMarginsFromSafeArea = false
            map.layoutMargins = margins
        }
        if coordinator.moves != moves {
            coordinator.moves = moves
            map.setRegion(target, animated: true)
        }
        coordinator.setMarks(marks, on: map)
        coordinator.setPin(pin, index: pinIndex, on: map)
    }

    final class Coordinator: NSObject, MKMapViewDelegate {
        var onRegion: (MKCoordinateRegion) -> Void = { _ in }
        var onTap: (CLLocationCoordinate2D, Double) -> Void = { _, _ in }
        var onSpot: (UUID) -> Void = { _ in }
        var onUser: (CLLocation) -> Void = { _ in }
        private var marks: [UUID: MarkAnnotation] = [:]
        var look = WaterRenderer.Look()
        var renderer: WaterRenderer?
        var moves = 0
        private var pin: MKPointAnnotation?

        private var isSatellite: Bool?

        func setStyle(_ satellite: Bool, on map: MKMapView) {
            guard satellite != isSatellite else { return }
            isSatellite = satellite
            if satellite {
                let style = MKHybridMapConfiguration(elevationStyle: .flat)
                style.pointOfInterestFilter = .excludingAll
                map.preferredConfiguration = style
            } else {
                let style = MKStandardMapConfiguration(elevationStyle: .flat, emphasisStyle: .muted)
                style.pointOfInterestFilter = .excludingAll
                map.preferredConfiguration = style
            }
        }

        func setPin(_ coordinate: CLLocationCoordinate2D?, index: Double?, on map: MKMapView) {
            guard let coordinate else {
                if let pin { map.removeAnnotation(pin) }
                pin = nil
                return
            }
            let color = UIColor(index.map { WaterRamp.color($0) } ?? .gray)
            if let pin, pin.coordinate.latitude == coordinate.latitude, pin.coordinate.longitude == coordinate.longitude {
                (map.view(for: pin) as? MKMarkerAnnotationView)?.markerTintColor = color
                return
            }
            if let pin { map.removeAnnotation(pin) }
            let new = MKPointAnnotation()
            new.coordinate = coordinate
            pin = new
            map.addAnnotation(new)
        }

        func setMarks(_ new: [MapMark], on map: MKMapView) {
            let wanted = Dictionary(new.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
            for (id, old) in marks where wanted[id] != old.mark {
                map.removeAnnotation(old)
                marks[id] = nil
            }
            for (id, mark) in wanted where marks[id] == nil {
                let annotation = MarkAnnotation(mark)
                marks[id] = annotation
                map.addAnnotation(annotation)
            }
        }

        func mapView(_ mapView: MKMapView, didSelect annotation: any MKAnnotation) {
            guard let annotation = annotation as? MarkAnnotation, annotation.mark.kind == .spot else { return }
            mapView.deselectAnnotation(annotation, animated: false)
            onSpot(annotation.mark.id)
        }

        func mapView(_ mapView: MKMapView, didUpdate userLocation: MKUserLocation) {
            if let location = userLocation.location { onUser(location) }
        }

        @objc func tapped(_ tap: UITapGestureRecognizer) {
            guard let map = tap.view as? MKMapView else { return }
            let point = tap.location(in: map)
            // A pin answers its own tap.
            var hit = map.hitTest(point, with: nil)
            while let view = hit {
                if view is MKAnnotationView { return }
                hit = view.superview
            }
            let here = map.convert(point, toCoordinateFrom: map)
            let beside = map.convert(CGPoint(x: point.x + 22, y: point.y), toCoordinateFrom: map)
            onTap(here, MKMapPoint(here).distance(to: MKMapPoint(beside)) / 1000)
        }

        func mapView(_ mapView: MKMapView, rendererFor overlay: any MKOverlay) -> MKOverlayRenderer {
            let renderer = WaterRenderer(overlay: overlay)
            renderer.look = look
            self.renderer = renderer
            return renderer
        }

        func mapView(_ mapView: MKMapView, viewFor annotation: any MKAnnotation) -> MKAnnotationView? {
            if let mark = (annotation as? MarkAnnotation)?.mark {
                let view = MKMarkerAnnotationView(annotation: annotation, reuseIdentifier: nil)
                view.animatesWhenAdded = false
                switch mark.kind {
                case .spot:
                    if let index = mark.index { view.glyphText = index.localDigits } else { view.glyphImage = UIImage(systemName: "mappin") }
                    view.markerTintColor = UIColor(mark.index.map { WaterRamp.color(Double($0)) } ?? Theme.accent)
                    view.displayPriority = .required
                    view.subtitleVisibility = .visible
                    view.accessibilityValue = [mark.index.map { BiteScale.label(Double($0)) }, (annotation.subtitle ?? nil)].compactMap(\.self).joined(separator: ", ")
                case .grab:
                    view.glyphImage = UIImage(systemName: "fish")
                    view.markerTintColor = .systemOrange
                    view.accessibilityLabel = mark.name == String(localized: "Catch") ? mark.name : "\(String(localized: "Catch")), \(mark.name)"
                    // A spot's pin stays in front and gets the tap.
                    view.zPriority = .min
                    view.displayPriority = .required
                }
                return view
            }
            guard annotation is MKPointAnnotation else { return nil }
            let view = MKMarkerAnnotationView(annotation: annotation, reuseIdentifier: nil)
            view.glyphImage = UIImage(systemName: "fish.fill")
            view.displayPriority = .required
            return view
        }

        func mapView(_ mapView: MKMapView, regionWillChangeAnimated animated: Bool) { renderer?.mapWillMove() }

        func mapView(_ mapView: MKMapView, regionDidChangeAnimated animated: Bool) { onRegion(mapView.region) }
    }
}
