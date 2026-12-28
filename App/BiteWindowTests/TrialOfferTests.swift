import Foundation
import Testing
@testable import BiteWindow

/// When the Pro trial is offered by itself after the welcome screen.
struct TrialOfferTests {
    private let sample = UUID(), own = UUID(), second = UUID()

    private func due(_ spots: [UUID], sample: UUID? = nil, isPro: Bool = false, isArmed: Bool = true) -> Bool {
        WelcomeView.trialOfferIsDue(spotIDs: spots, sampleSpotID: sample?.uuidString, isPro: isPro, isArmed: isArmed)
    }

    @Test func theSampleAloneBringsNoOffer() {
        #expect(!due([sample], sample: sample))
    }

    @Test func theFirstOwnWaterBringsIt() {
        #expect(due([sample, own], sample: sample))
        // Skip, then a water of their own: no sample was ever saved.
        #expect(due([own]))
        // The sample was deleted before the own water was added.
        #expect(due([own], sample: sample))
    }

    @Test func notWithoutSpotsOrWithMoreThanOne() {
        #expect(!due([]))
        #expect(!due([sample, own, second], sample: sample))
    }

    @Test func neverForProOrOnceItWasShown() {
        #expect(!due([own], isPro: true))
        #expect(!due([own], isArmed: false))
    }
}
