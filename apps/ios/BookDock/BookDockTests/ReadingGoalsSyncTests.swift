import Foundation
import XCTest

@testable import BookDock

final class ReadingGoalsSyncTests: XCTestCase {
    func testPreferencesDecodesOmittedEmptyAndPopulatedReadingGoals() throws {
        let decoder = JSONDecoder()

        // Older server or legacy UserDefaults cache without `readingGoals` key.
        let legacyJSON = Data(#"{"library":{"normalizeTitle":true},"trash":{"autoCleanDays":30}}"#.utf8)
        let legacy = try decoder.decode(BookDockServer.Preferences.self, from: legacyJSON)
        XCTAssertNil(legacy.readingGoals)

        // Newer server with empty `readingGoals` object.
        let emptyJSON = Data(#"{"readingGoals":{}}"#.utf8)
        let empty = try decoder.decode(BookDockServer.Preferences.self, from: emptyJSON)
        XCTAssertEqual(empty.readingGoals, ReadingGoalsConfig())

        // Newer server with mixed numbers and explicit nulls.
        let partialJSON = Data(#"{"readingGoals":{"dailyMinutes":30,"weeklyMinutes":null,"yearlyBooks":24}}"#.utf8)
        let partial = try decoder.decode(BookDockServer.Preferences.self, from: partialJSON)
        XCTAssertEqual(
            partial.readingGoals,
            ReadingGoalsConfig(dailyMinutes: 30, weeklyMinutes: nil, yearlyBooks: 24)
        )
    }

    func testReadingGoalsPayloadEncodesDisabledGoalsAsExplicitNull() throws {
        let payload = BookDockServer.readingGoalsPayload(
            ReadingGoalsConfig(dailyMinutes: 30, weeklyMinutes: nil, yearlyBooks: 12)
        )
        let data = try JSONSerialization.data(withJSONObject: ["readingGoals": payload])
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        let goals = try XCTUnwrap(root["readingGoals"] as? [String: Any])

        XCTAssertEqual(goals["dailyMinutes"] as? Int, 30)
        XCTAssertTrue(goals["weeklyMinutes"] is NSNull)
        XCTAssertEqual(goals["yearlyBooks"] as? Int, 12)
        XCTAssertEqual(Set(goals.keys), ["dailyMinutes", "weeklyMinutes", "yearlyBooks"])
    }

    @MainActor
    func testMode2ScopeSwitchingAndOldServerFallback() async throws {
        let previousPreferences = AppPreferences.load()
        defer { previousPreferences.save() }

        let account = ServerAccount(
            instance: URL(string: "https://goals-\(UUID().uuidString.lowercased()).example")!,
            id: "user-\(UUID().uuidString)"
        )
        let session = ServerSession(account: account, token: "token", expires: nil)
        let connection = try BookDockServer(saved: session)

        let model = AppModel()
        let localGoals = ReadingGoalsConfig(dailyMinutes: 25, weeklyMinutes: nil, yearlyBooks: 10)
        model.appPreferences.readingGoals = localGoals

        // Signed out: uses device-local goals.
        XCTAssertEqual(model.readingGoals, localGoals)
        XCTAssertFalse(model.isReadingGoalsPending)

        // Connected before first settings response: pending, does not leak local goals.
        try model.activate(connection)
        defer {
            if let key = model.serverSettingsKey {
                UserDefaults.standard.removeObject(forKey: key)
            }
            if let key = model.serverReadingGoalsSupportKey {
                UserDefaults.standard.removeObject(forKey: key)
            }
            model.resetAccountState()
        }
        XCTAssertTrue(model.isReadingGoalsPending)
        XCTAssertEqual(model.readingGoals, ReadingGoalsConfig())

        // Older server returns settings without `readingGoals` -> falls back to device goals.
        let oldServerPrefs = try JSONDecoder().decode(BookDockServer.Preferences.self, from: Data(#"{}"#.utf8))
        model.applyServerPreferences(oldServerPrefs)
        XCTAssertEqual(model.serverSupportsReadingGoals, false)
        XCTAssertFalse(model.isReadingGoalsPending)
        XCTAssertEqual(model.readingGoals, localGoals)

        model.resetAccountState()
        try model.activate(connection)
        XCTAssertEqual(model.serverSupportsReadingGoals, false)
        XCTAssertFalse(model.isReadingGoalsPending)
        XCTAssertEqual(model.readingGoals, localGoals)

        // Updating on confirmed older server persists locally without network failure.
        let updatedLocal = ReadingGoalsConfig(dailyMinutes: 40, weeklyMinutes: 180, yearlyBooks: nil)
        try await model.updateReadingGoals(updatedLocal)
        XCTAssertEqual(model.appPreferences.readingGoals, updatedLocal)
        XCTAssertEqual(model.readingGoals, updatedLocal)

        // Server upgraded later and returns `readingGoals` -> switches to account scope.
        let newServerPrefs = try JSONDecoder().decode(
            BookDockServer.Preferences.self,
            from: Data(#"{"readingGoals":{"dailyMinutes":60,"yearlyBooks":20}}"#.utf8)
        )
        model.applyServerPreferences(newServerPrefs)
        XCTAssertEqual(model.serverSupportsReadingGoals, true)
        XCTAssertFalse(model.isReadingGoalsPending)
        XCTAssertEqual(
            model.readingGoals,
            ReadingGoalsConfig(dailyMinutes: 60, weeklyMinutes: nil, yearlyBooks: 20)
        )
        // Device-local goals remain untouched for standalone use.
        XCTAssertEqual(model.appPreferences.readingGoals, updatedLocal)

        // Signing out restores device-local goals cleanly.
        model.resetAccountState()
        XCTAssertNil(model.serverSupportsReadingGoals)
        XCTAssertEqual(model.readingGoals, updatedLocal)
    }

    func testReadingGoalProgressAlignsWithDisplayedWholeMinutes() {
        // 5m54s against a 5m target displays as 5m / 5m -> 100%, not 118%.
        let at5m54s = ReadingGoalProgress.duration(currentSeconds: 354, targetSeconds: 300)
        XCTAssertEqual(at5m54s.ratio, 1.0, accuracy: 0.0001)
        XCTAssertEqual(at5m54s.percent, 100)
        XCTAssertTrue(at5m54s.isCompleted)
        XCTAssertFalse(at5m54s.isOverflow)
        XCTAssertEqual(at5m54s.remainingDisplaySeconds, 0)

        // 6m00s against a 5m target displays as 6m / 5m -> 120% overflow.
        let at6m = ReadingGoalProgress.duration(currentSeconds: 360, targetSeconds: 300)
        XCTAssertEqual(at6m.ratio, 1.2, accuracy: 0.0001)
        XCTAssertEqual(at6m.percent, 120)
        XCTAssertTrue(at6m.isCompleted)
        XCTAssertTrue(at6m.isOverflow)

        // 4m59s against a 5m target -> 4m displayed, 1m remaining, 80%.
        let at4m59s = ReadingGoalProgress.duration(currentSeconds: 299, targetSeconds: 300)
        XCTAssertEqual(at4m59s.percent, 80)
        XCTAssertFalse(at4m59s.isCompleted)
        XCTAssertFalse(at4m59s.isOverflow)
        XCTAssertEqual(at4m59s.remainingDisplaySeconds, 60)

        // 299m30s against a 300m target must clamp to 99% while incomplete.
        let nearLargeTarget = ReadingGoalProgress.duration(currentSeconds: 299 * 60 + 30, targetSeconds: 300 * 60)
        XCTAssertEqual(nearLargeTarget.percent, 99)
        XCTAssertFalse(nearLargeTarget.isCompleted)

        // Sub-minute progress sets hasProgress without prematurely reporting percent.
        let subMinute = ReadingGoalProgress.duration(currentSeconds: 45, targetSeconds: 300)
        XCTAssertTrue(subMinute.hasProgress)
        XCTAssertEqual(subMinute.percent, 0)
        XCTAssertEqual(subMinute.remainingDisplaySeconds, 300)
    }
}
