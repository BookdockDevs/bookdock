import ActivityKit
import Foundation

@MainActor
final class ReadingLiveActivityController {
    static let shared = ReadingLiveActivityController()

    private var activeActivity: Activity<ReadingTimerActivityAttributes>?

    private init() {}

    var isSupportedAndEnabled: Bool {
        ActivityAuthorizationInfo().areActivitiesEnabled
    }

    var isActive: Bool {
        activeActivity?.activityState == .active
    }

    /// Cleans up any orphaned Live Activities left behind if the app was previously terminated.
    func cleanupOrphanedActivities() {
        let existing = Activity<ReadingTimerActivityAttributes>.activities
        guard !existing.isEmpty else { return }
        for activity in existing where activity.id != activeActivity?.id {
            Task {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
        }
    }

    @discardableResult
    func startManual(
        bookTitle: String,
        bookAuthor: String?,
        bookSource: String,
        bookID: String,
        progress: Double?,
        startedAt: Date = .now
    ) -> Bool {
        guard isSupportedAndEnabled else { return false }
        endAllImmediately()

        let attributes = ReadingTimerActivityAttributes(
            bookTitle: bookTitle,
            bookAuthor: bookAuthor,
            bookSource: bookSource,
            bookID: bookID
        )
        let state = ReadingTimerActivityAttributes.ContentState(
            timerReferenceDate: startedAt,
            accumulatedSeconds: 0,
            isPaused: false,
            progress: progress
        )
        let content = ActivityContent(
            state: state,
            staleDate: Date().addingTimeInterval(4 * 3600)
        )
        do {
            activeActivity = try Activity.request(attributes: attributes, content: content, pushType: nil)
            return true
        } catch {
            activeActivity = nil
            return false
        }
    }

    func updateManual(
        accumulatedSeconds: Int,
        isPaused: Bool,
        progress: Double?
    ) {
        guard let activity = activeActivity else { return }
        let clamped = max(0, accumulatedSeconds)
        let state = ReadingTimerActivityAttributes.ContentState(
            timerReferenceDate: Date().addingTimeInterval(-TimeInterval(clamped)),
            accumulatedSeconds: clamped,
            isPaused: isPaused,
            progress: progress
        )
        let content = ActivityContent(
            state: state,
            staleDate: Date().addingTimeInterval(4 * 3600)
        )
        Task {
            await activity.update(content)
        }
    }

    func endAllImmediately() {
        let current = activeActivity
        activeActivity = nil

        let allActivities = Activity<ReadingTimerActivityAttributes>.activities
        var targets: [Activity<ReadingTimerActivityAttributes>] = allActivities
        if let current, !targets.contains(where: { $0.id == current.id }) {
            targets.append(current)
        }
        for activity in targets {
            Task {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
        }
    }
}
