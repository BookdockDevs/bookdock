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

    static func timeRange(for session: ReaderTime) -> String? {
        guard let start = session.fragments?.first?.startedAt ?? session.startedAt,
              let end = session.fragments?.last?.endedAt ?? session.endedAt,
              start > 0, end > start else { return nil }

        let zone = session.timezone.flatMap(TimeZone.init(identifier:)) ?? .current
        let formatter = DateIntervalFormatter()
        formatter.timeZone = zone
        formatter.timeStyle = .short
        formatter.dateStyle = ReaderTime.dateString(start, in: zone) == ReaderTime.dateString(end, in: zone)
            ? .none : .short
        return formatter.string(
            from: Date(timeIntervalSince1970: Double(start) / 1000),
            to: Date(timeIntervalSince1970: Double(end) / 1000)
        )
    }

    static func summaryText(for session: ReaderTime) -> String {
        timeRange(for: session) ?? sourceLabel(for: session.source)
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            HStack(alignment: .center, spacing: 5) {
                Text(timeRange ?? sourceLabel)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(timeRange == nil ? .secondary : .primary)

                if timeRange != nil, session.source == "auto" {
                    Image(systemName: "timer")
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                        .accessibilityLabel(bookDockText("自动计时"))
                } else if timeRange != nil, session.source == "retroactive" {
                    Text(sourceLabel)
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Text(formatArchiveDuration(session.durationSeconds))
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
