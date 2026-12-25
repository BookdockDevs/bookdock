import AppIntents
import SwiftUI
import WidgetKit

// MARK: - Configurable Statistics Scope Intent

enum ReadingStatsScopeOption: String, AppEnum {
    case week
    case month
    case year
    case allTime

    static var typeDisplayRepresentation: TypeDisplayRepresentation {
        TypeDisplayRepresentation(name: LocalizedStringResource("统计范围"))
    }

    static var caseDisplayRepresentations: [ReadingStatsScopeOption: DisplayRepresentation] {
        [
            .week: DisplayRepresentation(title: LocalizedStringResource("周统计")),
            .month: DisplayRepresentation(title: LocalizedStringResource("月统计")),
            .year: DisplayRepresentation(title: LocalizedStringResource("年统计")),
            .allTime: DisplayRepresentation(title: LocalizedStringResource("总统计")),
        ]
    }

    var shortTitle: String {
        switch self {
        case .week: return widgetText("本周")
        case .month: return widgetText("本月")
        case .year: return widgetText("今年")
        case .allTime: return widgetText("累计")
        }
    }

    var deepLinkScope: String {
        switch self {
        case .week: return "week"
        case .month: return "month"
        case .year: return "year"
        case .allTime: return "all"
        }
    }
}

struct ReadingStatsWidgetIntent: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "阅读统计"
    static var description = IntentDescription("按周、月、年或累计范围快速预览您的阅读档案。")

    @Parameter(title: "统计范围", default: .week)
    var scope: ReadingStatsScopeOption
}

// MARK: - Entry & Provider

struct ReadingStatsEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
    let scope: ReadingStatsScopeOption
}

struct ReadingStatsProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> ReadingStatsEntry {
        ReadingStatsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, scope: .week)
    }

    func snapshot(for configuration: ReadingStatsWidgetIntent, in context: Context) async -> ReadingStatsEntry {
        if context.isPreview {
            return ReadingStatsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, scope: configuration.scope)
        }
        let stored = WidgetSnapshotBuilder.currentSnapshot()
        return ReadingStatsEntry(date: .now, snapshot: stored, scope: configuration.scope)
    }

    func timeline(for configuration: ReadingStatsWidgetIntent, in context: Context) async -> Timeline<ReadingStatsEntry> {
        let built = WidgetSnapshotBuilder.buildTimeline()
        let entries = built.entries.map {
            ReadingStatsEntry(date: $0.date, snapshot: $0.snapshot, scope: configuration.scope)
        }
        return Timeline(entries: entries, policy: built.policy)
    }
}

// MARK: - Widget Definition

struct ReadingStatsWidget: Widget {
    let kind = "BookDockStatsWidget"

    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: kind, intent: ReadingStatsWidgetIntent.self, provider: ReadingStatsProvider()) { entry in
            ReadingStatsWidgetView(entry: entry)
        }
        .configurationDisplayName(widgetText("阅读统计"))
        .description(widgetText("快速预览本周、本月、今年或累计的阅读时长与档案。"))
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

// MARK: - View

private struct ReadingStatsWidgetView: View {
    @Environment(\.widgetFamily) private var family
    @Environment(\.widgetRenderingMode) private var renderingMode
    let entry: ReadingStatsEntry

    private var bucket: WidgetStatsBucket? {
        guard let snapshot = entry.snapshot else { return nil }
        switch entry.scope {
        case .week: return snapshot.weekStats
        case .month: return snapshot.monthStats
        case .year: return snapshot.yearStats
        case .allTime: return snapshot.allTimeStats
        }
    }

    private var resolvedBucket: WidgetStatsBucket {
        bucket ?? .zero
    }

    private var isScopePending: Bool {
        entry.snapshot != nil && bucket == nil
    }

    var body: some View {
        Group {
            switch family {
            case .systemMedium:
                mediumView
            default:
                smallView
            }
        }
        .widgetURL(BookDockDeepLink.archiveStats(scope: entry.scope.deepLinkScope).url)
        .containerBackground(for: .widget) {
            if renderingMode == .fullColor {
                WidgetTheme.statsSurfaceBackground
            } else {
                Color.clear
            }
        }
    }

    // MARK: - Small View (Calm Editorial Archive Card)

    private var smallView: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .center) {
                Text(entry.scope.shortTitle)
                    .font(.headline.weight(.semibold))
                    .foregroundStyle(.primary)
                Spacer(minLength: 4)
                Image(systemName: "chart.line.uptrend.xyaxis")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(WidgetTheme.accent.opacity(0.75))
                    .widgetAccentable()
            }

            Spacer(minLength: 8)

            if isScopePending {
                Text(widgetText("打开书坞同步统计"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    durationLine(seconds: resolvedBucket.durationSeconds)
                    secondaryMetricLine
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }

    // MARK: - Medium View (Summary + 7-Day Rhythm / Archive Highlights)

    private var mediumView: some View {
        HStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 0) {
                Text(entry.scope.shortTitle)
                    .font(.headline.weight(.semibold))
                    .foregroundStyle(.primary)

                Spacer(minLength: 6)

                if isScopePending {
                    Text(widgetText("打开书坞同步统计"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else {
                    VStack(alignment: .leading, spacing: 6) {
                        durationLine(seconds: resolvedBucket.durationSeconds)
                        secondaryMetricLine
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Rectangle()
                .fill(Color.primary.opacity(0.08))
                .frame(width: 0.5)
                .padding(.vertical, 6)

            rightDetailColumn
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func durationLine(seconds: Int) -> some View {
        let pair = WidgetFormatters.durationPair(seconds)
        return HStack(alignment: .firstTextBaseline, spacing: 2) {
            Text(widgetText("阅读"))
                .font(.caption)
                .foregroundStyle(.secondary)
            if pair.hours > 0 {
                Text("\(pair.hours)")
                    .font(.system(size: 20, weight: .semibold, design: .rounded).monospacedDigit())
                    .foregroundStyle(.primary)
                Text(widgetText("时"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Text("\(pair.minutes)")
                .font(.system(size: 20, weight: .semibold, design: .rounded).monospacedDigit())
                .foregroundStyle(.primary)
            Text(widgetText("分"))
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .lineLimit(1)
        .minimumScaleFactor(0.75)
    }

    @ViewBuilder
    private var secondaryMetricLine: some View {
        if let finished = resolvedBucket.finishedBooks {
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(widgetText("读完"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text("\(finished)")
                    .font(.system(size: 18, weight: .semibold, design: .rounded).monospacedDigit())
                    .foregroundStyle(.primary)
                Text(widgetText("本"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        } else {
            let days = resolvedBucket.readingDays ?? 0
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(widgetText("阅读"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text("\(days)")
                    .font(.system(size: 18, weight: .semibold, design: .rounded).monospacedDigit())
                    .foregroundStyle(.primary)
                Text(widgetText("天"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    @ViewBuilder
    private var rightDetailColumn: some View {
        if entry.scope == .week {
            weeklyBarsView
        } else {
            archiveHighlightsView
        }
    }

    private var weeklyBarsView: some View {
        let bars = paddedWeekBars()
        let maxSeconds = max(bars.map(\.durationSeconds).max() ?? 0, 1)
        let weekdayLabels = [
            widgetText("一"), widgetText("二"), widgetText("三"),
            widgetText("四"), widgetText("五"), widgetText("六"), widgetText("日"),
        ]

        return VStack(alignment: .leading, spacing: 6) {
            Text(widgetText("本周节律"))
                .font(.caption2.weight(.medium))
                .foregroundStyle(.secondary)

            HStack(alignment: .bottom, spacing: 5) {
                ForEach(Array(bars.enumerated()), id: \.offset) { index, bar in
                    let ratio = CGFloat(bar.durationSeconds) / CGFloat(maxSeconds)
                    VStack(spacing: 4) {
                        Spacer(minLength: 0)
                        RoundedRectangle(cornerRadius: 2.5, style: .continuous)
                            .fill(bar.durationSeconds > 0 ? WidgetTheme.accent : WidgetTheme.accent.opacity(0.16))
                            .frame(height: max(4, 52 * ratio))
                            .widgetAccentable(bar.durationSeconds > 0)
                        Text(weekdayLabels[index % 7])
                            .font(.system(size: 9))
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity)
                }
            }
            .frame(maxHeight: .infinity)
        }
    }

    private func paddedWeekBars() -> [WidgetDailyBar] {
        let raw = entry.snapshot?.recentDaily ?? []
        if raw.count >= 7 {
            return Array(raw.prefix(7))
        }
        var padded = raw
        while padded.count < 7 {
            padded.append(WidgetDailyBar(date: "pad-\(padded.count)", durationSeconds: 0))
        }
        return padded
    }

    private var archiveHighlightsView: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let days = resolvedBucket.readingDays {
                highlightItem(
                    label: widgetText("阅读天数"),
                    value: String(format: widgetText("%lld 天"), days)
                )
            }
            if let words = resolvedBucket.totalWordsRead, words > 0 {
                highlightItem(
                    label: widgetText("已读字数"),
                    value: WidgetFormatters.wordCount(words)
                )
            } else if let books = resolvedBucket.totalBooks {
                highlightItem(
                    label: widgetText("读过书籍"),
                    value: String(format: widgetText("%lld 本"), books)
                )
            }
            if let streak = resolvedBucket.longestStreak, streak > 0 {
                highlightItem(
                    label: widgetText("最长连续"),
                    value: String(format: widgetText("%lld 天"), streak)
                )
            }
            Spacer(minLength: 0)
        }
    }

    private func highlightItem(label: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .lineLimit(1)
                .minimumScaleFactor(0.85)
        }
    }
}

#if DEBUG
#Preview("阅读统计 · 本周小号", as: .systemSmall) {
    ReadingStatsWidget()
} timeline: {
    ReadingStatsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, scope: .week)
}

#Preview("阅读统计 · 本周中号（7日柱状图）", as: .systemMedium) {
    ReadingStatsWidget()
} timeline: {
    ReadingStatsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, scope: .week)
}

#Preview("阅读统计 · 本月小号", as: .systemSmall) {
    ReadingStatsWidget()
} timeline: {
    ReadingStatsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, scope: .month)
}

#Preview("阅读统计 · 累计中号", as: .systemMedium) {
    ReadingStatsWidget()
} timeline: {
    ReadingStatsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, scope: .allTime)
}
#endif
