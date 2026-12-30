#if targetEnvironment(macCatalyst)
import SwiftUI

extension FocusedValues {
    @Entry var router: AppRouter?
}

/// The Mac app's menu bar: Settings under the app menu with ⌘, and the three tabs under View
/// with ⌘1 to ⌘3.
struct MacCommands: Commands {
    @FocusedValue(\.router) private var router

    var body: some Commands {
        CommandGroup(replacing: .appSettings) {
            Button("Settings", systemImage: "gearshape") { router?.showSettings = true }
                .keyboardShortcut(",", modifiers: .command)
                .disabled(isBlocked)
        }
        CommandGroup(before: .toolbar) {
            tab("Map", "map", AppRouter.Tab.map, "1")
            tab("Spots", "list.bullet", AppRouter.Tab.forecast, "2")
            tab("Journal", "book", AppRouter.Tab.log, "3")
            Divider()
        }
    }

    /// No window in front, or one with something open over its tabs.
    private var isBlocked: Bool {
        guard let router else { return true }
        return router.isWelcomeUp || router.showSettings || router.guide != nil
    }

    private func tab(_ title: LocalizedStringKey, _ symbol: String, _ tag: Int, _ key: KeyEquivalent) -> some View {
        Button(title, systemImage: symbol) { router?.selectedTab = tag }
            .keyboardShortcut(key, modifiers: .command)
            .disabled(isBlocked)
    }
}
#endif
