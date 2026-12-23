import Foundation
import SwiftData
import WidgetKit
import os

/// Writes what the widgets show (see `WidgetSnapshot`) from the saved forecasts and tells
/// WidgetKit to redraw. Called whenever forecasts are refreshed, the app comes forward or
/// the list of spots changes.
@MainActor
enum WidgetSnapshotWriter {
    static let days = 7

    /// The latest update; the next one waits for it, so an older snapshot never lands last.
    private static var last: Task<Void, Never>?

    /// Calls run one after another; `now` defaults to the moment each one starts.
    static func update(now: Date? = nil) async {
        let previous = last
        let task = Task { @MainActor in
            await previous?.value
            await run(now: now ?? Date())
        }
        last = task
        await task.value
    }

    private static func run(now: Date) async {
        // Spots that cannot be read right now are not gone: the widgets keep what they show.
        guard OfflineStore.isOpen else { return }
        // The main context outlives this call; models from a throwaway context would dangle.
        let spots = (try? OfflineStore.container.mainContext.fetch(FetchDescriptor<Spot>(sortBy: [SortDescriptor(\.createdAt)]))) ?? []
        let inputs = await DayOutlooks.inputs(for: spots)
        // Free users see today and tomorrow, as in the app.
        let outlooks = await DayOutlooks.compute(inputs, days: EntitlementManager.cachedIsPro ? days : EntitlementManager.freeDays,
                                                 now: now)
        let snapshot = WidgetSnapshot(updated: now, spots: inputs.map { input in
            WidgetSnapshot.Spot(id: input.id, name: input.name, timeZoneID: input.timeZone.identifier,
                                days: (outlooks[input.id] ?? []).map {
                                    .init(date: $0.date, index: $0.index, start: $0.window?.start, end: $0.window?.end)
                                })
        })
        // Nothing changed (same forecasts, same minute): spare the widgets a reload.
        if let old = WidgetSnapshot.load(), old.spots == snapshot.spots { return }
        if snapshot.save() {
            WidgetCenter.shared.reloadTimelines(ofKind: WidgetSnapshot.widgetKind)
        } else {
            Logger(subsystem: "com.dautovri.bitecurve", category: "widget").error("widget snapshot could not be saved")
        }
    }
}
