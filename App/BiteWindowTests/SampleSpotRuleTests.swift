import Foundation
import Testing
@testable import BiteWindow

/// The welcome screen's sample never uses up a free spot (`SampleSpotRule`).
@MainActor
struct SampleSpotRuleTests {
    private let limit = EntitlementManager.freeSpotLimit
    private let sample = SampleSpotRule.Saved(id: UUID(), isSample: true)

    private func own(_ count: Int) -> [SampleSpotRule.Saved] {
        (0..<count).map { _ in .init(id: UUID(), isSample: false) }
    }

    private func adding(to spots: [SampleSpotRule.Saved], pro: Bool = false) -> SampleSpotRule.Outcome {
        SampleSpotRule.addingOwnSpot(to: spots, isUnlimited: pro, freeLimit: limit)
    }

    @Test func theFirstOwnSpotReplacesTheSampleWithoutPlans() {
        #expect(adding(to: [sample]) == .add(replacing: [sample.id]))
        // Also with a free limit of one: the sample alone never brings the plans.
        #expect(SampleSpotRule.addingOwnSpot(to: [sample], isUnlimited: false, freeLimit: 1) == .add(replacing: [sample.id]))
    }

    @Test func theSampleUsesNoFreeSpot() {
        #expect(SampleSpotRule.ownCount([sample] + own(2)) == 2)
        // Sample and one spot short of the limit: the last free spot is still there, and the sample goes.
        #expect(adding(to: [sample] + own(limit - 1)) == .add(replacing: [sample.id]))
    }

    @Test func ownSpotsMeetTheLimitAsBefore() {
        #expect(adding(to: own(1)) == .add(replacing: []))
        #expect(adding(to: own(limit - 1)) == .add(replacing: []))
        #expect(adding(to: own(limit)) == .limitReached)
        #expect(adding(to: [sample] + own(limit)) == .limitReached)
        // One own spot with a free limit of one: the plans, sample or not.
        #expect(SampleSpotRule.addingOwnSpot(to: own(1), isUnlimited: false, freeLimit: 1) == .limitReached)
        #expect(SampleSpotRule.addingOwnSpot(to: [sample] + own(1), isUnlimited: false, freeLimit: 1) == .limitReached)
    }

    @Test func withProTheOwnSpotIsAddedNextToTheSample() {
        #expect(adding(to: [sample], pro: true) == .add(replacing: []))
        #expect(adding(to: [sample] + own(limit + 2), pro: true) == .add(replacing: []))
    }

    @Test func aSampleFishedAtIsThePersonsOwn() {
        let fished = SampleSpotRule.Saved(id: UUID(), isSample: true, hasTrips: true)
        #expect(!fished.isGuest)
        #expect(adding(to: [fished]) == .add(replacing: []))
        #expect(adding(to: [fished] + own(limit - 1)) == .limitReached)
    }

    @Test func theSampleIsSavedOnlyWhileAFreeSpotIsLeft() {
        #expect(SampleSpotRule.savesSample(with: [], isUnlimited: false, freeLimit: limit))
        #expect(SampleSpotRule.savesSample(with: own(limit - 1), isUnlimited: false, freeLimit: limit))
        #expect(!SampleSpotRule.savesSample(with: own(limit), isUnlimited: false, freeLimit: limit))
        #expect(SampleSpotRule.savesSample(with: own(limit), isUnlimited: true, freeLimit: limit))
    }

    // MARK: Updating from a version that did not flag the sample

    private let known = SampleWater.all.map { SampleSpotRule.KnownSample(name: $0.name, latitude: $0.latitude, longitude: $0.longitude) }

    private func spot(_ name: String, _ latitude: Double, _ longitude: Double) -> SampleSpotRule.Unflagged {
        .init(id: UUID(), name: name, latitude: latitude, longitude: longitude)
    }

    @Test func anUnflaggedSampleIsKnownByNameAndPlace() {
        let constance = spot("Lake Constance", 47.62, 9.38), mine = spot("Müggelsee", 52.43, 13.65)
        #expect(SampleSpotRule.unflaggedSamples(among: [constance, mine], rememberedID: nil, known: known) == [constance.id])
        // Every region's sample is known, whatever the phone's region is now.
        for water in SampleWater.all {
            let saved = spot(water.name, water.latitude, water.longitude)
            #expect(SampleSpotRule.unflaggedSamples(among: [saved], rememberedID: nil, known: known) == [saved.id])
        }
    }

    @Test func aRenamedSampleOrAPinNearbyIsThePersonsOwn() {
        let renamed = spot("Bodensee, Hafen", 47.62, 9.38), nearby = spot("Lake Constance", 47.6213, 9.3794)
        #expect(SampleSpotRule.unflaggedSamples(among: [renamed, nearby], rememberedID: nil, known: known).isEmpty)
    }

    @Test func theRememberedIDWinsOverTheName() {
        let renamed = spot("My lake", 47.62, 9.38)
        #expect(SampleSpotRule.unflaggedSamples(among: [renamed], rememberedID: renamed.id.uuidString, known: known) == [renamed.id])
    }

    /// The upgrader's trap: only the old, unflagged sample saved. Once flagged, the own spot replaces it.
    @Test func anUpgraderWithOnlyTheSampleGetsTheirSpot() {
        let old = spot("Loch Lomond", 56.08, -4.58)
        let ids = SampleSpotRule.unflaggedSamples(among: [old], rememberedID: nil, known: known)
        let saved = [SampleSpotRule.Saved(id: old.id, isSample: ids.contains(old.id))]
        #expect(SampleSpotRule.addingOwnSpot(to: saved, isUnlimited: false, freeLimit: 1) == .add(replacing: [old.id]))
        #expect(adding(to: saved + own(limit - 1)) == .add(replacing: [old.id]))
    }
}
