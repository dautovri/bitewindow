import SwiftUI

/// Marks the welcome screen's sample wherever a spot's name shows, so nobody takes it for a
/// water they saved: it uses no free spot and the first own water replaces it (`SampleSpotRule`).
struct SampleSpotLabel: View {
    var body: some View {
        Text("Sample spot", comment: "Small tag next to the name of the example fishing spot the welcome screen saved")
            .font(.caption.weight(.semibold))
            .foregroundStyle(Theme.accent)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(Theme.accent.opacity(0.14), in: .capsule)
    }
}
