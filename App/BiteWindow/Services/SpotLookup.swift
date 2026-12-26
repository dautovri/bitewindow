import BiteCore
import CoreLocation
import Observation

/// What Apple's geocoder knows about a point on the map: the lake, river or sea there (if
/// any), the country and the time zone. Needs a connection but no location permission: the
/// coordinates are the crosshair's, not the phone's.
struct SpotSuggestion: Sendable {
    /// The water's name, e.g. "Lake Minnetonka" or "Baltic Sea".
    var waterName: String?
    /// Salt when the point is in a sea, fresh in inland water; nil when neither was found.
    var water: WaterType?
    var regionCode: String?
    var timeZoneID: String?
    /// False when the geocoder did not answer in time (offline): nothing is known either way.
    var answered = false

    /// The geocoder answered and found no water at the point.
    var looksLikeLand: Bool { answered && water == nil }

    /// Asks the geocoder, giving up after `timeout` seconds so adding a spot never hangs. The
    /// two run as separate tasks and the first to finish answers: a task group would wait for
    /// the geocoder even after the timeout, and offline that can take half a minute.
    static func lookup(latitude: Double, longitude: Double, timeout: TimeInterval = 3) async -> SpotSuggestion {
        let once = Once()
        return await withCheckedContinuation { (continuation: CheckedContinuation<SpotSuggestion, Never>) in
            Task {
                let found = await geocode(latitude: latitude, longitude: longitude)
                if await once.claim() { continuation.resume(returning: found ?? SpotSuggestion()) }
            }
            Task {
                try? await Task.sleep(for: .seconds(timeout))
                if await once.claim() { continuation.resume(returning: SpotSuggestion()) }
            }
        }
    }

    /// Lets exactly one of the two racers resume the continuation.
    private actor Once {
        private var claimed = false
        func claim() -> Bool {
            if claimed { return false }
            claimed = true
            return true
        }
    }

    private static func geocode(latitude: Double, longitude: Double) async -> SpotSuggestion? {
        let location = CLLocation(latitude: latitude, longitude: longitude)
        guard let placemark = try? await CLGeocoder().reverseGeocodeLocation(location).first else { return nil }
        var suggestion = SpotSuggestion(answered: true)
        suggestion.regionCode = placemark.isoCountryCode
        suggestion.timeZoneID = placemark.timeZone?.identifier
        if let lake = placemark.inlandWater, !lake.isEmpty {
            suggestion.waterName = lake
            suggestion.water = .warmFreshwater
        } else if let sea = placemark.ocean, !sea.isEmpty {
            suggestion.waterName = sea
            suggestion.water = .inshoreSalt
        }
        return suggestion
    }
}

/// Centres the map on the phone, on request only. Location is never needed to use the app:
/// permission is asked the first time the button is tapped, and only "while using".
@MainActor
@Observable
final class LocationCenter: NSObject, @MainActor CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    /// Counts up each time the map should fly to `position`.
    private(set) var centerRequests = 0
    @ObservationIgnored private(set) var position: CLLocationCoordinate2D?
    /// True after the user refused: the button then explains where to allow it.
    private(set) var isDenied = false
    @ObservationIgnored private var wantsCenter = false
    /// The position the map was last centred on.
    @ObservationIgnored private var shown: CLLocation?
    @ObservationIgnored var seenByMap: CLLocation?

    override init() {
        super.init()
        manager.delegate = self
        isAuthorized = statusAllows
    }

    /// Observed, so the map shows the "you are here" dot only once location is allowed:
    /// asking MapKit for the dot earlier would make iOS show the permission prompt unasked.
    private(set) var isAuthorized = false

    private var statusAllows: Bool {
        manager.authorizationStatus == .authorizedWhenInUse || manager.authorizationStatus == .authorizedAlways
    }

    func requestCenter() {
        switch manager.authorizationStatus {
        case .notDetermined:
            wantsCenter = true
            manager.requestWhenInUseAuthorization()
        case .denied, .restricted:
            isDenied = true
        default:
            find()
        }
    }

    /// The last known position at once; an old or missing one is also asked for again.
    private func find() {
        // The map's own dot often knows the place before this manager does.
        shown = [manager.location, seenByMap].compactMap { $0 }.max { $0.timestamp < $1.timestamp }
        if let shown {
            position = shown.coordinate
            centerRequests += 1
            if shown.timestamp.timeIntervalSinceNow > -300 { return }
        }
        // Coarse is enough to centre a map, and much quicker.
        manager.desiredAccuracy = kCLLocationAccuracyKilometer
        manager.requestLocation()
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        // The map is there already: do not pull it back from where the user has panned meanwhile.
        guard let found = locations.last, shown.map({ $0.distance(from: found) > 2000 }) ?? true else { return }
        shown = found
        position = found.coordinate
        centerRequests += 1
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: any Error) {
        // Nothing to move to; the button can be tapped again.
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        isDenied = manager.authorizationStatus == .denied || manager.authorizationStatus == .restricted
        isAuthorized = statusAllows
        if wantsCenter, isAuthorized {
            wantsCenter = false
            find()
        }
    }
}

/// Cold or warm fresh water, from the ground's height and the latitude. Asked once in the
/// background after a spot is added; nil (no answer) keeps the regional default. Only the
/// centre of the spot's 5 km cell is sent, as for the weather, never the spot itself.
enum ColdWaterHint {
    /// Mountain lakes (Tahoe, alpine lakes) and the far north hold trout, not walleye or pike.
    static let coldElevationMeters = 1500.0
    static let coldLatitude = 55.0

    static func isCold(latitude: Double, longitude: Double) async -> Bool? {
        if abs(latitude) >= coldLatitude { return true }
        guard let cell = Geohash.decode(Geohash.encode(latitude: latitude, longitude: longitude, precision: 5)) else { return nil }
        var components = URLComponents(string: "https://api.open-meteo.com/v1/elevation")
        components?.queryItems = [
            URLQueryItem(name: "latitude", value: String(format: "%.3f", cell.latitude)),
            URLQueryItem(name: "longitude", value: String(format: "%.3f", cell.longitude)),
        ]
        guard let url = components?.url else { return nil }
        var request = URLRequest(url: url)
        request.timeoutInterval = 8
        struct Payload: Decodable { let elevation: [Double] }
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              (response as? HTTPURLResponse)?.statusCode == 200,
              let height = (try? JSONDecoder().decode(Payload.self, from: data))?.elevation.first else { return nil }
        return height >= coldElevationMeters
    }
}

/// One position fix for a catch. Asks for location only when the angler taps "Add where I am";
/// fills in by itself on a running trip once location was allowed earlier.
@MainActor
@Observable
final class CatchLocator: NSObject, @MainActor CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private(set) var isLocating = false
    private(set) var isDenied = false
    private(set) var coordinate: CLLocationCoordinate2D?
    /// Goes up with every accepted fix, so the same position twice still counts.
    private(set) var fixes = 0
    /// True after a tap gave no usable position (error, or worse than 200 m).
    private(set) var failed = false
    @ObservationIgnored private var wantsFix = false

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
    }

    var isAuthorized: Bool {
        manager.authorizationStatus == .authorizedWhenInUse || manager.authorizationStatus == .authorizedAlways
    }

    func locate() {
        failed = false
        switch manager.authorizationStatus {
        case .notDetermined:
            wantsFix = true
            isLocating = true
            manager.requestWhenInUseAuthorization()
        case .denied, .restricted:
            isDenied = true
        default:
            isLocating = true
            manager.requestLocation()
        }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        isDenied = manager.authorizationStatus == .denied || manager.authorizationStatus == .restricted
        guard wantsFix, manager.authorizationStatus != .notDetermined else { return }
        wantsFix = false
        if isAuthorized { manager.requestLocation() } else { isLocating = false }
        if isDenied { isLocating = false }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        isLocating = false
        // A fix worse than 200 m would put the pin on the wrong bank.
        guard let fix = locations.last, fix.horizontalAccuracy >= 0, fix.horizontalAccuracy <= 200 else {
            failed = true
            return
        }
        coordinate = fix.coordinate
        fixes += 1
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: any Error) {
        isLocating = false
        failed = true
    }
}
