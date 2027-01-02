import Foundation

@MainActor
enum ReadingTimerFocus {
    private struct Owner {
        let id: UUID
        let manual: Bool
        let pause: () -> Void
    }

    private static var owner: Owner?

    static func acquire(_ id: UUID, manual: Bool, pause: @escaping () -> Void) -> Bool {
        if let current = owner, current.id != id {
            guard !current.manual else { return false }
            current.pause()
        }
        owner = Owner(id: id, manual: manual, pause: pause)
        return true
    }

    static func release(_ id: UUID) {
        if owner?.id == id { owner = nil }
    }
}

struct ManualReadingDraft: Codable {
    static let graceKey = "manualTimerGraceMinutes"
    static let choices = [1, 5, 10, 30]
    static var graceMinutes: Int {
        let value = UserDefaults.standard.integer(forKey: graceKey)
        return choices.contains(value) ? value : 5
    }

    // Only the live process owns a running clock. After a crash use the last measured checkpoint.
    static let processID = UUID()
    let owner: UUID?
    let deadline: Int?
    let elapsed: TimeInterval
    let startAnchor: ReaderAnchor?
    let time: ReaderTime

    var expiresAt: Int? { owner == Self.processID ? nil : deadline }
    var paused: Bool { deadline == nil }
    func shouldSettle(revision: String, now: Int) -> Bool {
        time.revisionId != revision || (expiresAt.map { $0 <= now } ?? false)
    }
}

struct ReadingTimeFragment: Codable, Equatable {
    let startedAt: Int
    let endedAt: Int
}

struct AutomaticReadingDraft: Codable {
    static let grace = 300_000
    let revisionId: String
    var expiresAt: Int
    var time: ReaderTime

    var settled: ReaderTime? { time.durationSeconds >= 60 ? time : nil }
}

struct AutomaticReadingTimer {
    enum Activity: String {
        case initial, continuous, jump, passive, sync
    }

    static let idle = 120.0
    var draft: AutomaticReadingDraft?
    private var startedAt: Int?
    private var startedUptime: TimeInterval = 0
    private var activityUptime: TimeInterval = 0
    private var coverageAnchor: Double?

    static var now: Int { Int(Date().timeIntervalSince1970 * 1000) }

    var isRunning: Bool { startedAt != nil }

    mutating func observe(_ anchor: ReaderAnchor, activity: Activity, revision: String, now: Int, uptime: TimeInterval) {
        guard let fraction = anchor.fraction else { return }
        if activity == .passive || activity == .sync {
            if coverageAnchor != fraction { coverageAnchor = nil }
            return
        }
        if startedAt == nil {
            if draft == nil {
                let zone = TimeZone.current
                let date = ReaderTime.dateString(now, in: zone)
                draft = AutomaticReadingDraft(revisionId: revision, expiresAt: now + AutomaticReadingDraft.grace,
                    time: ReaderTime(id: UUID().uuidString, startedAt: now, endedAt: now, durationSeconds: 0, date: date,
                        timezone: zone.identifier, source: "auto", revisionId: revision, fragments: [], coverage: [],
                        startCfi: anchor.cfi, endCfi: anchor.cfi, startFraction: fraction, endFraction: fraction))
            }
            startedAt = max(now, draft?.time.endedAt ?? now)
            startedUptime = uptime
        } else if activity == .continuous, let previous = coverageAnchor, previous != fraction {
            let range = [min(previous, fraction), max(previous, fraction)]
            var merged: [[Double]] = []
            for range in ((draft?.time.coverage ?? []) + [range]).sorted(by: { $0[0] < $1[0] }) {
                if let last = merged.last, last[1] >= range[0] {
                    merged[merged.count - 1][1] = max(last[1], range[1])
                } else { merged.append(range) }
            }
            draft?.time.coverage = merged
        }
        coverageAnchor = fraction
        activityUptime = uptime
        draft?.time.endCfi = anchor.cfi
        draft?.time.endFraction = fraction
    }

    func snapshot(uptime: TimeInterval) -> AutomaticReadingDraft? {
        guard var value = draft, let startedAt else { return draft }
        let elapsed = min(uptime, activityUptime + Self.idle) - startedUptime
        let previous = (value.time.fragments ?? []).reduce(0) { $0 + $1.endedAt - $1.startedAt }
        let end = startedAt + max(0, min(86_400_000 - previous, Int(elapsed * 1000)))
        if end > startedAt {
            value.time.fragments?.append(ReadingTimeFragment(startedAt: startedAt, endedAt: end))
            value.time.endedAt = end
        }
        let milliseconds = previous + end - startedAt
        value.time.durationSeconds = milliseconds / 1000
        value.expiresAt = end + AutomaticReadingDraft.grace
        return value
    }

    mutating func pause(uptime: TimeInterval) {
        draft = snapshot(uptime: uptime)
        startedAt = nil
        coverageAnchor = nil
    }

    mutating func pauseIfIdle(uptime: TimeInterval) {
        if isRunning, uptime - activityUptime >= Self.idle { pause(uptime: uptime) }
    }
}
