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

    private enum TrendMetric: String, CaseIterable, Identifiable {
        case time, words, days, finished

        var id: String { rawValue }
        var label: String {
            switch self {
            case .time: return bookDockText("时长")
            case .words: return bookDockText("字数")
            case .days: return bookDockText("阅读天数")
            case .finished: return bookDockText("读完书籍")
            }
        }

        func value(in days: [BookDockServer.ReadingDailyItem]) -> Double? {
            switch self {
            case .time: return days.reduce(0) { $0 + Double($1.durationSeconds) / 60 }
            case .words:
                let counts = days.compactMap(\.totalWordsRead)
                return days.isEmpty ? 0 : counts.isEmpty ? nil : counts.reduce(0, +)
            case .days: return Double(days.filter { $0.durationSeconds >= 60 }.count)
            case .finished: return Double(Set(days.flatMap { $0.finishedBookIds ?? [] }).count)
            }
        }

        var icon: String {
            switch self {
            case .time: return "clock"
            case .words: return "text.alignleft"
            case .days: return "calendar"
            case .finished: return "checkmark.circle"
            }
        }

        func format(_ value: Double) -> String {
            switch self {
            case .time: return formatArchiveDuration(Int((value * 60).rounded()))
            case .words:
                return wordCountMetric(Int(value.rounded())).text
            case .days: return bookDockText("\(Int(value.rounded())) 天")
            case .finished: return bookDockText("\(Int(value.rounded())) 本")
            }
        }
    }

    private struct TrendBucket: Identifiable {
        let key: String
        let label: String
        let detailLabel: String
        let value: Double?
        var id: String { key }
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
    @State private var dayFailure: (day: String, message: String)?
    @State private var dayRetry = 0
    @State private var loadedDayKey: String?
    @State private var cachedYearlyDaily: [BookDockServer.ReadingDailyItem] = []
    @State private var errorMessage: String?
    @State private var selectedTrendKey: String?
    @State private var trendMetric: TrendMetric = .time
    @State private var editingCards = false
    @State private var showingPeriodJump = false
    @State private var jumpDate = Date()
    @State private var jumpYear = Calendar.current.component(.year, from: .now)
    @State private var jumpMonth = Calendar.current.component(.month, from: .now)
    @State private var comparisonSnapshot: ArchiveStatsSnapshot?
    @State private var selectedHour: Int?
    @State private var selectedHeatmapDay: HeatmapDay?

    init(model: AppModel, isPreview: Bool = false, previewSnapshot: ArchiveStatsSnapshot? = nil, initialPeriod: Period = .week) {
        self.model = model
        self.isPreview = isPreview
        self.previewSnapshot = previewSnapshot
        self.initialPeriod = initialPeriod
        _period = State(initialValue: initialPeriod)
    }

    private var resolvedSnapshot: ArchiveStatsSnapshot? {
        if let previewSnapshot { return previewSnapshot }
        if let snapshot { return snapshot }
        let range = dateRange
        return model.cachedArchiveStats(from: range.from, to: range.to, includeYearlyHeatmap: period == .year)
            ?? model.cachedArchiveStats(from: range.from, to: range.to, includeYearlyHeatmap: false)
    }

    private var effectiveSnapshot: ArchiveStatsSnapshot {
        resolvedSnapshot ?? ArchiveStatsSnapshot(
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

    private var trendMetrics: [TrendMetric] {
        period == .year || period == .all ? TrendMetric.allCases : [.time, .words]
    }

    private var trendBuckets: [TrendBucket] {
        let days = effectiveSnapshot.daily
        let calendar = Self.mondayCalendar

        switch period {
        case .week:
            guard let from = dateRange.from, let start = Self.parseISODay(from) else { return [] }
            let byDate = Dictionary(grouping: days, by: \.date)
            let weekdayLabels = [
                bookDockText("一"), bookDockText("二"), bookDockText("三"),
                bookDockText("四"), bookDockText("五"), bookDockText("六"), bookDockText("日")
            ]
            return (0..<7).map { offset in
                let date = calendar.date(byAdding: .day, value: offset, to: start) ?? start
                let key = Self.isoDay(date)
                return TrendBucket(
                    key: key,
                    label: weekdayLabels[offset],
                    detailLabel: Self.shortMonthDay(date),
                    value: trendMetric.value(in: byDate[key] ?? [])
                )
            }
        case .month:
            guard let from = dateRange.from, let to = dateRange.to,
                  let start = Self.parseISODay(from), let end = Self.parseISODay(to),
                  let length = calendar.dateComponents([.day], from: start, to: end).day else { return [] }
            let byDate = Dictionary(grouping: days, by: \.date)
            return (0...length).compactMap { offset in
                guard let date = calendar.date(byAdding: .day, value: offset, to: start) else { return nil }
                let key = Self.isoDay(date)
                return TrendBucket(
                    key: key,
                    label: String(calendar.component(.day, from: date)),
                    detailLabel: Self.shortMonthDay(date),
                    value: trendMetric.value(in: byDate[key] ?? [])
                )
            }
        case .year:
            guard let year = dateRange.from?.prefix(4) else { return [] }
            let byMonth = Dictionary(grouping: days) { String($0.date.prefix(7)) }
            return (1...12).map { month in
                let key = String(format: "%@-%02d", String(year), month)
                return TrendBucket(key: key, label: String(month), detailLabel: key,
                                   value: trendMetric.value(in: byMonth[key] ?? []))
            }
        case .all:
            let byYear = Dictionary(grouping: days) { String($0.date.prefix(4)) }
            guard let first = byYear.keys.compactMap({ Int($0) }).min(),
                  let last = byYear.keys.compactMap({ Int($0) }).max() else { return [] }
            return (first...last).map { year in
                let key = String(year)
                return TrendBucket(key: key, label: key, detailLabel: key,
                                   value: trendMetric.value(in: byYear[key] ?? []))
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

                if errorMessage == nil && resolvedSnapshot == nil {
                    DelayedLoadingView(active: true) {
                        statsLoadingPlaceholder
                    }
                } else if let errorMessage, resolvedSnapshot == nil {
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
                    if let day = selectedDay, !isPreview, (loadedDayKey != day || daySnapshot == nil) {
                        if let failure = dayFailure, failure.day == day {
                            VStack(spacing: 10) {
                                Text(failure.message)
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                Button(bookDockText("重试")) { dayRetry += 1 }
                            }
                            .frame(maxWidth: .infinity)
                        } else {
                            DelayedLoadingView(active: true) {
                                SkeletonBlock(height: 110, cornerRadius: 16)
                                    .skeletonPlaceholder()
                            }
                        }
                    } else {
                        metricsGridCard
                        if period == .year || period == .all { heatmapCard }
                        hourlyDistributionCard
                        if hasCategories || hasTags {
                            taxonomyCard
                        }
                        if !detailSnapshot.byBook.isEmpty { topBooksCard }
                    }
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
            ToolbarItemGroup(placement: .topBarTrailing) {
                if period != .all && periodOffset < 0 {
                    Button(period.currentLabel) {
                        withAnimation(.easeInOut(duration: 0.18)) {
                            periodOffset = 0
                        }
                    }
                    .font(.subheadline.weight(.medium))
                }
                Menu {
                    Button {
                        editingCards = true
                    } label: {
                        Label(bookDockText("编辑卡片"), systemImage: "square.grid.2x2")
                    }
                    Toggle(isOn: $model.appPreferences.archiveSummaryComparison) {
                        Label(bookDockText("同期对比"), systemImage: "chart.bar.xaxis")
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .font(.subheadline.weight(.medium))
                }
                .accessibilityLabel(bookDockText("更多"))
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
        .sheet(isPresented: $editingCards) { summaryCardEditor }
        .sheet(isPresented: $showingPeriodJump) { periodJumpSheet }
        .task {
            guard !isPreview, await model.cacheArchiveEpubWordCounts(), !Task.isCancelled else { return }
            await loadStats(includeYearly: cachedYearlyDaily.isEmpty)
        }
        .task(id: "\(period.rawValue)-\(periodOffset)-\(model.appPreferences.archiveSummaryComparison)") {
            await loadComparison()
        }
        .onChange(of: period) { _, _ in selectedTaxonomyID = nil }
        .onChange(of: periodOffset) { _, _ in selectedTaxonomyID = nil }
        .onChange(of: selectedDay) { _, _ in selectedTaxonomyID = nil }
        .task(id: "\(selectedDay ?? "")-\(dayRetry)") {
            dayFailure = nil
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
                if !trendMetrics.contains(trendMetric) { trendMetric = .time }
                selectedTrendKey = nil
            }

            if period != .all {
                HStack {
                    Button {
                        periodOffset -= 1
                    } label: {
                        Image(systemName: "chevron.left")
                            .font(.subheadline.weight(.semibold))
                            .frame(width: 44, height: 36)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    Spacer()

                    if period == .year {
                        let currentYear = Self.mondayCalendar.component(.year, from: .now)
                        Menu {
                            ForEach((currentYear - 10...currentYear).reversed(), id: \.self) { year in
                                Button("\(year)") {
                                    periodOffset = year - currentYear
                                }
                            }
                        } label: {
                            HStack(spacing: 4) {
                                Text(dateRange.title)
                                    .font(.subheadline.weight(.medium).monospacedDigit())
                                Image(systemName: "chevron.down")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .foregroundStyle(.primary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .contentShape(Rectangle())
                        }
                    } else {
                        Button {
                            preparePeriodJump()
                            showingPeriodJump = true
                        } label: {
                            HStack(spacing: 4) {
                                Text(dateRange.title)
                                    .font(.subheadline.weight(.medium).monospacedDigit())
                                Image(systemName: "chevron.down")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .foregroundStyle(.primary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }

                    Spacer()

                    Button {
                        if periodOffset < 0 { periodOffset += 1 }
                    } label: {
                        Image(systemName: "chevron.right")
                            .font(.subheadline.weight(.semibold))
                            .frame(width: 44, height: 36)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .disabled(periodOffset >= 0)
                    .foregroundStyle(periodOffset >= 0 ? .quaternary : .primary)
                }
                .padding(.horizontal, 4)
            }
        }
    }

    private var periodJumpSheet: some View {
        let cal = Self.mondayCalendar
        let now = Date()
        let currentYear = cal.component(.year, from: now)
        let currentMonth = cal.component(.month, from: now)

        return NavigationStack {
            Group {
                if period == .week {
                    DatePicker(
                        "",
                        selection: $jumpDate,
                        in: ...now,
                        displayedComponents: .date
                    )
                    .datePickerStyle(.graphical)
                    .labelsHidden()
                    .padding(.horizontal)
                } else {
                    let maxMonth = jumpYear == currentYear ? currentMonth : 12
                    HStack(spacing: 0) {
                        Picker(bookDockText("年份"), selection: $jumpYear) {
                            ForEach((currentYear - 15)...currentYear, id: \.self) { year in
                                Text(String(year)).tag(year)
                            }
                        }
                        .pickerStyle(.wheel)
                        .onChange(of: jumpYear) { _, newYear in
                            if newYear == currentYear && jumpMonth > currentMonth {
                                jumpMonth = currentMonth
                            }
                        }

                        Picker(bookDockText("月份"), selection: $jumpMonth) {
                            ForEach(1...maxMonth, id: \.self) { month in
                                Text(bookDockText("\(month)月")).tag(month)
                            }
                        }
                        .pickerStyle(.wheel)
                    }
                    .padding(.horizontal)
                }
            }
            .navigationTitle(period == .week ? bookDockText("选择周") : bookDockText("选择月份"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { showingPeriodJump = false }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("确定")) {
                        if period == .week {
                            let startOfThisWeek = cal.dateInterval(of: .weekOfYear, for: now)?.start ?? now
                            let startOfPickedWeek = cal.dateInterval(of: .weekOfYear, for: jumpDate)?.start ?? jumpDate
                            let diff = cal.dateComponents([.weekOfYear], from: startOfThisWeek, to: startOfPickedWeek).weekOfYear ?? 0
                            periodOffset = min(0, diff)
                        } else if period == .month {
                            let diff = (jumpYear - currentYear) * 12 + (jumpMonth - currentMonth)
                            periodOffset = min(0, diff)
                        }
                        showingPeriodJump = false
                    }
                    .fontWeight(.semibold)
                }
            }
        }
        .presentationDetents(period == .week ? [.medium] : [.height(300)])
    }

    private func preparePeriodJump() {
        let cal = Self.mondayCalendar
        let now = Date()
        if period == .week {
            if let from = dateRange.from.flatMap(Self.parseISODay) {
                jumpDate = min(from, now)
            } else {
                jumpDate = now
            }
        } else if period == .month {
            let startOfThisMonth = cal.dateInterval(of: .month, for: now)?.start ?? now
            let target = cal.date(byAdding: .month, value: periodOffset, to: startOfThisMonth) ?? startOfThisMonth
            jumpYear = cal.component(.year, from: target)
            jumpMonth = cal.component(.month, from: target)
        }
    }

    private var trendEmptyMessage: String? {
        let finished = effectiveSnapshot.summary?.scope?.finishedBooks ?? 0
        if effectiveSnapshot.daily.isEmpty && scopedTotalSeconds == 0 && finished == 0 {
            return bookDockText("当前周期暂无阅读记录")
        }
        if trendMetric == .finished && finished == 0 && effectiveSnapshot.daily.allSatisfy({ $0.finishedBookIds?.isEmpty ?? true }) {
            return bookDockText("当前周期暂无完读书籍")
        }
        if trendMetric == .words && !effectiveSnapshot.daily.contains(where: { $0.totalWordsRead != nil }) {
            return bookDockText("暂无可用的字数统计")
        }
        return nil
    }

    private var trendChartCard: some View {
        let buckets = trendBuckets
        let rawMax = max(1, buckets.compactMap(\.value).max() ?? 0)
        let yAxisUpper = trendMetric == .time ? niceAxisUpperMinutes(rawMax) : ceil(rawMax / 2) * 2
        let yAxisTicks: [Double] = [0, yAxisUpper / 2, yAxisUpper]

        return VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 4) {
                    if let bucket = selectedTrendBucket {
                        Text(bucket.detailLabel)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        trendHeroValue(value: bucket.value)
                    } else {
                        Text(trendMetric == .time ? period.totalLabel(offset: periodOffset) : "\(period.totalLabel(offset: periodOffset)) · \(trendMetric.label)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        trendTotalHeroValue
                    }
                }

                Spacer()

                HStack(spacing: 8) {
                    if selectedTrendKey != nil {
                        Button {
                            withAnimation(.easeInOut(duration: 0.16)) {
                                selectedTrendKey = nil
                            }
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                                .frame(width: 28, height: 28)
                                .background(Color(.tertiarySystemFill), in: Circle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(bookDockText("取消选中"))
                    }
                    Button {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            let metrics = trendMetrics
                            if let idx = metrics.firstIndex(of: trendMetric) {
                                trendMetric = metrics[(idx + 1) % metrics.count]
                            } else {
                                trendMetric = .time
                            }
                            selectedTrendKey = nil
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
            }

            if let trendEmptyMessage {
                Text(trendEmptyMessage)
                    .font(.caption)
                    .foregroundStyle(.tertiary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 150)
            } else {
                let barWidth: MarkDimension = trendBuckets.count <= 5 ? .fixed(28) : (trendBuckets.count <= 12 ? .fixed(16) : .automatic)
                Chart(buckets) { bucket in
                    if let value = bucket.value {
                    BarMark(
                        x: .value("Period", bucket.key),
                        y: .value("Value", value),
                        width: barWidth
                    )
                    .foregroundStyle(
                        selectedTrendKey == nil || selectedTrendKey == bucket.key
                            ? ArchiveTheme.chartAccent.opacity(selectedTrendKey == bucket.key ? 1.0 : 0.85)
                            : ArchiveTheme.chartAccent.opacity(0.24)
                    )
                    .cornerRadius(4)
                    }
                }
                .chartXScale(domain: buckets.map(\.key))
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
                                   let key = proxy.value(atX: xInPlot, as: String.self),
                                   let bucket = buckets.first(where: { $0.key == key }),
                                   let value = bucket.value, value > 0 {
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
                                Text(trendMetric == .time ? formatAxisMinutes(mins) : Int(mins.rounded()).formatted())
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

    @ViewBuilder
    private var trendTotalHeroValue: some View {
        switch trendMetric {
        case .time:
            ArchiveDurationHeroText(seconds: scopedTotalSeconds, numberSize: 26, unitSize: 13)
        case .words:
            let words = effectiveSnapshot.summary?.scope?.totalWordsRead ?? (period == .all ? effectiveSnapshot.summary?.totalWordsRead : nil)
            if let words, words > 0 {
                ArchiveWordMetricHero(words: words, numberSize: 26, unitSize: 13)
            } else {
                Text("—")
                    .font(.system(size: 26, weight: .bold, design: .rounded))
                    .foregroundStyle(.secondary)
            }
        case .days:
            ArchiveMetricNumberUnit(number: "\(effectiveSnapshot.summary?.scope?.totalDays ?? 0)", unit: bookDockText("天"), numberSize: 26, unitSize: 13)
        case .finished:
            ArchiveMetricNumberUnit(number: "\(effectiveSnapshot.summary?.scope?.finishedBooks ?? 0)", unit: bookDockText("本"), numberSize: 26, unitSize: 13)
        }
    }

    @ViewBuilder
    private func trendHeroValue(value: Double?) -> some View {
        if let value {
            switch trendMetric {
            case .time:
                ArchiveDurationHeroText(seconds: Int((value * 60).rounded()), numberSize: 26, unitSize: 13)
            case .words:
                ArchiveWordMetricHero(words: Int(value.rounded()), numberSize: 26, unitSize: 13)
            case .days:
                ArchiveMetricNumberUnit(number: "\(Int(value.rounded()))", unit: bookDockText("天"), numberSize: 26, unitSize: 13)
            case .finished:
                ArchiveMetricNumberUnit(number: "\(Int(value.rounded()))", unit: bookDockText("本"), numberSize: 26, unitSize: 13)
            }
        } else {
            Text("—")
                .font(.system(size: 26, weight: .bold, design: .rounded))
                .foregroundStyle(.secondary)
        }
    }

    private var metricsGridCard: some View {
        let preferences = model.appPreferences
        let cards = preferences.archiveSummaryCardOrder.filter { preferences.enabledArchiveSummaryCards.contains($0) }
        return ArchiveMetricGrid(items: cards) { card in
            summaryCard(card)
        }
    }

    private func summaryCard(_ card: ArchiveSummaryCard) -> some View {
        let seconds = detailSnapshot.summary?.scope?.totalSeconds ?? scopedTotalSeconds
        let peak = detailSnapshot.daily.filter { $0.durationSeconds > 0 }.max { $0.durationSeconds < $1.durationSeconds }
        let (icon, accent): (String, Color) = {
            switch card {
            case .duration: return ("clock.fill", ArchiveTheme.chartAccent)
            case .days: return ("calendar", ArchiveTheme.amberAccent)
            case .words: return ("text.alignleft", ArchiveTheme.plumAccent)
            case .books: return ("book.closed.fill", ArchiveTheme.indigoAccent)
            case .average: return ("chart.line.uptrend.xyaxis", ArchiveTheme.chartAccent)
            case .peak: return ("flame.fill", ArchiveTheme.amberAccent)
            case .streak: return ("bolt.fill", ArchiveTheme.indigoAccent)
            case .finished: return ("checkmark.circle.fill", ArchiveTheme.plumAccent)
            }
        }()

        return ArchiveMetricTile(label: card.label, icon: icon, accent: accent) {
            VStack(alignment: .leading, spacing: 3) {
                switch card {
                case .duration:
                    ArchiveDurationHeroText(seconds: seconds, numberSize: 22, unitSize: 12)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                case .days:
                    ArchiveMetricNumberUnit(number: "\(scopedReadingDays)", unit: bookDockText("天"))
                case .words:
                    if let words = scopedWordsRead {
                        ArchiveWordMetricHero(words: words, numberSize: 22, unitSize: 12)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    } else {
                        Text("—")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .foregroundStyle(.secondary)
                    }
                case .books:
                    ArchiveMetricNumberUnit(number: "\(scopedBooksCount)", unit: bookDockText("本"))
                case .average:
                    if scopedReadingDays > 0 {
                        ArchiveDurationHeroText(seconds: seconds / scopedReadingDays, numberSize: 22, unitSize: 12)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    } else {
                        Text("—")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .foregroundStyle(.secondary)
                    }
                case .peak:
                    if let peak {
                        ArchiveDurationHeroText(seconds: peak.durationSeconds, numberSize: 22, unitSize: 12)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    } else {
                        Text("—")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .foregroundStyle(.secondary)
                    }
                case .streak:
                    ArchiveMetricNumberUnit(number: "\(scopedLongestStreak)", unit: bookDockText("天"))
                case .finished:
                    ArchiveMetricNumberUnit(number: "\(detailSnapshot.summary?.scope?.finishedBooks ?? 0)", unit: bookDockText("本"))
                }

                if let comparison = comparisonText(for: card, currentSeconds: seconds) {
                    Text(comparison)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private var summaryCardEditor: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(model.appPreferences.archiveSummaryCardOrder) { card in
                        Toggle(card.label, isOn: Binding(
                            get: { model.appPreferences.enabledArchiveSummaryCards.contains(card) },
                            set: { enabled in
                                if enabled {
                                    model.appPreferences.enabledArchiveSummaryCards.insert(card)
                                } else if model.appPreferences.enabledArchiveSummaryCards.count > 1 {
                                    model.appPreferences.enabledArchiveSummaryCards.remove(card)
                                }
                            }
                        ))
                        .tint(nil as Color?)
                    }
                    .onMove { model.appPreferences.archiveSummaryCardOrder.move(fromOffsets: $0, toOffset: $1) }
                }

                Section {
                    Button(bookDockText("恢复默认")) {
                        model.appPreferences.archiveSummaryCardOrder = ArchiveSummaryCard.defaultOrder
                        model.appPreferences.enabledArchiveSummaryCards = ArchiveSummaryCard.defaults
                    }
                }
            }
            .environment(\.editMode, .constant(.active))
            .navigationTitle(bookDockText("编辑卡片"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(bookDockText("完成")) { editingCards = false } }
        }
    }

    private func comparisonText(for card: ArchiveSummaryCard, currentSeconds: Int) -> String? {
        guard selectedDay == nil, let previous = comparisonSnapshot?.summary?.scope else { return nil }
        let delta: Int
        let format: (Int) -> String
        switch card {
        case .duration: (delta, format) = (currentSeconds - previous.totalSeconds, formatArchiveDuration)
        case .days: (delta, format) = (scopedReadingDays - previous.totalDays, { TrendMetric.days.format(Double($0)) })
        case .books: (delta, format) = (scopedBooksCount - previous.totalBooks, { bookDockText("\($0) 本") })
        case .average:
            let currentAverage = scopedReadingDays > 0 ? currentSeconds / scopedReadingDays : 0
            let previousAverage = previous.totalDays > 0 ? previous.totalSeconds / previous.totalDays : 0
            (delta, format) = (currentAverage - previousAverage, formatArchiveDuration)
        case .streak: (delta, format) = (scopedLongestStreak - previous.longestStreak, { TrendMetric.days.format(Double($0)) })
        case .words:
            let currentWords: Int? = (currentSeconds == 0 && scopedReadingDays == 0)
                ? 0
                : (detailSnapshot.summary?.scope?.wordState == "unknown" ? nil : scopedWordsRead)
            let previousWords: Int? = (previous.totalSeconds == 0 && previous.totalDays == 0)
                ? 0
                : (previous.wordState == "unknown" ? nil : previous.totalWordsRead)
            guard let current = currentWords, let words = previousWords else { return nil }
            (delta, format) = (current - words, { TrendMetric.words.format(Double($0)) })
        case .finished:
            (delta, format) = ((detailSnapshot.summary?.scope?.finishedBooks ?? 0) - (previous.finishedBooks ?? 0),
                               { TrendMetric.finished.format(Double($0)) })
        case .peak: return nil
        }
        let change = (delta > 0 ? "+" : delta < 0 ? "−" : "") + format(abs(delta))
        return String(format: bookDockText("较上期 %@"), change)
    }

    private func loadComparison() async {
        comparisonSnapshot = nil
        guard model.appPreferences.archiveSummaryComparison, period != .all else { return }
        if isPreview {
            comparisonSnapshot = ArchiveStatsSnapshot(
                summary: BookDockServer.ReadingSummary(
                    totalSeconds: 0,
                    todaySeconds: 0,
                    totalBooks: 0,
                    totalDays: 0,
                    currentStreak: 0,
                    longestStreak: 0,
                    scope: BookDockServer.ReadingSummaryScope(
                        totalSeconds: 15_600,
                        totalBooks: 2,
                        totalDays: 4,
                        longestStreak: 4,
                        finishedBooks: 0,
                        totalWordsRead: 98_000
                    )
                ),
                daily: [],
                yearlyDaily: [],
                hourly: [],
                byBook: [],
                byCategory: [],
                byTag: []
            )
            return
        }
        guard let from = dateRange.from.flatMap(Self.parseISODay),
              let to = dateRange.to.flatMap(Self.parseISODay) else { return }
        let calendar = Self.mondayCalendar
        let component: Calendar.Component = period == .week ? .weekOfYear : period == .month ? .month : .year
        guard let start = calendar.date(byAdding: component, value: -1, to: from),
              let lastPreviousDay = calendar.date(byAdding: .day, value: -1, to: from),
              let elapsed = calendar.dateComponents([.day], from: from, to: min(to, calendar.startOfDay(for: .now))).day,
              let matched = calendar.date(byAdding: .day, value: elapsed, to: start) else { return }
        let end = periodOffset == 0 ? min(matched, lastPreviousDay) : lastPreviousDay
        let loaded = try? await model.loadArchiveStats(from: Self.isoDay(start), to: Self.isoDay(end), includeYearlyHeatmap: false)
        guard !Task.isCancelled else { return }
        comparisonSnapshot = loaded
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
        let rawMaxMinutes = max(1.0, Double(series.map(\.durationSeconds).max() ?? 60) / 60.0)
        let yUpper = Self.niceHourlyAxisUpperMinutes(rawMaxMinutes)
        let yTicks = stride(from: 0.0, through: yUpper, by: yUpper / 3).map { $0 }

        return VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Text(bookDockText("阅读时段分布"))
                    .font(.headline)
                    .foregroundStyle(.primary)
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
                                    withAnimation(.easeInOut(duration: 0.16)) {
                                        selectedHour = nil
                                    }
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
                                Text(Self.formatHourlyAxisMinutes(minutes))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .frame(height: 124)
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

    private static func niceHourlyAxisUpperMinutes(_ rawMax: Double) -> Double {
        [3, 6, 15, 30, 60, 120, 180, 360, 720].first { $0 >= rawMax }
            ?? ceil(rawMax / 360) * 360
    }

    private static func formatHourlyAxisMinutes(_ minutes: Double) -> String {
        let m = Int(minutes.rounded())
        if m <= 0 { return "0" }
        if m >= 60 {
            if m % 60 == 0 { return bookDockText("\(m / 60)小时") }
            return bookDockText("\(m / 60)小时\(m % 60)分")
        }
        return bookDockText("\(m)分")
    }

    private func toggleTaxonomy(_ id: String?) {
        withAnimation(.easeInOut(duration: 0.16)) {
            selectedTaxonomyID = selectedTaxonomyID == id ? nil : id
        }
    }

    private var hasCategories: Bool { detailSnapshot.byCategory.contains { $0.durationSeconds > 0 } }
    private var hasTags: Bool { detailSnapshot.byTag.contains { $0.durationSeconds > 0 } }

    private var taxonomyCard: some View {
        let showPicker = hasCategories && hasTags
        let effectiveMode: TaxonomyMode = showPicker ? taxonomyMode : (hasCategories ? .category : .tag)

        let rows: [(id: String, name: String, seconds: Int, bookCount: Int?)] = {
            if effectiveMode == .category {
                return detailSnapshot.byCategory
                    .filter { $0.durationSeconds > 0 }
                    .sorted { $0.durationSeconds > $1.durationSeconds }
                    .prefix(5)
                    .map { item in
                        let title = item.categoryPath?.joined(separator: " / ") ?? item.name ?? bookDockText("未分类")
                        return ("category:" + item.id, title, item.durationSeconds, item.bookCount)
                    }
            } else {
                return detailSnapshot.byTag
                    .filter { $0.durationSeconds > 0 }
                    .sorted { $0.durationSeconds > $1.durationSeconds }
                    .prefix(5)
                    .map { item in
                        ("tag:" + item.id, item.name, item.durationSeconds, item.bookCount)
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
                    let isDimmed = selectedRow != nil && !isSelected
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
                                    toggleTaxonomy(nil)
                                    return
                                }
                                var radians = atan2(dx, -dy)
                                if radians < 0 { radians += 2 * .pi }
                                let target = (radians / (2 * .pi)) * Double(totalRowSeconds)
                                var cumulative = 0.0
                                for row in rows {
                                    cumulative += Double(row.seconds)
                                    if target <= cumulative {
                                        toggleTaxonomy(row.id)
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
                            let isSelected = selectedTaxonomyID == row.id
                            let isDimmed = selectedRow != nil && !isSelected
                            Button {
                                toggleTaxonomy(row.id)
                            } label: {
                                Capsule()
                                    .fill(segmentPalette[index % segmentPalette.count].opacity(isDimmed ? 0.28 : 0.92))
                                    .frame(height: 10)
                                    .frame(width: usableWidth * fraction, height: 32)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(Text(row.name))
                            .accessibilityAddTraits(isSelected ? .isSelected : [])
                        }
                    }
                }
                .frame(height: 32)
            }

            VStack(spacing: 0) {
                ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                    let isSelected = selectedTaxonomyID == row.id
                    Button {
                        toggleTaxonomy(row.id)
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
                        }
                        .padding(.vertical, 9)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(isSelected ? .isSelected : [])
                    .opacity(selectedRow == nil || isSelected ? 1 : 0.45)

                    if index < rows.count - 1 {
                        Divider()
                            .padding(.leading, 18)
                    }
                }
            }
        }
        .padding(18)
        .background {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(Color(.secondarySystemGroupedBackground))
                .onTapGesture { toggleTaxonomy(nil) }
        }
        .onChange(of: effectiveMode) { _, _ in selectedTaxonomyID = nil }
        .onChange(of: rows.map { $0.id }) { _, _ in selectedTaxonomyID = nil }
    }

    private var topBooksCard: some View {
        let sortedBooks = detailSnapshot.byBook.sorted { lhs, rhs in
            if lhs.durationSeconds != rhs.durationSeconds { return lhs.durationSeconds > rhs.durationSeconds }
            if lhs.lastReadDate != rhs.lastReadDate { return (lhs.lastReadDate ?? "") > (rhs.lastReadDate ?? "") }
            let titleOrder = lhs.title.localizedStandardCompare(rhs.title)
            return titleOrder == .orderedSame ? lhs.id < rhs.id : titleOrder == .orderedAscending
        }
        let topBooks = Array(sortedBooks.prefix(10))

        return VStack(alignment: .leading, spacing: 10) {
            Text(bookDockText("书籍时长排行"))
                .font(.headline)
                .foregroundStyle(.primary)

            LazyVStack(spacing: 0) {
                ForEach(Array(topBooks.enumerated()), id: \.element.id) { index, item in
                    let entry = archiveEntry(for: item)
                    let subtitle: String? = {
                        var parts: [String] = []
                        if let author = item.author, !author.isEmpty { parts.append(author) }
                        if let days = item.days, days > 0 { parts.append(bookDockText("读了 \(days) 天")) }
                        return parts.isEmpty ? nil : parts.joined(separator: " · ")
                    }()

                    NavigationLink {
                        BookArchiveView(model: model, entry: entry, allowOpenDetail: true, isPreview: isPreview)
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

                if sortedBooks.count > 10 {
                    Divider()
                        .padding(.leading, 50)

                    NavigationLink {
                        ArchiveBooksListView(
                            model: model,
                            isPreview: isPreview,
                            scope: ArchiveDateScope(
                                from: selectedDay ?? dateRange.from,
                                to: selectedDay ?? dateRange.to
                            )
                        )
                    } label: {
                        HStack {
                            Text(bookDockText("查看全部 \(sortedBooks.count) 本"))
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.secondary)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                        .padding(.top, 11)
                        .padding(.bottom, 2)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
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

    private var statsLoadingPlaceholder: some View {
        VStack(alignment: .leading, spacing: 22) {
            VStack(alignment: .leading, spacing: 14) {
                Text("总阅读时长")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                Text("12 小时 30 分钟")
                    .font(.title2.weight(.bold))
                HStack(alignment: .bottom, spacing: 10) {
                    ForEach([36, 62, 48, 84, 54, 72, 40], id: \.self) { h in
                        SkeletonBlock(height: CGFloat(h), cornerRadius: 5)
                            .frame(maxWidth: .infinity)
                    }
                }
                .frame(height: 96, alignment: .bottom)
            }
            .padding(16)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))

            LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
                ForEach(0..<4, id: \.self) { _ in
                    VStack(alignment: .leading, spacing: 8) {
                        Text("阅读指标")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Text("18.4 万字")
                            .font(.headline.weight(.semibold))
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(14)
                    .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            }
        }
        .skeletonPlaceholder()
    }

    private func loadStats(includeYearly: Bool, scopeKey: String? = nil, force: Bool = false) async {
        let range = dateRange
        let resolvedScopeKey = scopeKey ?? "\(period.rawValue)-\(periodOffset)"
        if !force, let cached = model.cachedArchiveStats(from: range.from, to: range.to, includeYearlyHeatmap: includeYearly) {
            snapshot = cached
            loadedScopeKey = resolvedScopeKey
            if !cached.yearlyDaily.isEmpty {
                cachedYearlyDaily = cached.yearlyDaily
            }
        }
        errorMessage = nil
        do {
            let loaded = try await model.loadArchiveStats(from: range.from, to: range.to, includeYearlyHeatmap: includeYearly, force: force)
            guard !Task.isCancelled else { return }
            snapshot = loaded
            loadedScopeKey = resolvedScopeKey
            if !loaded.yearlyDaily.isEmpty {
                cachedYearlyDaily = loaded.yearlyDaily
            }
        } catch {
            if !Task.isCancelled && !BookDockServer.isCancellation(error) {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func loadDayStats(day: String) async {
        do {
            let loaded = try await model.loadArchiveStats(from: day, to: day, includeYearlyHeatmap: false)
            guard !Task.isCancelled, selectedDay == day else { return }
            daySnapshot = loaded
            loadedDayKey = day
        } catch {
            if !Task.isCancelled && selectedDay == day && !BookDockServer.isCancellation(error) {
                dayFailure = (day, BookDockServer.userFacingMessage(for: error))
            }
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
            .init(date: isoWeek(0), durationSeconds: 2_400, totalWordsRead: 16_000),
            .init(date: isoWeek(1), durationSeconds: 5_400, totalWordsRead: 37_000),
            .init(date: isoWeek(2), durationSeconds: 2_700, totalWordsRead: 18_500),
            .init(date: isoWeek(3), durationSeconds: 4_800, totalWordsRead: 32_500, finishedBookIds: ["prev-3"]),
            .init(date: isoWeek(4), durationSeconds: 3_600, totalWordsRead: 24_000),
        ]
        let sampleYearly: [BookDockServer.ReadingDailyItem] = (-220...0).compactMap { offset in
            let hash = abs((offset * 37 + 13) % 11)
            guard hash > 2 else { return nil }
            let seconds = hash * 750
            let words = Double(seconds) * 6.5
            let finished = offset % 37 == 0 ? ["book-\(abs(offset))"] : nil
            return .init(date: isoToday(offset), durationSeconds: seconds, totalWordsRead: words, finishedBookIds: finished)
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
