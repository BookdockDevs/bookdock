import Charts
import SwiftUI

struct ArchiveStatsDetailView: View {
    @Bindable var model: AppModel
    var isPreview = false
    var previewSnapshot: ArchiveStatsSnapshot? = nil
    var initialPeriod: Period = .week

    enum Period: String, CaseIterable, Identifiable {
        case week, month, year, all
        var id: String { rawValue }
        var label: String {
            switch self {
            case .week: return bookDockText("周")
            case .month: return bookDockText("月")
            case .year: return bookDockText("年")
            case .all: return bookDockText("全部")
            }
        }
        func totalLabel(offset: Int) -> String {
            switch self {
            case .week: return offset == 0 ? bookDockText("本周总计") : bookDockText("该周总计")
            case .month: return offset == 0 ? bookDockText("本月总计") : bookDockText("该月总计")
            case .year: return offset == 0 ? bookDockText("年度总计") : bookDockText("该年总计")
            case .all: return bookDockText("累计总计")
            }
        }
        var currentLabel: String {
            switch self {
            case .week: return bookDockText("本周")
            case .month: return bookDockText("本月")
            case .year: return bookDockText("今年")
            case .all: return bookDockText("全部")
            }
        }
    }

    enum TaxonomyMode: String, CaseIterable, Identifiable {
        case category, tag
        var id: String { rawValue }
        var label: String {
            self == .category ? bookDockText("分类") : bookDockText("标签")
        }
    }

    struct TrendBucket: Identifiable, Hashable {
        let key: String
        let label: String
        let detailLabel: String
        let seconds: Int
        var id: String { key }
        var minutes: Double { Double(seconds) / 60.0 }
    }

    struct HeatmapDay: Identifiable, Hashable {
        let dateString: String
        let seconds: Int
        let isFuture: Bool
        var id: String { dateString }
    }

    enum TaxonomyChartStyle: String {
        case donut, bar
    }

    @State private var period: Period
    @State private var periodOffset: Int = 0
    @State private var taxonomyMode: TaxonomyMode = .category
    @State private var taxonomyChartStyle: TaxonomyChartStyle = .donut
    @State private var selectedTaxonomyID: String?
    @State private var snapshot: ArchiveStatsSnapshot?
    @State private var loadedScopeKey: String?
    @State private var daySnapshot: ArchiveStatsSnapshot?
    @State private var loadedDayKey: String?
    @State private var cachedYearlyDaily: [BookDockServer.ReadingDailyItem] = []
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var selectedTrendKey: String?
    @State private var selectedHour: Int?
    @State private var selectedHeatmapDay: HeatmapDay?

    init(model: AppModel, isPreview: Bool = false, previewSnapshot: ArchiveStatsSnapshot? = nil, initialPeriod: Period = .week) {
        self.model = model
        self.isPreview = isPreview
        self.previewSnapshot = previewSnapshot
        self.initialPeriod = initialPeriod
        _period = State(initialValue: initialPeriod)
    }

    private var effectiveSnapshot: ArchiveStatsSnapshot {
        previewSnapshot ?? snapshot ?? ArchiveStatsSnapshot(
            summary: model.readingSummary,
            daily: [],
            yearlyDaily: cachedYearlyDaily,
            hourly: [],
            byBook: [],
            byCategory: [],
            byTag: []
        )
    }

    private var detailSnapshot: ArchiveStatsSnapshot {
        selectedDay != nil ? (daySnapshot ?? effectiveSnapshot) : effectiveSnapshot
    }

    private var activeYearlyDaily: [BookDockServer.ReadingDailyItem] {
        if let previewSnapshot { return previewSnapshot.yearlyDaily }
        return effectiveSnapshot.yearlyDaily.isEmpty ? cachedYearlyDaily : effectiveSnapshot.yearlyDaily
    }

    private var dateRange: (from: String?, to: String?, title: String) {
        let cal = Self.mondayCalendar
        let now = Date()
        switch period {
        case .week:
            let startOfThisWeek = cal.dateInterval(of: .weekOfYear, for: now)?.start ?? now
            let start = cal.date(byAdding: .weekOfYear, value: periodOffset, to: startOfThisWeek) ?? startOfThisWeek
            let end = cal.date(byAdding: .day, value: 6, to: start) ?? start
            let title = "\(Self.shortMonthDay(start)) – \(Self.shortMonthDay(end))"
            return (Self.isoDay(start), Self.isoDay(end), title)
        case .month:
            let startOfThisMonth = cal.dateInterval(of: .month, for: now)?.start ?? now
            let start = cal.date(byAdding: .month, value: periodOffset, to: startOfThisMonth) ?? startOfThisMonth
            let interval = cal.dateInterval(of: .month, for: start)
            let end = cal.date(byAdding: .day, value: -1, to: interval?.end ?? start) ?? start
            return (Self.isoDay(start), Self.isoDay(end), Self.yearMonthTitle(start))
        case .year:
            let startOfThisYear = cal.dateInterval(of: .year, for: now)?.start ?? now
            let start = cal.date(byAdding: .year, value: periodOffset, to: startOfThisYear) ?? startOfThisYear
            let yearNum = cal.component(.year, from: start)
            return ("\(yearNum)-01-01", "\(yearNum)-12-31", "\(yearNum)")
        case .all:
            return (nil, nil, bookDockText("全部时间"))
        }
    }

    private var selectedDay: String? {
        selectedHeatmapDay?.dateString ?? (period == .week || period == .month ? selectedTrendBucket?.key : nil)
    }

    private var archiveScope: ArchiveDateScope {
        if let selectedDay {
            return ArchiveDateScope(from: selectedDay, to: selectedDay)
        }
        let range = dateRange
        return ArchiveDateScope(from: range.from, to: range.to)
    }

    private var trendBuckets: [TrendBucket] {
        let dailyMap = Dictionary(uniqueKeysWithValues: effectiveSnapshot.daily.map { ($0.date, $0.durationSeconds) })
        let cal = Self.mondayCalendar
        let range = dateRange

        switch period {
        case .week:
            guard let fromStr = range.from, let start = Self.parseISODay(fromStr) else { return [] }
            let weekdayLabels = [
                bookDockText("一"), bookDockText("二"), bookDockText("三"),
                bookDockText("四"), bookDockText("五"), bookDockText("六"), bookDockText("日")
            ]
            return (0..<7).map { offset in
                let d = cal.date(byAdding: .day, value: offset, to: start) ?? start
                let key = Self.isoDay(d)
                return TrendBucket(
                    key: key,
                    label: weekdayLabels[offset],
                    detailLabel: Self.shortMonthDay(d),
                    seconds: dailyMap[key] ?? 0
                )
            }

        case .month:
            guard let fromStr = range.from, let start = Self.parseISODay(fromStr),
                  let dayRange = cal.range(of: .day, in: .month, for: start) else { return [] }
            return dayRange.map { day in
                let d = cal.date(byAdding: .day, value: day - 1, to: start) ?? start
                let key = Self.isoDay(d)
                return TrendBucket(
                    key: key,
                    label: "\(day)",
                    detailLabel: Self.shortMonthDay(d),
                    seconds: dailyMap[key] ?? 0
                )
            }

        case .year:
            let yearPrefix = range.from?.prefix(4) ?? Substring(String(cal.component(.year, from: .now)))
            var byMonth: [Int: Int] = [:]
            for item in effectiveSnapshot.daily where item.date.hasPrefix(yearPrefix) {
                let parts = item.date.split(separator: "-")
                if parts.count >= 2, let m = Int(parts[1]) {
                    byMonth[m, default: 0] += item.durationSeconds
                }
            }
            return (1...12).map { month in
                let key = String(format: "%@-%02d", String(yearPrefix), month)
                return TrendBucket(
                    key: key,
                    label: "\(month)",
                    detailLabel: bookDockText("\(yearPrefix)年\(month)月"),
                    seconds: byMonth[month] ?? 0
                )
            }

        case .all:
            var byMonth: [String: Int] = [:]
            for item in effectiveSnapshot.daily {
                let ym = String(item.date.prefix(7))
                byMonth[ym, default: 0] += item.durationSeconds
            }
            let sortedKeys = byMonth.keys.sorted().suffix(12)
            return sortedKeys.map { ym in
                let parts = ym.split(separator: "-")
                let shortLabel = parts.count == 2 ? "\(Int(parts[1]) ?? 0)月" : ym
                return TrendBucket(
                    key: ym,
                    label: shortLabel,
                    detailLabel: ym,
                    seconds: byMonth[ym] ?? 0
                )
            }
        }
    }

    private var selectedTrendBucket: TrendBucket? {
        guard let selectedTrendKey else { return nil }
        return trendBuckets.first { $0.key == selectedTrendKey }
    }

    private var scopedTotalSeconds: Int {
        if let scope = effectiveSnapshot.summary?.scope { return scope.totalSeconds }
        return effectiveSnapshot.daily.reduce(0) { $0 + $1.durationSeconds }
    }

    private var scopedReadingDays: Int {
        if let scope = detailSnapshot.summary?.scope { return scope.totalDays }
        return detailSnapshot.daily.filter { $0.durationSeconds >= 60 }.count
    }

    private var scopedBooksCount: Int {
        if let scope = detailSnapshot.summary?.scope { return scope.totalBooks }
        return detailSnapshot.byBook.count
    }

    private var scopedLongestStreak: Int {
        if let scope = detailSnapshot.summary?.scope { return scope.longestStreak }
        return detailSnapshot.summary?.longestStreak ?? detailSnapshot.summary?.currentStreak ?? 0
    }

    private var scopedWordsRead: Int? {
        if let scopeWords = detailSnapshot.summary?.scope?.totalWordsRead, scopeWords > 0 {
            return scopeWords
        }
        if period == .all && selectedDay == nil, let totalWords = detailSnapshot.summary?.totalWordsRead, totalWords > 0 {
            return totalWords
        }
        return nil
    }

    private var fullHourlySeries: [BookDockServer.ReadingHourlyItem] {
        let map = Dictionary(uniqueKeysWithValues: detailSnapshot.hourly.map { ($0.hour, $0) })
        return (0..<24).map { hour in
            map[hour] ?? BookDockServer.ReadingHourlyItem(hour: hour, durationSeconds: 0, days: 0)
        }
    }

    private var peakHourItem: BookDockServer.ReadingHourlyItem? {
        fullHourlySeries.filter { $0.durationSeconds > 0 }.max { $0.durationSeconds < $1.durationSeconds }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                periodControlSection

                if loading && snapshot == nil && previewSnapshot == nil {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 48)
                } else if let errorMessage, snapshot == nil && previewSnapshot == nil {
                    VStack(spacing: 10) {
                        Text(errorMessage)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        Button(bookDockText("重试")) {
                            Task { await loadStats(includeYearly: true) }
                        }
                        .buttonStyle(.bordered)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 36)
                } else {
                    trendChartCard
                    metricsGridCard
                    if period == .year || period == .all { heatmapCard }
                    hourlyDistributionCard
                    if !detailSnapshot.byCategory.isEmpty || !detailSnapshot.byTag.isEmpty {
                        taxonomyCard
                    }
                    if !detailSnapshot.byBook.isEmpty { topBooksCard }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)
            .padding(.bottom, 36)
            .background {
                Color.clear
                    .contentShape(Rectangle())
                    .onTapGesture {
                        withAnimation(.easeInOut(duration: 0.16)) {
                            selectedTrendKey = nil
                            selectedHour = nil
                            selectedHeatmapDay = nil
                            selectedTaxonomyID = nil
                        }
                    }
            }
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(bookDockText("阅读统计"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                if period != .all && periodOffset < 0 {
                    Button(period.currentLabel) {
                        withAnimation(.easeInOut(duration: 0.18)) {
                            periodOffset = 0
                        }
                    }
                    .font(.subheadline.weight(.medium))
                }
            }
        }
        .tint(.primary)
        .task(id: "\(period.rawValue)-\(periodOffset)") {
            guard !isPreview else { return }
            let scopeKey = "\(period.rawValue)-\(periodOffset)"
            guard loadedScopeKey != scopeKey || snapshot == nil else { return }
            selectedTrendKey = nil
            selectedHour = nil
            selectedHeatmapDay = nil
            snapshot = nil
            daySnapshot = nil
            loadedDayKey = nil
            await loadStats(includeYearly: cachedYearlyDaily.isEmpty, scopeKey: scopeKey)
        }
        .task(id: selectedDay) {
            guard !isPreview else { return }
            guard let day = selectedDay else {
                daySnapshot = nil
                loadedDayKey = nil
                return
            }
            guard loadedDayKey != day || daySnapshot == nil else { return }
            await loadDayStats(day: day)
        }
    }

    private var periodControlSection: some View {
        VStack(spacing: 12) {
            Picker("", selection: $period) {
                ForEach(Period.allCases) { item in
                    Text(item.label).tag(item)
                }
            }
            .pickerStyle(.segmented)
            .onChange(of: period) { _, _ in
                periodOffset = 0
                selectedTrendKey = nil
            }

            if period != .all {
                HStack {
                    Button {
                        periodOffset -= 1
                    } label: {
                        Image(systemName: "chevron.left")
                            .font(.subheadline.weight(.semibold))
                            .frame(width: 32, height: 28)
                    }
                    .buttonStyle(.plain)

                    Spacer()

                    Text(dateRange.title)
                        .font(.subheadline.weight(.medium).monospacedDigit())
                        .foregroundStyle(.primary)

                    Spacer()

                    Button {
                        if periodOffset < 0 { periodOffset += 1 }
                    } label: {
                        Image(systemName: "chevron.right")
                            .font(.subheadline.weight(.semibold))
                            .frame(width: 32, height: 28)
                    }
                    .buttonStyle(.plain)
                    .disabled(periodOffset >= 0)
                    .foregroundStyle(periodOffset >= 0 ? .quaternary : .primary)
                }
                .padding(.horizontal, 4)
            }
        }
    }

    private var trendChartCard: some View {
        let rawMaxMinutes = max(1, (trendBuckets.map(\.minutes).max() ?? 0))
        let yAxisUpper = niceAxisUpperMinutes(rawMaxMinutes)
        let yAxisTicks: [Double] = [0, yAxisUpper / 2, yAxisUpper]

        return VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 4) {
                    if let bucket = selectedTrendBucket {
                        Text(bucket.detailLabel)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        ArchiveDurationHeroText(seconds: bucket.seconds, numberSize: 26, unitSize: 13)
                    } else {
                        Text(period.totalLabel(offset: periodOffset))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        ArchiveDurationHeroText(seconds: scopedTotalSeconds, numberSize: 26, unitSize: 13)
                    }
                }

                Spacer()

                if loading {
                    ProgressView()
                        .controlSize(.small)
                }
            }

            if trendBuckets.allSatisfy({ $0.seconds == 0 }) {
                Text(bookDockText("当前周期暂无阅读记录"))
                    .font(.caption)
                    .foregroundStyle(.tertiary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 150)
            } else {
                let barWidth: MarkDimension = trendBuckets.count <= 5 ? .fixed(28) : (trendBuckets.count <= 12 ? .fixed(16) : .automatic)
                Chart(trendBuckets) { bucket in
                    BarMark(
                        x: .value("Period", bucket.key),
                        y: .value("Minutes", bucket.minutes),
                        width: barWidth
                    )
                    .foregroundStyle(
                        selectedTrendKey == nil || selectedTrendKey == bucket.key
                            ? ArchiveTheme.chartAccent.opacity(selectedTrendKey == bucket.key ? 1.0 : 0.85)
                            : ArchiveTheme.chartAccent.opacity(0.24)
                    )
                    .cornerRadius(4)
                }
                .chartOverlay { proxy in
                    GeometryReader { geometry in
                        Rectangle()
                            .fill(.clear)
                            .contentShape(Rectangle())
                            .onTapGesture { location in
                                guard let plotFrame = proxy.plotFrame else {
                                    withAnimation(.easeInOut(duration: 0.16)) { selectedTrendKey = nil }
                                    return
                                }
                                let frame = geometry[plotFrame]
                                let xInPlot = location.x - frame.origin.x
                                if xInPlot >= 0, xInPlot <= frame.width,
                                   let key = proxy.value(atX: xInPlot, as: String.self) {
                                    withAnimation(.easeInOut(duration: 0.16)) {
                                        selectedTrendKey = selectedTrendKey == key ? nil : key
                                    }
                                } else if selectedTrendKey != nil {
                                    withAnimation(.easeInOut(duration: 0.16)) {
                                        selectedTrendKey = nil
                                    }
                                }
                            }
                    }
                }
                .chartYScale(domain: 0...yAxisUpper)
                .chartXAxis {
                    AxisMarks(values: xAxisTickKeys) { value in
                        AxisValueLabel {
                            if let key = value.as(String.self),
                               let bucket = trendBuckets.first(where: { $0.key == key }) {
                                Text(bucket.label)
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .chartYAxis {
                    AxisMarks(position: .trailing, values: yAxisTicks) { value in
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5, dash: [3, 3]))
                            .foregroundStyle(Color(.separator).opacity(0.6))
                        AxisValueLabel {
                            if let mins = value.as(Double.self) {
                                Text(formatAxisMinutes(mins))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.tertiary)
                            }
                        }
                    }
                }
                .frame(height: 168)
            }
        }
        .padding(18)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .contentShape(Rectangle())
        .onTapGesture {
            if selectedTrendKey != nil {
                withAnimation(.easeInOut(duration: 0.16)) {
                    selectedTrendKey = nil
                }
            }
        }
    }

    private var xAxisTickKeys: [String] {
        switch period {
        case .week:
            return trendBuckets.map(\.key)
        case .month:
            let targets: Set<Int> = [1, 8, 15, 22, trendBuckets.count]
            return trendBuckets.enumerated().compactMap { idx, bucket in
                targets.contains(idx + 1) ? bucket.key : nil
            }
        case .year:
            return trendBuckets.enumerated().compactMap { idx, bucket in
                idx % 2 == 0 ? bucket.key : nil
            }
        case .all:
            let step = max(1, trendBuckets.count / 4)
            return trendBuckets.enumerated().compactMap { idx, bucket in
                idx % step == 0 || idx == trendBuckets.count - 1 ? bucket.key : nil
            }
        }
    }

    private var metricsGridCard: some View {
        let dailyAverage = scopedReadingDays > 0 ? scopedTotalSeconds / scopedReadingDays : 0

        return LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
            metricTile(
                label: bookDockText("阅读天数"),
                icon: "calendar",
                accent: ArchiveTheme.amberAccent
            ) {
                metricNumberUnit("\(scopedReadingDays)", unit: bookDockText("天"))
            }

            metricTile(
                label: bookDockText("阅读书籍"),
                icon: "book.closed.fill",
                accent: ArchiveTheme.indigoAccent
            ) {
                metricNumberUnit("\(scopedBooksCount)", unit: bookDockText("本"))
            }

            metricTile(
                label: bookDockText("日均时长"),
                icon: "clock.fill",
                accent: ArchiveTheme.chartAccent
            ) {
                if scopedReadingDays > 0 {
                    ArchiveDurationHeroText(seconds: dailyAverage, numberSize: 22, unitSize: 12)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                } else {
                    Text("—")
                        .font(.system(size: 22, weight: .bold, design: .rounded))
                        .foregroundStyle(.secondary)
                }
            }

            if let words = scopedWordsRead {
                metricTile(
                    label: bookDockText("阅读字数"),
                    icon: "text.alignleft",
                    accent: ArchiveTheme.plumAccent
                ) {
                    if words >= 10_000 {
                        metricNumberUnit(String(format: "%.1f", Double(words) / 10_000.0), unit: bookDockText("万字"))
                    } else {
                        metricNumberUnit("\(words)", unit: bookDockText("字"))
                    }
                }
            } else {
                metricTile(
                    label: bookDockText("最长连续"),
                    icon: "flame.fill",
                    accent: ArchiveTheme.amberAccent
                ) {
                    metricNumberUnit("\(scopedLongestStreak)", unit: bookDockText("天"))
                }
            }
        }
    }

    private func metricTile<Value: View>(
        label: String,
        icon: String,
        accent: Color,
        @ViewBuilder value: () -> Value
    ) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .center) {
                Text(label)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                Spacer(minLength: 6)
                Image(systemName: icon)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(accent)
                    .frame(width: 26, height: 26)
                    .background(accent.opacity(0.13), in: Circle())
            }
            value()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func metricNumberUnit(_ number: String, unit: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 2) {
            Text(number)
                .font(.system(size: 22, weight: .bold, design: .rounded).monospacedDigit())
                .foregroundStyle(.primary)
            Text(unit)
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(.secondary)
        }
    }

    private var heatmapCard: some View {
        let weeks = buildHeatmapWeeks()
        let activeDays = activeYearlyDaily.filter { $0.durationSeconds >= 60 }.count

        return VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Text(bookDockText("近一年阅读热力"))
                    .font(.headline)
                    .foregroundStyle(.primary)
                Spacer()
                if let day = selectedHeatmapDay {
                    Text("\(day.dateString) · \(formatArchiveDuration(day.seconds))")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                } else {
                    Text(bookDockText("活跃 \(activeDays) 天"))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: 3) {
                    ForEach(Array(weeks.enumerated()), id: \.offset) { _, week in
                        VStack(spacing: 3) {
                            ForEach(week) { day in
                                RoundedRectangle(cornerRadius: 2.5, style: .continuous)
                                    .fill(heatmapColor(seconds: day.seconds, isFuture: day.isFuture))
                                    .frame(width: 11, height: 11)
                                    .overlay {
                                        if selectedHeatmapDay?.id == day.id {
                                            RoundedRectangle(cornerRadius: 2.5, style: .continuous)
                                                .strokeBorder(ArchiveTheme.chartAccent, lineWidth: 1.2)
                                        }
                                    }
                                    .onTapGesture {
                                        guard !day.isFuture else { return }
                                        selectedHeatmapDay = selectedHeatmapDay?.id == day.id ? nil : day
                                    }
                            }
                        }
                    }
                }
                .padding(.vertical, 2)
            }
            .defaultScrollAnchor(.trailing)

            HStack(spacing: 4) {
                Spacer()
                Text(bookDockText("少"))
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                ForEach([0, 600, 1800, 3600, 7200], id: \.self) { level in
                    RoundedRectangle(cornerRadius: 2, style: .continuous)
                        .fill(heatmapColor(seconds: level, isFuture: false))
                        .frame(width: 9, height: 9)
                }
                Text(bookDockText("多"))
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
            }
        }
        .padding(18)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .contentShape(Rectangle())
        .onTapGesture {
            if selectedHeatmapDay != nil {
                withAnimation(.easeInOut(duration: 0.16)) {
                    selectedHeatmapDay = nil
                }
            }
        }
    }

    private var hourlyDistributionCard: some View {
        let series = fullHourlySeries
        let hasData = series.contains { $0.durationSeconds > 0 }
        let selectedItem = selectedHour.flatMap { h in series.first { $0.hour == h } }

        return VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Text(bookDockText("阅读时段分布"))
                    .font(.headline)
                    .foregroundStyle(.primary)
                Spacer()
                if let item = selectedItem {
                    Text(String(format: "%02d:00 · %@", item.hour, formatArchiveDuration(item.durationSeconds)))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                } else if let peak = peakHourItem {
                    Text(bookDockText("高峰 \(String(format: "%02d:00", peak.hour))"))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }

            if !hasData {
                Text(bookDockText("暂无时段分布数据"))
                    .font(.caption)
                    .foregroundStyle(.tertiary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 24)
            } else {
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
                                    if (0...23).contains(hour) {
                                        withAnimation(.easeInOut(duration: 0.16)) {
                                            selectedHour = selectedHour == hour ? nil : hour
                                        }
                                        return
                                    }
                                }
                                if selectedHour != nil {
                                    withAnimation(.easeInOut(duration: 0.16)) {
                                        selectedHour = nil
                                    }
                                }
                            }
                    }
                }
                .chartXScale(domain: -0.5...23.5)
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
                .chartYAxis(.hidden)
                .frame(height: 120)
            }
        }
        .padding(18)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .contentShape(Rectangle())
        .onTapGesture {
            if selectedHour != nil {
                withAnimation(.easeInOut(duration: 0.16)) {
                    selectedHour = nil
                }
            }
        }
    }

    private var taxonomyCard: some View {
        let showPicker = !detailSnapshot.byCategory.isEmpty && !detailSnapshot.byTag.isEmpty
        let effectiveMode: TaxonomyMode = {
            if taxonomyMode == .category && detailSnapshot.byCategory.isEmpty { return .tag }
            if taxonomyMode == .tag && detailSnapshot.byTag.isEmpty { return .category }
            return taxonomyMode
        }()

        let rows: [(id: String, name: String, seconds: Int, bookCount: Int?)] = {
            if effectiveMode == .category {
                return detailSnapshot.byCategory
                    .sorted { $0.durationSeconds > $1.durationSeconds }
                    .prefix(5)
                    .map { item in
                        let title = item.categoryPath?.joined(separator: " / ") ?? item.name ?? bookDockText("未分类")
                        return (item.id, title, item.durationSeconds, item.bookCount)
                    }
            } else {
                return detailSnapshot.byTag
                    .sorted { $0.durationSeconds > $1.durationSeconds }
                    .prefix(5)
                    .map { item in
                        (item.id, item.name, item.durationSeconds, item.bookCount)
                    }
            }
        }()
        let totalRowSeconds = max(1, rows.reduce(0) { $0 + $1.seconds })
        let segmentPalette: [Color] = [
            ArchiveTheme.chartAccent,
            ArchiveTheme.indigoAccent,
            ArchiveTheme.amberAccent,
            ArchiveTheme.plumAccent,
            Color.secondary.opacity(0.45)
        ]
        let selectedRow = selectedTaxonomyID.flatMap { id in rows.first { $0.id == id } }

        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 8) {
                Text(bookDockText("阅读偏好"))
                    .font(.headline)
                    .foregroundStyle(.primary)
                Spacer()
                if showPicker {
                    Picker("", selection: $taxonomyMode) {
                        ForEach(TaxonomyMode.allCases) { mode in
                            Text(mode.label).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)
                    .frame(width: 112)
                    .onChange(of: taxonomyMode) { _, _ in
                        selectedTaxonomyID = nil
                    }
                }
                Button {
                    withAnimation(.easeInOut(duration: 0.2)) {
                        taxonomyChartStyle = taxonomyChartStyle == .donut ? .bar : .donut
                    }
                } label: {
                    Image(systemName: taxonomyChartStyle == .donut ? "chart.bar.xaxis" : "chart.pie")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .frame(width: 28, height: 28)
                        .background(Color(.tertiarySystemFill), in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(bookDockText("切换图表样式"))
            }

            if taxonomyChartStyle == .donut {
                Chart(Array(rows.enumerated()), id: \.element.id) { index, row in
                    let isSelected = selectedTaxonomyID == row.id
                    let isDimmed = selectedTaxonomyID != nil && !isSelected
                    SectorMark(
                        angle: .value("Duration", row.seconds),
                        innerRadius: .ratio(0.62),
                        outerRadius: isSelected ? .ratio(1.0) : .ratio(0.94),
                        angularInset: rows.count > 1 ? 2 : 0
                    )
                    .cornerRadius(4)
                    .foregroundStyle(segmentPalette[index % segmentPalette.count].opacity(isDimmed ? 0.28 : 0.92))
                }
                .chartOverlay { _ in
                    GeometryReader { geometry in
                        Rectangle()
                            .fill(.clear)
                            .contentShape(Rectangle())
                            .onTapGesture { location in
                                let size = geometry.size
                                let center = CGPoint(x: size.width / 2, y: size.height / 2)
                                let dx = location.x - center.x
                                let dy = location.y - center.y
                                let radius = min(size.width, size.height) / 2
                                let distance = hypot(dx, dy)
                                guard radius > 0, distance <= radius, distance >= radius * 0.62 else {
                                    if selectedTaxonomyID != nil {
                                        withAnimation(.easeInOut(duration: 0.16)) {
                                            selectedTaxonomyID = nil
                                        }
                                    }
                                    return
                                }
                                var radians = atan2(dx, -dy)
                                if radians < 0 { radians += 2 * .pi }
                                let target = (radians / (2 * .pi)) * Double(totalRowSeconds)
                                var cumulative = 0.0
                                for row in rows {
                                    cumulative += Double(row.seconds)
                                    if target <= cumulative {
                                        withAnimation(.easeInOut(duration: 0.16)) {
                                            selectedTaxonomyID = selectedTaxonomyID == row.id ? nil : row.id
                                        }
                                        break
                                    }
                                }
                            }
                    }
                }
                .chartBackground { _ in
                    VStack(spacing: 3) {
                        if let active = selectedRow {
                            let pct = Int((Double(active.seconds) / Double(totalRowSeconds) * 100).rounded())
                            Text(active.name)
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                                .frame(maxWidth: 96)
                            Text(formatArchiveDuration(active.seconds))
                                .font(.system(.subheadline, design: .rounded).weight(.bold).monospacedDigit())
                                .foregroundStyle(.primary)
                            Text("\(pct)%")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.tertiary)
                        } else {
                            Text(effectiveMode == .category ? bookDockText("\(rows.count) 个分类") : bookDockText("\(rows.count) 个标签"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Text(formatArchiveDuration(totalRowSeconds))
                                .font(.system(.subheadline, design: .rounded).weight(.bold).monospacedDigit())
                                .foregroundStyle(.primary)
                        }
                    }
                }
                .frame(height: 176)
                .padding(.vertical, 4)
            } else {
                GeometryReader { geo in
                    let gap: CGFloat = 2
                    let usableWidth = max(0, geo.size.width - gap * CGFloat(max(0, rows.count - 1)))
                    HStack(spacing: gap) {
                        ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                            let fraction = CGFloat(row.seconds) / CGFloat(totalRowSeconds)
                            let isDimmed = selectedTaxonomyID != nil && selectedTaxonomyID != row.id
                            Rectangle()
                                .fill(segmentPalette[index % segmentPalette.count].opacity(isDimmed ? 0.28 : 0.92))
                                .frame(width: max(4, usableWidth * fraction))
                        }
                    }
                    .clipShape(Capsule())
                }
                .frame(height: 10)
            }

            VStack(spacing: 0) {
                ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                    let percent = Int((Double(row.seconds) / Double(totalRowSeconds) * 100).rounded())
                    let isSelected = selectedTaxonomyID == row.id
                    Button {
                        withAnimation(.easeInOut(duration: 0.16)) {
                            selectedTaxonomyID = isSelected ? nil : row.id
                        }
                    } label: {
                        HStack(spacing: 10) {
                            Circle()
                                .fill(segmentPalette[index % segmentPalette.count])
                                .frame(width: 8, height: 8)
                            Text(row.name)
                                .font(.subheadline.weight(isSelected ? .semibold : .medium))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            if let count = row.bookCount, count > 0 {
                                Text(bookDockText("\(count) 本"))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.tertiary)
                            }
                            Spacer(minLength: 8)
                            Text(formatArchiveDuration(row.seconds))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                            Text("\(percent)%")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.tertiary)
                                .frame(minWidth: 32, alignment: .trailing)
                        }
                        .padding(.vertical, 9)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .opacity(selectedTaxonomyID == nil || isSelected ? 1 : 0.45)

                    if index < rows.count - 1 {
                        Divider()
                            .padding(.leading, 18)
                    }
                }
            }
        }
        .padding(18)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .contentShape(Rectangle())
        .onTapGesture {
            if selectedTaxonomyID != nil {
                withAnimation(.easeInOut(duration: 0.16)) {
                    selectedTaxonomyID = nil
                }
            }
        }
    }

    private var topBooksCard: some View {
        let topBooks = Array(detailSnapshot.byBook.sorted { $0.durationSeconds > $1.durationSeconds }.prefix(5))

        return VStack(alignment: .leading, spacing: 10) {
            Text(bookDockText("书籍时长排行"))
                .font(.headline)
                .foregroundStyle(.primary)

            VStack(spacing: 0) {
                ForEach(Array(topBooks.enumerated()), id: \.element.id) { index, item in
                    let entry = archiveEntry(for: item)
                    let subtitle: String? = {
                        var parts: [String] = []
                        if let author = item.author, !author.isEmpty { parts.append(author) }
                        if let days = item.days, days > 0 { parts.append(bookDockText("读了 \(days) 天")) }
                        return parts.isEmpty ? nil : parts.joined(separator: " · ")
                    }()

                    NavigationLink {
                        BookArchiveView(model: model, entry: entry, allowOpenDetail: true, isPreview: isPreview, scope: archiveScope)
                    } label: {
                        HStack(spacing: 12) {
                            BookCoverView(book: entry.previewLibraryItem, server: model.server, compact: true, archiveCover: true, importedCoverURL: entry.coverURL)
                                .frame(width: 38)
                                .shadow(color: .black.opacity(0.08), radius: 3, y: 1.5)

                            VStack(alignment: .leading, spacing: 3) {
                                Text(item.title)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                if let subtitle {
                                    Text(subtitle)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                            }

                            Spacer(minLength: 8)

                            Text(formatArchiveDuration(item.durationSeconds))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)

                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                        .padding(.vertical, 9)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    if index < topBooks.count - 1 {
                        Divider()
                            .padding(.leading, 50)
                    }
                }
            }
        }
        .padding(18)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func archiveEntry(for item: BookDockServer.ReadingBookStatItem) -> ArchiveBookEntry {
        if let existing = model.archiveBooks.first(where: {
            $0.id == item.bookId || $0.serverBookID == item.bookId || $0.deviceBookID?.uuidString == item.bookId
        }) {
            return existing
        }
        let deviceID = UUID(uuidString: item.bookId)
        return ArchiveBookEntry(
            id: item.bookId,
            title: item.title,
            author: item.author,
            format: "epub",
            readStatus: item.readStatus,
            progress: item.progress,
            durationSeconds: item.durationSeconds,
            readingDays: item.days,
            highlights: 0,
            ideas: 0,
            bookmarks: 0,
            lastActivityAt: nil,
            isDevice: deviceID != nil,
            isImported: false,
            isCatalogRemoved: false,
            deviceBookID: deviceID,
            serverBookID: deviceID == nil ? item.bookId : nil,
            coverKey: item.coverKey,
            paletteSeed: item.coverPaletteKey ?? item.bookId,
            customPaletteId: item.coverPaletteId
        )
    }

    private func buildHeatmapWeeks() -> [[HeatmapDay]] {
        let cal = Self.mondayCalendar
        let today = cal.startOfDay(for: Date())
        let dailyMap = Dictionary(uniqueKeysWithValues: activeYearlyDaily.map { ($0.date, $0.durationSeconds) })

        let thisWeekStart = cal.dateInterval(of: .weekOfYear, for: today)?.start ?? today
        guard let firstWeekStart = cal.date(byAdding: .weekOfYear, value: -51, to: thisWeekStart) else { return [] }

        var weeks: [[HeatmapDay]] = []
        for w in 0..<52 {
            var days: [HeatmapDay] = []
            for d in 0..<7 {
                let date = cal.date(byAdding: .day, value: w * 7 + d, to: firstWeekStart) ?? today
                let key = Self.isoDay(date)
                let isFuture = date > today
                days.append(HeatmapDay(dateString: key, seconds: isFuture ? 0 : (dailyMap[key] ?? 0), isFuture: isFuture))
            }
            weeks.append(days)
        }
        return weeks
    }

    private func heatmapColor(seconds: Int, isFuture: Bool) -> Color {
        if isFuture { return Color.clear }
        if seconds < 60 { return Color(.tertiarySystemFill) }
        if seconds < 1800 { return ArchiveTheme.chartAccent.opacity(0.25) }
        if seconds < 3600 { return ArchiveTheme.chartAccent.opacity(0.48) }
        if seconds < 7200 { return ArchiveTheme.chartAccent.opacity(0.72) }
        return ArchiveTheme.chartAccent
    }

    private func niceAxisUpperMinutes(_ rawMax: Double) -> Double {
        if rawMax <= 30 { return 30 }
        if rawMax <= 60 { return 60 }
        if rawMax <= 120 { return 120 }
        if rawMax <= 180 { return 180 }
        let hours = ceil(rawMax / 60.0)
        let roundedHours = hours <= 6 ? hours : ceil(hours / 2.0) * 2.0
        return roundedHours * 60.0
    }

    private func formatAxisMinutes(_ minutes: Double) -> String {
        let m = Int(minutes.rounded())
        if m <= 0 { return "0" }
        if m >= 60 {
            if m % 60 == 0 {
                return bookDockText("\(m / 60)小时")
            }
            return bookDockText("\(m / 60)小时\(m % 60)分")
        }
        return bookDockText("\(m)分")
    }

    private func loadStats(includeYearly: Bool, scopeKey: String? = nil) async {
        loading = true
        errorMessage = nil
        defer { loading = false }
        let range = dateRange
        let resolvedScopeKey = scopeKey ?? "\(period.rawValue)-\(periodOffset)"
        do {
            let loaded = try await model.loadArchiveStats(from: range.from, to: range.to, includeYearlyHeatmap: includeYearly)
            guard !Task.isCancelled else { return }
            snapshot = loaded
            loadedScopeKey = resolvedScopeKey
            if !loaded.yearlyDaily.isEmpty {
                cachedYearlyDaily = loaded.yearlyDaily
            }
        } catch let error as DecodingError {
            errorMessage = "\(error.localizedDescription) [\(Self.decodingErrorSummary(error))]"
        } catch {
            if !Task.isCancelled { errorMessage = error.localizedDescription }
        }
    }

    private func loadDayStats(day: String) async {
        do {
            let loaded = try await model.loadArchiveStats(from: day, to: day, includeYearlyHeatmap: false)
            guard !Task.isCancelled else { return }
            daySnapshot = loaded
            loadedDayKey = day
        } catch {
            if !Task.isCancelled { errorMessage = error.localizedDescription }
        }
    }

    private static func decodingErrorSummary(_ error: DecodingError) -> String {
        switch error {
        case .keyNotFound(let key, let context):
            let path = (context.codingPath + [key]).map(\.stringValue).joined(separator: ".")
            return path.isEmpty ? key.stringValue : path
        case .valueNotFound(_, let context), .typeMismatch(_, let context), .dataCorrupted(let context):
            let path = context.codingPath.map(\.stringValue).joined(separator: ".")
            return path.isEmpty ? context.debugDescription : path
        @unknown default:
            return "unknown"
        }
    }

    private static var mondayCalendar: Calendar {
        var cal = Calendar(identifier: .gregorian)
        cal.firstWeekday = 2
        return cal
    }

    private static func isoDay(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: date)
    }

    private static func parseISODay(_ value: String) -> Date? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.date(from: value)
    }

    private static func shortMonthDay(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.dateFormat = "M/d"
        return formatter.string(from: date)
    }

    private static func yearMonthTitle(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy年M月"
        return formatter.string(from: date)
    }
}

#if DEBUG
private extension ArchiveStatsSnapshot {
    static var previewWeek: ArchiveStatsSnapshot {
        let weekStart = AppModel.currentWeekRange().start
        let isoWeek: (Int) -> String = { offset in
            AppModel.dayString(daysOffset: offset, from: weekStart)
        }
        let isoToday: (Int) -> String = { offset in
            AppModel.dayString(daysOffset: offset)
        }
        let sampleWeekDaily: [BookDockServer.ReadingDailyItem] = [
            .init(date: isoWeek(0), durationSeconds: 2_400),
            .init(date: isoWeek(1), durationSeconds: 5_400),
            .init(date: isoWeek(2), durationSeconds: 2_700),
            .init(date: isoWeek(3), durationSeconds: 4_800),
            .init(date: isoWeek(4), durationSeconds: 3_600),
        ]
        let sampleYearly: [BookDockServer.ReadingDailyItem] = (-220...0).compactMap { offset in
            let hash = abs((offset * 37 + 13) % 11)
            guard hash > 2 else { return nil }
            return .init(date: isoToday(offset), durationSeconds: hash * 750)
        }
        let sampleHourly: [BookDockServer.ReadingHourlyItem] = [
            .init(hour: 7, durationSeconds: 1_800, days: 2),
            .init(hour: 8, durationSeconds: 2_100, days: 3),
            .init(hour: 12, durationSeconds: 1_500, days: 2),
            .init(hour: 20, durationSeconds: 3_600, days: 4),
            .init(hour: 21, durationSeconds: 5_400, days: 5),
            .init(hour: 22, durationSeconds: 3_000, days: 4),
            .init(hour: 23, durationSeconds: 1_500, days: 2),
        ]
        let sampleCategories: [BookDockServer.ReadingCategoryStatItem] = [
            .init(categoryPath: ["计算机"], name: "计算机", parentName: nil, durationSeconds: 9_000, bookCount: 1),
            .init(categoryPath: ["小说", "科幻"], name: "科幻", parentName: "小说", durationSeconds: 6_300, bookCount: 1),
            .init(categoryPath: ["社科", "经济"], name: "经济", parentName: "社科", durationSeconds: 3_600, bookCount: 1),
        ]
        let sampleTags: [BookDockServer.ReadingTagStatItem] = [
            .init(name: "系统设计", durationSeconds: 9_000, bookCount: 1),
            .init(name: "经典重读", durationSeconds: 6_300, bookCount: 1),
            .init(name: "宏观经济", durationSeconds: 3_600, bookCount: 1),
        ]
        let sampleBooks: [BookDockServer.ReadingBookStatItem] = [
            .init(bookId: "prev-2", title: "Designing Data-Intensive Applications", author: "Martin Kleppmann", coverKey: nil, coverPaletteId: "sage", coverPaletteKey: "prev-2", progress: 68, durationSeconds: 9_000, days: 4, readStatus: .reading),
            .init(bookId: "prev-1", title: "三体", author: "刘慈欣", coverKey: nil, coverPaletteId: "slate", coverPaletteKey: "prev-1", progress: 42, durationSeconds: 6_300, days: 3, readStatus: .reading),
            .init(bookId: "prev-3", title: "置身事内：中国政府与经济发展", author: "兰小欢", coverKey: nil, coverPaletteId: "amber", coverPaletteKey: "prev-3", progress: 100, durationSeconds: 3_600, days: 2, readStatus: .finished),
        ]
        return ArchiveStatsSnapshot(
            summary: BookDockServer.ReadingSummary(
                totalSeconds: 117_000,
                todaySeconds: 3_600,
                totalBooks: 12,
                totalDays: 48,
                currentStreak: 5,
                longestStreak: 14,
                totalWordsRead: 642_000,
                scope: BookDockServer.ReadingSummaryScope(
                    totalSeconds: 18_900,
                    totalBooks: 3,
                    totalDays: 5,
                    longestStreak: 5,
                    finishedBooks: 1,
                    totalWordsRead: 128_000
                )
            ),
            daily: sampleWeekDaily,
            yearlyDaily: sampleYearly,
            hourly: sampleHourly,
            byBook: sampleBooks,
            byCategory: sampleCategories,
            byTag: sampleTags
        )
    }
}

#Preview("阅读深度统计（周）") {
    NavigationStack {
        ArchiveStatsDetailView(model: .preview(), isPreview: true, previewSnapshot: .previewWeek, initialPeriod: .week)
    }
}

#Preview("阅读深度统计（年 · 含热力图）") {
    NavigationStack {
        ArchiveStatsDetailView(model: .preview(), isPreview: true, previewSnapshot: .previewWeek, initialPeriod: .year)
    }
}
#endif
