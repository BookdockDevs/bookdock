import AppIntents
import SwiftUI
import WidgetKit

// MARK: - Configurable Goal Focus Intent

enum ReadingGoalFocusOption: String, AppEnum {
    case auto
    case daily
    case weekly
    case yearly

    static var typeDisplayRepresentation: TypeDisplayRepresentation {
        TypeDisplayRepresentation(name: LocalizedStringResource("目标展示"))
    }

    static var caseDisplayRepresentations: [ReadingGoalFocusOption: DisplayRepresentation] {
        [
            .auto: DisplayRepresentation(title: LocalizedStringResource("自动优先")),
            .daily: DisplayRepresentation(title: LocalizedStringResource("每日目标")),
            .weekly: DisplayRepresentation(title: LocalizedStringResource("每周目标")),
            .yearly: DisplayRepresentation(title: LocalizedStringResource("年度目标")),
        ]
    }
}

struct ReadingGoalWidgetIntent: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "阅读目标"
    static var description = IntentDescription("查看每日、每周或年度阅读目标进展。")

    @Parameter(title: "展示目标", default: .auto)
    var focus: ReadingGoalFocusOption
}

// MARK: - Entry & Provider

struct ReadingGoalsEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
    let focus: ReadingGoalFocusOption
}

struct ReadingGoalsProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> ReadingGoalsEntry {
        ReadingGoalsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, focus: .auto)
    }

    func snapshot(for configuration: ReadingGoalWidgetIntent, in context: Context) async -> ReadingGoalsEntry {
        if context.isPreview {
            return ReadingGoalsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, focus: configuration.focus)
        }
        let stored = WidgetSnapshotBuilder.currentSnapshot()
        return ReadingGoalsEntry(date: .now, snapshot: stored, focus: configuration.focus)
    }

    func timeline(for configuration: ReadingGoalWidgetIntent, in context: Context) async -> Timeline<ReadingGoalsEntry> {
        let built = WidgetSnapshotBuilder.buildTimeline()
        let entries = built.entries.map {
            ReadingGoalsEntry(date: $0.date, snapshot: $0.snapshot, focus: configuration.focus)
        }
        return Timeline(entries: entries, policy: built.policy)
    }
}

// MARK: - Widget Definition

struct ReadingGoalsWidget: Widget {
    let kind = "BookDockGoalsWidget"

    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: kind, intent: ReadingGoalWidgetIntent.self, provider: ReadingGoalsProvider()) { entry in
            ReadingGoalsWidgetView(entry: entry)
        }
        .configurationDisplayName(widgetText("阅读目标"))
        .description(widgetText("通过弧形进度表追踪每日、每周与年度阅读目标。"))
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

// MARK: - Resolved Goal Metric

private struct WidgetGoalMetric: Identifiable {
    enum Kind: String { case daily, weekly, yearly }

    let kind: Kind
    let label: String
    let heroTitle: String
    let heroValue: String
    let heroUnit: String
    let targetText: String
    let statusText: String
    let ratio: Double
    let hasProgress: Bool
    let isCompleted: Bool

    var id: String { kind.rawValue }
    var clampedRatio: Double { min(max(ratio, 0), 1) }
    var percent: Int { min(999, Int((ratio * 100).rounded())) }
    var isOverflow: Bool { percent > 100 }
    var overflowTargetFraction: CGFloat {
        isOverflow ? min(0.86, max(0.16, CGFloat(1.0 / ratio))) : 1
    }

    private static func roundedRemainingSeconds(_ remaining: Int) -> Int {
        remaining > 0 ? Int(ceil(Double(remaining) / 60.0)) * 60 : 0
    }

    static func activeMetrics(from snapshot: WidgetGoalSnapshot) -> [WidgetGoalMetric] {
        var result: [WidgetGoalMetric] = []

        if let target = snapshot.goals.dailySeconds {
            let hero = WidgetFormatters.compactHero(snapshot.todaySeconds)
            let remaining = roundedRemainingSeconds(max(0, target - snapshot.todaySeconds))
            let ratio = Double(snapshot.todaySeconds) / Double(target)
            let percent = min(999, Int((ratio * 100).rounded()))
            let hasProgress = snapshot.todaySeconds > 0
            let completed = snapshot.todaySeconds >= target
            let targetText = WidgetFormatters.durationShort(target)
            let statusText: String = if !hasProgress {
                String(format: widgetText("目标 %@"), targetText)
            } else if percent > 100 {
                "\(widgetText("已达标")) · \(percent)%"
            } else if completed {
                widgetText("已达标")
            } else {
                String(format: widgetText("还差 %@"), WidgetFormatters.durationShort(remaining))
            }
            result.append(WidgetGoalMetric(
                kind: .daily,
                label: widgetText("今日"),
                heroTitle: widgetText("今日阅读"),
                heroValue: hero.value,
                heroUnit: hero.unit,
                targetText: targetText,
                statusText: statusText,
                ratio: ratio,
                hasProgress: hasProgress,
                isCompleted: completed
            ))
        }

        if let target = snapshot.goals.weeklySeconds {
            let hero = WidgetFormatters.compactHero(snapshot.weekSeconds)
            let remaining = roundedRemainingSeconds(max(0, target - snapshot.weekSeconds))
            let ratio = Double(snapshot.weekSeconds) / Double(target)
            let percent = min(999, Int((ratio * 100).rounded()))
            let hasProgress = snapshot.weekSeconds > 0
            let completed = snapshot.weekSeconds >= target
            let targetText = WidgetFormatters.durationShort(target)
            let statusText: String = if !hasProgress {
                String(format: widgetText("目标 %@"), targetText)
            } else if percent > 100 {
                "\(widgetText("已达标")) · \(percent)%"
            } else if completed {
                widgetText("已达标")
            } else {
                String(format: widgetText("还差 %@"), WidgetFormatters.durationShort(remaining))
            }
            result.append(WidgetGoalMetric(
                kind: .weekly,
                label: widgetText("本周"),
                heroTitle: widgetText("本周阅读"),
                heroValue: hero.value,
                heroUnit: hero.unit,
                targetText: targetText,
                statusText: statusText,
                ratio: ratio,
                hasProgress: hasProgress,
                isCompleted: completed
            ))
        }

        if let target = snapshot.goals.activeYearlyBooks {
            let finished = snapshot.yearlyFinishedBooks ?? 0
            let remaining = max(0, target - finished)
            let ratio = Double(finished) / Double(target)
            let percent = min(999, Int((ratio * 100).rounded()))
            let hasProgress = finished > 0
            let completed = finished >= target
            let targetText = String(format: widgetText("%lld本"), target)
            let statusText: String = if !hasProgress {
                String(format: widgetText("目标 %@"), targetText)
            } else if percent > 100 {
                "\(widgetText("已达成")) · \(percent)%"
            } else if completed {
                widgetText("已达成")
            } else {
                String(format: widgetText("还差 %lld 本"), remaining)
            }
            result.append(WidgetGoalMetric(
                kind: .yearly,
                label: widgetText("年度"),
                heroTitle: widgetText("年度完读"),
                heroValue: "\(finished)",
                heroUnit: widgetText("本"),
                targetText: targetText,
                statusText: statusText,
                ratio: ratio,
                hasProgress: hasProgress,
                isCompleted: completed
            ))
        }

        return result
    }
}

private struct WidgetArcTerminalDot: Shape {
    let inset: CGFloat
    let isLeading: Bool

    func path(in rect: CGRect) -> Path {
        let radius = max(0, min(rect.width / 2 - inset, rect.height - inset))
        let center = CGPoint(x: rect.midX, y: rect.maxY - inset)
        let x = isLeading ? center.x - radius : center.x + radius
        let dotRect = CGRect(x: x - inset, y: center.y - inset, width: inset * 2, height: inset * 2)
        return Path(ellipseIn: dotRect)
    }
}

// MARK: - View

private struct ReadingGoalsWidgetView: View {
    @Environment(\.widgetFamily) private var family
    @Environment(\.widgetRenderingMode) private var renderingMode
    let entry: ReadingGoalsEntry

    private var goalSnapshot: WidgetGoalSnapshot {
        entry.snapshot?.goals ?? WidgetGoalSnapshot(
            todaySeconds: 0,
            weekSeconds: 0,
            yearlyFinishedBooks: nil,
            currentStreak: 0,
            goals: WidgetGoalsConfig(dailyMinutes: nil, weeklyMinutes: nil, yearlyBooks: nil)
        )
    }

    private var metrics: [WidgetGoalMetric] {
        WidgetGoalMetric.activeMetrics(from: goalSnapshot)
    }

    private var primaryMetric: WidgetGoalMetric? {
        switch entry.focus {
        case .auto:
            return metrics.first
        case .daily:
            return metrics.first(where: { $0.kind == .daily }) ?? metrics.first
        case .weekly:
            return metrics.first(where: { $0.kind == .weekly }) ?? metrics.first
        case .yearly:
            return metrics.first(where: { $0.kind == .yearly }) ?? metrics.first
        }
    }

    private var secondaryMetrics: [WidgetGoalMetric] {
        guard let primary = primaryMetric else { return [] }
        return metrics.filter { $0.id != primary.id }
    }

    private var destinationURL: URL {
        metrics.isEmpty ? BookDockDeepLink.archiveGoals.url : BookDockDeepLink.archive.url
    }

    var body: some View {
        Group {
            if let primary = primaryMetric {
                switch family {
                case .systemMedium:
                    mediumView(primary: primary, secondary: secondaryMetrics)
                default:
                    smallView(metric: primary)
                }
            } else {
                unconfiguredView
            }
        }
        .widgetURL(destinationURL)
        .containerBackground(for: .widget) {
            if renderingMode == .fullColor {
                WidgetTheme.surfaceBackground
            } else {
                Color.clear
            }
        }
    }

    // MARK: - Small Arc Gauge

    private func smallView(metric: WidgetGoalMetric) -> some View {
        VStack(spacing: 6) {
            HStack {
                Text(metric.heroTitle)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Spacer(minLength: 4)
                if goalSnapshot.currentStreak > 0 {
                    streakBadge(days: goalSnapshot.currentStreak)
                }
            }

            Spacer(minLength: 0)

            arcGauge(metric: metric, width: 124, height: 68, strokeWidth: 7, valueFontSize: 28)

            goalStatusLabel(metric)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - Medium Arc Gauge + Secondary Metrics

    private func mediumView(primary: WidgetGoalMetric, secondary: [WidgetGoalMetric]) -> some View {
        HStack(spacing: 16) {
            VStack(spacing: 6) {
                Text(primary.heroTitle)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)

                arcGauge(primary: primary)

                goalStatusLabel(primary)
            }
            .frame(maxWidth: .infinity)

            Rectangle()
                .fill(Color.primary.opacity(0.08))
                .frame(width: 0.5)
                .padding(.vertical, 6)

            VStack(alignment: .leading, spacing: 10) {
                if !secondary.isEmpty {
                    ForEach(secondary) { item in
                        secondaryRow(item)
                    }
                } else {
                    // Single active goal: balance the right pane with week summary & streak.
                    VStack(alignment: .leading, spacing: 3) {
                        Text(widgetText("本周累计"))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(WidgetFormatters.durationShort(goalSnapshot.weekSeconds))
                            .font(.subheadline.weight(.semibold).monospacedDigit())
                            .lineLimit(1)
                    }
                }

                Spacer(minLength: 0)

                HStack(spacing: 5) {
                    Image(systemName: "flame.fill")
                        .font(.caption2)
                        .foregroundStyle(WidgetTheme.amber)
                        .widgetAccentable()
                    Text(
                        goalSnapshot.currentStreak > 0
                            ? String(format: widgetText("连续阅读 %lld 天"), goalSnapshot.currentStreak)
                            : widgetText("今日尚未开始")
                    )
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func goalStatusLabel(_ metric: WidgetGoalMetric) -> some View {
        HStack(spacing: 3) {
            if metric.isCompleted {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(WidgetTheme.accent)
            }
            Text(metric.statusText)
                .font(.caption2.weight(metric.isCompleted ? .semibold : .regular).monospacedDigit())
                .foregroundStyle(metric.isCompleted ? WidgetTheme.accent : .secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.85)
        }
        .widgetAccentable(metric.isCompleted)
    }

    private func arcGauge(primary: WidgetGoalMetric) -> some View {
        arcGauge(metric: primary, width: 128, height: 70, strokeWidth: 7, valueFontSize: 28)
    }

    private func arcGauge(
        metric: WidgetGoalMetric,
        width: CGFloat,
        height: CGFloat,
        strokeWidth: CGFloat,
        valueFontSize: CGFloat
    ) -> some View {
        let inset = strokeWidth / 2
        let visibleTrim = max(0.015, metric.clampedRatio)
        let gapFraction: CGFloat = 0.024
        let targetFraction = metric.overflowTargetFraction
        let baseEnd = max(0.02, targetFraction - gapFraction / 2)
        let overStart = min(0.98, targetFraction + gapFraction / 2)

        return ZStack(alignment: .bottom) {
            if metric.isOverflow {
                ZStack {
                    WidgetArcTerminalDot(inset: inset, isLeading: true)
                        .fill(WidgetTheme.accent)
                    WidgetArcGaugeShape(inset: inset)
                        .trim(from: 0, to: baseEnd)
                        .stroke(
                            WidgetTheme.accent,
                            style: StrokeStyle(lineWidth: strokeWidth, lineCap: .butt)
                        )
                }
                .compositingGroup()
                .opacity(0.42)
                .widgetAccentable()

                ZStack {
                    WidgetArcGaugeShape(inset: inset)
                        .trim(from: overStart, to: 1)
                        .stroke(
                            WidgetTheme.accent,
                            style: StrokeStyle(lineWidth: strokeWidth, lineCap: .butt)
                        )
                    WidgetArcTerminalDot(inset: inset, isLeading: false)
                        .fill(WidgetTheme.accent)
                }
                .widgetAccentable()
            } else {
                WidgetArcGaugeShape(inset: inset)
                    .stroke(
                        WidgetTheme.accent.opacity(0.15),
                        style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round)
                    )

                WidgetArcGaugeShape(inset: inset)
                    .trim(from: 0, to: visibleTrim)
                    .stroke(
                        WidgetTheme.accent,
                        style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round)
                    )
                    .widgetAccentable()
            }

            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text(metric.heroValue)
                    .font(.system(size: valueFontSize, weight: .semibold, design: .rounded).monospacedDigit())
                    .foregroundStyle(.primary)
                Text(metric.heroUnit)
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            .lineLimit(1)
            .minimumScaleFactor(0.75)
            .padding(.bottom, 2)
        }
        .frame(width: width, height: height)
    }

    private func secondaryRow(_ item: WidgetGoalMetric) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline) {
                Text(item.label)
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                Spacer(minLength: 4)
                Text("\(item.heroValue)\(item.heroUnit) / \(item.targetText)")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(item.isCompleted ? WidgetTheme.accent : .primary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }

            GeometryReader { proxy in
                if item.isOverflow {
                    let gap: CGFloat = 2
                    let available = max(0, proxy.size.width - gap)
                    let baseWidth = max(4, available * item.overflowTargetFraction)
                    HStack(spacing: gap) {
                        Rectangle()
                            .fill(WidgetTheme.accent.opacity(0.42))
                            .frame(width: baseWidth)
                        Rectangle()
                            .fill(WidgetTheme.accent)
                            .frame(maxWidth: .infinity)
                    }
                    .clipShape(Capsule())
                    .widgetAccentable()
                } else {
                    ZStack(alignment: .leading) {
                        Capsule()
                            .fill(WidgetTheme.accent.opacity(0.15))
                        Capsule()
                            .fill(WidgetTheme.accent)
                            .frame(width: max(4, proxy.size.width * item.clampedRatio))
                            .widgetAccentable()
                    }
                }
            }
            .frame(height: 4)
        }
    }

    private func streakBadge(days: Int) -> some View {
        HStack(spacing: 2) {
            Image(systemName: "flame.fill")
                .font(.system(size: 9))
                .foregroundStyle(WidgetTheme.amber)
            Text("\(days)")
                .font(.caption2.weight(.semibold).monospacedDigit())
                .foregroundStyle(.secondary)
        }
    }

    // MARK: - Unconfigured Goals (Calm Stats + Light Prompt)

    private var unconfiguredView: some View {
        let hero = WidgetFormatters.compactHero(goalSnapshot.todaySeconds)
        return VStack(spacing: 6) {
            HStack {
                Text(widgetText("今日阅读"))
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                Spacer(minLength: 4)
                if goalSnapshot.currentStreak > 0 {
                    streakBadge(days: goalSnapshot.currentStreak)
                }
            }

            Spacer(minLength: 0)

            ZStack(alignment: .bottom) {
                WidgetArcGaugeShape(inset: 3.5)
                    .stroke(
                        WidgetTheme.accent.opacity(0.16),
                        style: StrokeStyle(lineWidth: 6, lineCap: .round)
                    )
                HStack(alignment: .firstTextBaseline, spacing: 2) {
                    Text(hero.value)
                        .font(.system(size: 28, weight: .semibold, design: .rounded).monospacedDigit())
                    Text(hero.unit)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.secondary)
                }
                .padding(.bottom, 2)
            }
            .frame(width: 120, height: 64)

            Text(widgetText("轻点设置阅读目标"))
                .font(.caption2)
                .foregroundStyle(WidgetTheme.accent)
                .lineLimit(1)
                .widgetAccentable()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

#if DEBUG
#Preview("阅读目标 · 小号", as: .systemSmall) {
    ReadingGoalsWidget()
} timeline: {
    ReadingGoalsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, focus: .auto)
}

#Preview("阅读目标 · 中号（三目标）", as: .systemMedium) {
    ReadingGoalsWidget()
} timeline: {
    ReadingGoalsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample, focus: .auto)
}

#Preview("阅读目标 · 已达标", as: .systemSmall) {
    ReadingGoalsWidget()
} timeline: {
    ReadingGoalsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sampleCompleted, focus: .daily)
}

#Preview("阅读目标 · 未开启目标", as: .systemSmall) {
    ReadingGoalsWidget()
} timeline: {
    ReadingGoalsEntry(date: .now, snapshot: WidgetSnapshotBuilder.sampleNoGoals, focus: .auto)
}
#endif
