#if DEBUG && targetEnvironment(macCatalyst)
import UIKit

/// Debug only: the Mac app tests itself without showing a window on the desk
/// it is built on. Active while it hosts unit tests, and with `-MacHiddenRun`
/// (`open -g -j -n … --args -MacHiddenRun`): no Dock
/// icon, and every window is parked beyond the screens, where
/// `screencapture -l <number>` still gets its pixels. The numbers are in
/// tmp/windows.txt. Light mode: `-NSRequiresAquaSystemAppearance
/// YES`. AppKit is reached by name; Catalyst cannot import it.
@MainActor
enum MacHiddenRun {
    static var isActive: Bool {
        BiteWindowApp.isHostingTests || ProcessInfo.processInfo.arguments.contains("-MacHiddenRun")
    }

    private static let parked = CGPoint(x: -20_000, y: 0)
    private static var app: NSObject? {
        (NSClassFromString("NSApplication") as? NSObject.Type)?.value(forKey: "sharedApplication") as? NSObject
    }

    static func startIfAsked() {
        guard isActive, let app else { return }
        app.setValue(1, forKey: "activationPolicy") // .accessory
        app.perform(NSSelectorFromString("hide:"), with: nil)
        if ProcessInfo.processInfo.arguments.contains("-MacDark"),
           let dark = (NSClassFromString("NSAppearance") as? NSObject.Type)?
               .perform(NSSelectorFromString("appearanceNamed:"), with: "NSAppearanceNameDarkAqua")?.takeUnretainedValue() {
            app.setValue(dark, forKey: "appearance")
        }
        Task {
            while true {
                var lines: [String] = []
                for window in app.value(forKey: "windows") as? [NSObject] ?? [] {
                    guard let frame = (window.value(forKey: "frame") as? NSValue)?.cgRectValue,
                          let number = window.value(forKey: "windowNumber") as? Int else { continue }
                    if frame.minX > -10_000 { window.setValue(NSValue(cgPoint: parked), forKey: "frameOrigin") }
                    if ProcessInfo.processInfo.arguments.contains("-MacPicture") {
                        // Store pictures: drawn like the window in front.
                        for name in ["becomeKeyWindow", "becomeMainWindow"] { window.perform(NSSelectorFromString(name)) }
                    }
                    lines.append("\(number) \(Int(frame.width))x\(Int(frame.height)) visible=\(window.value(forKey: "visible") ?? "?")")
                }
                if !lines.isEmpty { app.perform(NSSelectorFromString("unhideWithoutActivation")) }
                try? lines.joined(separator: "\n").write(to: .temporaryDirectory.appending(path: "windows.txt"), atomically: true, encoding: .utf8)
                try? await Task.sleep(for: .milliseconds(100))
            }
        }
    }
}
#endif
