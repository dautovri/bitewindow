import UIKit

/// Where location access is turned back on: the app's page in Settings, or on a Mac, where an
/// app has none, Location Services in System Settings.
@MainActor
enum LocationSettings {
    static func open() {
        #if targetEnvironment(macCatalyst)
        let address = "x-apple.systempreferences:com.apple.preference.security?Privacy_LocationServices"
        #else
        let address = UIApplication.openSettingsURLString
        #endif
        if let url = URL(string: address) { UIApplication.shared.open(url) }
    }
}
