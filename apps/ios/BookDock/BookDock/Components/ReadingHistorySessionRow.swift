import SwiftUI

struct ReadingHistorySessionRow: View {
    let session: ReaderTime

    private var sourceLabel: String {
        Self.sourceLabel(for: session.source)
    }

    private var timeRange: String? {
        Self.timeRange(for: session)
    }

    static func sourceLabel(for source: String?) -> String {
        switch source {
        case "auto": return bookDockText("自动计时")
        case "manual": return bookDockText("手动记录")
        case "retroactive": return bookDockText("补录时长")
        default: return bookDockText("阅读记录")
        }
    }

    static func sourceBadge(for source: String?) -> String? {
        switch source {
        case "manual": return bookDockText("手动")
        case "retroactive": return bookDockText("补录时长")
        default: return nil
        }
    }

    static func timeRange(for session: ReaderTime) -> String? {
        guard let start = session.fragments?.first?.startedAt ?? session.startedAt,
              let end = session.fragments?.last?.endedAt ?? session.endedAt,
              start > 0, end > start else { return nil }

        let zone = session.timezone.flatMap(TimeZone.init(identifier:)) ?? .current
        let startDate = Date(timeIntervalSince1970: Double(start) / 1000)
        let endDate = Date(timeIntervalSince1970: Double(end) / 1000)
        let sameDay = ReaderTime.dateString(start, in: zone) == ReaderTime.dateString(end, in: zone)

        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = sameDay ? "HH:mm" : "M/d HH:mm"

        return "\(formatter.string(from: startDate)) – \(formatter.string(from: endDate))"
    }

    static func formatDuration(_ seconds: Int) -> String {
        if seconds > 0, seconds < 60 {
            return bookDockText("\(seconds)秒")
        }
        return formatArchiveDuration(seconds)
    }

    private var progressRangeText: String? {
        Self.progressRangeText(for: session)
    }

    static func progressRangeText(for session: ReaderTime) -> String? {
        guard let start = session.startFraction, let end = session.endFraction,
              start.isFinite, end.isFinite else { return nil }
        let startText = formatFraction(start)
        let endText = formatFraction(end)
        if startText == endText {
            return startText
        }
        return "\(startText) → \(endText)"
    }

    private static func formatFraction(_ fraction: Double) -> String {
        let pct = min(100, max(0, fraction * 100))
        let rounded = (pct * 10).rounded() / 10
        if rounded == rounded.rounded() {
            return "\(Int(rounded))%"
        }
        return String(format: "%.1f%%", rounded)
    }

    static func summaryText(for session: ReaderTime) -> String {
        timeRange(for: session) ?? sourceLabel(for: session.source)
    }

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                HStack(alignment: .center, spacing: 5) {
                    Text(timeRange ?? sourceLabel)
                        .font(.subheadline.monospacedDigit())
                        .foregroundStyle(timeRange == nil ? .secondary : .primary)

                    if timeRange != nil, let badge = Self.sourceBadge(for: session.source) {
                        Text(badge)
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }
                }

                if let progressRangeText {
                    Text(progressRangeText)
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.tertiary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Text(Self.formatDuration(session.durationSeconds))
                .font(.subheadline.weight(.medium).monospacedDigit())
                .foregroundStyle(.primary)
        }
        .padding(.vertical, 3)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

struct ReadingHistoryDayHeader: View {
    let date: String
    let duration: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(date)
                .foregroundStyle(.secondary)
            Spacer(minLength: 0)
            Text(duration)
                .foregroundStyle(.secondary)
        }
        .font(.caption.weight(.semibold).monospacedDigit())
        .textCase(nil)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }
}
