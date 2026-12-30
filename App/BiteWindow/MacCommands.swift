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
            Button("Settings", systemImage: "gearshape") { whenNothingIsOpen { router?.showSettings = true } }
                .keyboardShortcut(",", modifiers: .command)
                .disabled(isBlocked)
        }
        CommandGroup(after: .sidebar) {
            tab("Map", "map", AppRouter.Tab.map, "1")
            tab("Spots", "list.bullet", AppRouter.Tab.forecast, "2")
            tab("Journal", "book", AppRouter.Tab.log, "3")
        }
        CommandGroup(replacing: .help) {
            Button("Support", systemImage: "questionmark.circle") { UIApplication.shared.open(AppAbout.app.support) }
        }
    }

    /// No window in front, or one with something open over its tabs.
    private var isBlocked: Bool {
        guard let router else { return true }
        return router.isWelcomeUp || router.showSettings || router.guide != nil
    }

    /// Over any other open sheet Settings could not appear and would come up by itself later, and
    /// another tab would take an unsaved catch away with its editor.
    private func whenNothingIsOpen(_ action: () -> Void) {
        let isAnythingPresented = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            .filter { $0.activationState == .foregroundActive }
            .flatMap(\.windows)
            .contains { $0.rootViewController.map(Self.hasPresentation) ?? false }
        if !isAnythingPresented { action() }
    }

    private static func hasPresentation(_ controller: UIViewController) -> Bool {
        controller.presentedViewController != nil || controller.children.contains(where: hasPresentation)
    }

    private func tab(_ title: LocalizedStringKey, _ symbol: String, _ tag: Int, _ key: KeyEquivalent) -> some View {
        Button(title, systemImage: symbol) { whenNothingIsOpen { router?.selectedTab = tag } }
            .keyboardShortcut(key, modifiers: .command)
            .disabled(isBlocked)
    }
}
#endif
