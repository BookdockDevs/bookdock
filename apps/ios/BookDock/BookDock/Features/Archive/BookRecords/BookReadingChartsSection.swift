import Charts
import SwiftUI

struct BookDailyTrendCard: View {
    let items: [BookDockServer.ReadingDailyItem]
    @Binding var selectedDate: String?

    private enum TrendMetric: String, CaseIterable, Identifiable {
        case time, progress, words

        var id: String { rawValue }
        var label: String {
            switch self {
            case .time: return bookDockText("时长")
            case .progress: return bookDockText("阅读进度")
            case .words: return bookDockText("字数")
            }
        }

        func value(in days: [BookDockServer.ReadingDailyItem]) -> Double? {
            switch self {
            case .time: return days.reduce(0) { $0 + Double($1.durationSeconds) / 60 }
            case .progress:
                let values = days.compactMap(\.progressDelta)
                return values.isEmpty ? nil : values.reduce(0, +) * 100
            case .words:
                let values = days.compactMap(\.totalWordsRead)
                return values.isEmpty ? nil : values.reduce(0, +)
            }
        }

        var icon: String {
            switch self {
            case .time: return "clock"
            case .progress: return "chart.line.uptrend.xyaxis"
            case .words: return "text.alignleft"
            }
        }

        func format(_ value: Double) -> String {
            switch self {
            case .time: return formatArchiveDuration(Int((value * 60).rounded()))
            case .progress: return (value / 100).formatted(.percent.precision(.fractionLength(0...1)))
            case .words:
                let words = Int(value.rounded())
                if words >= 10_000 {
                    return "\(formatWordCountInTenThousands(words))\(bookDockText("万字"))"
                }
                return "\(words.formatted())\(bookDockText("字"))"
            }
        }
    }

    private struct BookTrendBucket: Identifiable {
        let id: String
        let label: String
        let value: Double?
    }

    @State private var trendMetric: TrendMetric = .time
    @State private var trendChartWidth: CGFloat = 0

    var body: some View {
        let grouped = Dictionary(grouping: items, by: \.date)
        let buckets = grouped.keys.sorted().map { key in
            BookTrendBucket(
                id: key,
                label: Self.shortDateLabel(key),
                value: trendMetric.value(in: grouped[key] ?? [])
            )
        }
        let rawMax = max(1, buckets.compactMap(\.value).max() ?? 1)
        let yUpper = trendMetric == .time ? Self.niceAxisUpperMinutes(rawMax) : ceil(rawMax / 3) * 3
        let yTicks = stride(from: 0.0, through: yUpper, by: yUpper / 3).map { $0 }
        let selectedBucket = buckets.first { $0.id == selectedDate }
        let plotWidth = max(200, (trendChartWidth > 0 ? trendChartWidth : 310) - 42)
        let minSlotWidth: CGFloat = 28
        let visibleDays = max(5, Int(floor(plotWidth / minSlotWidth)))
        let isScrollable = buckets.count > visibleDays
        let axisKeys: [String] = {
            if isScrollable {
                return buckets.enumerated().compactMap { idx, item in
                    idx % 4 == 0 || idx == buckets.count - 1 ? item.id : nil
                }
            }
            return buckets.count <= 3 ? buckets.map(\.id)
                : [buckets[0].id, buckets[buckets.count / 2].id, buckets[buckets.count - 1].id]
        }()

        VStack(alignment: .leading, spacing: 10) {
            Text(bookDockText("阅读趋势"))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 4)

            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    if let bucket = selectedBucket {
                        Button {
                            withAnimation(.easeInOut(duration: 0.16)) {
                                selectedDate = nil
                            }
                        } label: {
                            HStack(spacing: 4) {
                                Text("\(bucket.label) · \(bucket.value.map(trendMetric.format) ?? "—")")
                                    .font(.caption.weight(.medium).monospacedDigit())
                                Image(systemName: "xmark.circle.fill")
                                    .font(.caption2)
                            }
                            .foregroundStyle(ArchiveTheme.chartAccent)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(ArchiveTheme.chartAccent.opacity(0.12), in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(bookDockText("取消选中"))
                    } else {
                        Text(trendMetric.label)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            let metrics = TrendMetric.allCases
                            if let idx = metrics.firstIndex(of: trendMetric) {
                                trendMetric = metrics[(idx + 1) % metrics.count]
                            } else {
                                trendMetric = .time
                            }
                            selectedDate = nil
                        }
                    } label: {
                        Image(systemName: trendMetric.icon)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .frame(width: 28, height: 28)
                            .background(Color(.tertiarySystemFill), in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("统计项"))
                    .accessibilityValue(trendMetric.label)
                }

                if buckets.contains(where: { $0.value != nil }) {
                    Chart(buckets) { item in
                        if let value = item.value {
                            BarMark(
                                x: .value("Date", item.id),
                                y: .value("Value", value),
                                width: isScrollable ? .fixed(16) : (buckets.count <= 5 ? .fixed(24) : .automatic)
                            )
                            .foregroundStyle(ArchiveTheme.chartAccent.opacity(
                                selectedDate == nil || selectedDate == item.id ? 0.85 : 0.24
                            ))
                            .cornerRadius(3.5)
                        }
                    }
                    .chartXScale(domain: buckets.map(\.id))
                    .modifier(BookScrollableChartModifier(enabled: isScrollable, visibleLength: visibleDays, initialX: buckets.last?.id ?? ""))
                    .chartOverlay { proxy in
                        GeometryReader { geometry in
                            Rectangle()
                                .fill(.clear)
                                .contentShape(Rectangle())
                                .onTapGesture { location in
                                    guard let plotFrame = proxy.plotFrame else {
                                        withAnimation(.easeInOut(duration: 0.16)) { selectedDate = nil }
                                        return
                                    }
                                    let frame = geometry[plotFrame]
                                    let xInPlot = location.x - frame.origin.x
                                    if xInPlot >= 0, xInPlot <= frame.width,
                                       let date = proxy.value(atX: xInPlot, as: String.self),
                                       let bucket = buckets.first(where: { $0.id == date }),
                                       let value = bucket.value, value > 0 {
                                        withAnimation(.easeInOut(duration: 0.16)) {
                                            selectedDate = selectedDate == date ? nil : date
                                        }
                                    } else if selectedDate != nil {
                                        withAnimation(.easeInOut(duration: 0.16)) { selectedDate = nil }
                                    }
                                }
                        }
                    }
                    .chartYScale(domain: 0...yUpper)
                    .chartXAxis {
                        AxisMarks(values: axisKeys) { value in
                            AxisValueLabel {
                                if let key = value.as(String.self), let item = buckets.first(where: { $0.id == key }) {
                                    Text(item.label).font(.caption2.monospacedDigit())
                                }
                            }
                        }
                    }
                    .chartYAxis {
                        AxisMarks(position: .trailing, values: yTicks) { value in
                            AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5, dash: [3, 3]))
                            AxisValueLabel {
                                if let amount = value.as(Double.self) {
                                    Text(trendMetric == .time ? Self.formatAxisMinutes(amount) : trendMetric.format(amount))
                                        .font(.caption2.monospacedDigit())
                                }
                            }
                        }
                    }
                    .frame(height: 124)
                } else {
                    Text(bookDockText("暂无统计数据"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, minHeight: 100)
                }
            }
            .padding(16)
            .background {
                GeometryReader { geo in
                    Color.clear
                        .onAppear { trendChartWidth = geo.size.width }
                        .onChange(of: geo.size.width) { _, width in trendChartWidth = width }
                }
            }
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .contentShape(Rectangle())
            .onTapGesture {
                if selectedDate != nil {
                    withAnimation(.easeInOut(duration: 0.16)) {
                        selectedDate = nil
                    }
                }
            }
        }
    }

    private static func shortDateLabel(_ iso: String) -> String {
        let parts = iso.split(separator: "-")
        guard parts.count == 3, let m = Int(parts[1]), let d = Int(parts[2]) else { return iso }
        return "\(m)/\(d)"
    }

    private static func niceAxisUpperMinutes(_ rawMax: Double) -> Double {
        [3, 6, 15, 30, 60, 120, 180].first { $0 >= rawMax }
            ?? ceil(rawMax / 180) * 180
    }

    private static func formatAxisMinutes(_ minutes: Double) -> String {
        let m = Int(minutes.rounded())
        if m <= 0 { return "0" }
        if m >= 60 {
            if m % 60 == 0 { return bookDockText("\(m / 60)小时") }
            return bookDockText("\(m / 60)小时\(m % 60)分")
        }
        return bookDockText("\(m)分")
    }
}

struct BookHourlyDistributionCard: View {
    let hourly: [BookDockServer.ReadingHourlyItem]
    @Binding var selectedHour: Int?

    private var fullSeries: [BookDockServer.ReadingHourlyItem] {
        let map = Dictionary(uniqueKeysWithValues: hourly.map { ($0.hour, $0) })
        return (0..<24).map { hour in
            map[hour] ?? BookDockServer.ReadingHourlyItem(hour: hour, durationSeconds: 0, days: 0)
        }
    }

    private var peakHourItem: BookDockServer.ReadingHourlyItem? {
        hourly.filter { $0.durationSeconds > 0 }.max { $0.durationSeconds < $1.durationSeconds }
    }

    var body: some View {
        let series = fullSeries
        let hasData = series.contains { $0.durationSeconds > 0 }
        let selectedItem = selectedHour.flatMap { h in series.first { $0.hour == h } }
        let rawMaxMinutes = max(1.0, Double(series.map(\.durationSeconds).max() ?? 60) / 60.0)
        let yUpper = Self.niceAxisUpperMinutes(rawMaxMinutes)
        let yTicks = stride(from: 0.0, through: yUpper, by: yUpper / 3).map { $0 }

        if hasData {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .firstTextBaseline) {
                    Text(bookDockText("阅读时段分布"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.secondary)
                    Spacer()
                    if let item = selectedItem {
                        Button {
                            withAnimation(.easeInOut(duration: 0.16)) {
                                selectedHour = nil
                            }
                        } label: {
                            HStack(spacing: 4) {
                                Text(String(format: "%02d:00 · %@", item.hour, formatArchiveDuration(item.durationSeconds)))
                                    .font(.caption.weight(.medium).monospacedDigit())
                                Image(systemName: "xmark.circle.fill")
                                    .font(.caption2)
                            }
                            .foregroundStyle(ArchiveTheme.indigoAccent)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(ArchiveTheme.indigoAccent.opacity(0.12), in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(bookDockText("取消选中"))
                    } else if let peak = peakHourItem {
                        Text(bookDockText("高峰 \(String(format: "%02d:00", peak.hour))"))
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.horizontal, 4)

                Chart(series) { item in
                    BarMark(
                        x: .value("Hour", item.hour),
                        y: .value("Minutes", Double(item.durationSeconds) / 60.0)
                    )
                    .foregroundStyle(
                        selectedHour == nil || selectedHour == item.hour
                            ? ArchiveTheme.indigoAccent.opacity(selectedHour == item.hour ? 1.0 : 0.84)
                            : ArchiveTheme.indigoAccent.opacity(0.24)
                    )
                    .cornerRadius(2.5)
                }
                .chartOverlay { proxy in
                    GeometryReader { geometry in
                        Rectangle()
                            .fill(.clear)
                            .contentShape(Rectangle())
                            .onTapGesture { location in
                                guard let plotFrame = proxy.plotFrame else {
                                    withAnimation(.easeInOut(duration: 0.16)) { selectedHour = nil }
                                    return
                                }
                                let frame = geometry[plotFrame]
                                let xInPlot = location.x - frame.origin.x
                                if xInPlot >= 0, xInPlot <= frame.width,
                                   let rawHour = proxy.value(atX: xInPlot, as: Double.self) {
                                    let hour = Int(rawHour.rounded())
                                    if (0...23).contains(hour),
                                       let tapped = series.first(where: { $0.hour == hour }),
                                       tapped.durationSeconds > 0 {
                                        withAnimation(.easeInOut(duration: 0.16)) {
                                            selectedHour = selectedHour == hour ? nil : hour
                                        }
                                        return
                                    }
                                }
                                if selectedHour != nil {
                                    withAnimation(.easeInOut(duration: 0.16)) { selectedHour = nil }
                                }
                            }
                    }
                }
                .chartXScale(domain: -0.5...23.5)
                .chartYScale(domain: 0...yUpper)
                .chartXAxis {
                    AxisMarks(values: [0, 6, 12, 18]) { value in
                        AxisValueLabel {
                            if let h = value.as(Int.self) {
                                Text("\(h)时")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .chartYAxis {
                    AxisMarks(position: .trailing, values: yTicks) { value in
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5, dash: [3, 3]))
                        AxisValueLabel {
                            if let minutes = value.as(Double.self) {
                                Text(Self.formatAxisMinutes(minutes))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .frame(height: 120)
                .padding(16)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .contentShape(Rectangle())
                .onTapGesture {
                    if selectedHour != nil {
                        withAnimation(.easeInOut(duration: 0.16)) { selectedHour = nil }
                    }
                }
            }
        }
    }

    private static func niceAxisUpperMinutes(_ rawMax: Double) -> Double {
        [3, 6, 15, 30, 60, 120, 180].first { $0 >= rawMax }
            ?? ceil(rawMax / 180) * 180
    }

    private static func formatAxisMinutes(_ minutes: Double) -> String {
        let m = Int(minutes.rounded())
        if m <= 0 { return "0" }
        if m >= 60 {
            if m % 60 == 0 { return bookDockText("\(m / 60)小时") }
            return bookDockText("\(m / 60)小时\(m % 60)分")
        }
        return bookDockText("\(m)分")
    }
}

private struct BookScrollableChartModifier: ViewModifier {
    let enabled: Bool
    let visibleLength: Int
    let initialX: String

    func body(content: Content) -> some View {
        if enabled {
            content
                .chartScrollableAxes(.horizontal)
                .chartXVisibleDomain(length: visibleLength)
                .chartScrollPosition(initialX: initialX)
        } else {
            content
        }
    }
}
