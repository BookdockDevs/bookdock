import ActivityKit
import AppIntents
import Foundation

nonisolated struct ReadingTimerActivityAttributes: ActivityAttributes {
    public struct ContentState: Codable, Hashable, Sendable {
        /// Effective start reference for system-driven live timer rendering (`Date.now - accumulatedSeconds`).
        var timerReferenceDate: Date
        /// Accumulated elapsed seconds at the moment `isPaused` changed or state was published.
        var accumulatedSeconds: Int
        var isPaused: Bool
        var progress: Double?
    }

    let bookTitle: String
    let bookAuthor: String?
    let bookSource: String
    let bookID: String
}

nonisolated enum ReadingLiveActivityNotification {
    static let togglePause = Notification.Name("BookDock.LiveActivity.TogglePause")
    static let stopTimer = Notification.Name("BookDock.LiveActivity.StopTimer")
}

/// Executes inside the main app process without foregrounding it, toggling manual timer pause/resume.
struct ToggleReadingTimerLiveActivityIntent: LiveActivityIntent {
    static var title: LocalizedStringResource = "暂停或继续阅读计时"
    static var description = IntentDescription("在灵动岛或锁屏实时活动中暂停或继续当前阅读计时。")
    static var openAppWhenRun: Bool = false

    func perform() async throws -> some IntentResult {
        await MainActor.run {
            NotificationCenter.default.post(name: ReadingLiveActivityNotification.togglePause, object: nil)
        }
        return .result()
    }
}
