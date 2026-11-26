import Charts
import SwiftUI
import UIKit

struct BookArchiveView: View {
    @Bindable var model: AppModel
    let entry: ArchiveBookEntry
    var allowOpenDetail = true
    var isPreview = false
    var previewDetail: ArchiveBookDetailData? = nil
    var initialSegment: Segment = .notes

    enum Segment: String, CaseIterable, Identifiable {
        case notes, sessions
        var id: String { rawValue }
        var label: String {
            switch self {
            case .notes: return bookDockText("笔记")
            case .sessions: return bookDockText("时长")
            }
        }
    }

    enum NoteFilter: String, CaseIterable, Identifiable {
        case all, highlight, idea, bookmark
        var id: String { rawValue }
        var label: String {
            switch self {
            case .all: return bookDockText("全部")
            case .highlight: return bookDockText("划线")
            case .idea: return bookDockText("想法")
            case .bookmark: return bookDockText("书签")
            }
        }
    }

    enum NoteSort: String, CaseIterable {
        case chapter, recent
        var label: String {
            self == .chapter ? bookDockText("按章节") : bookDockText("按时间")
        }
    }

    private struct DayHistoryItem: Identifiable {
        let date: String
        let durationSeconds: Int
        let sessions: [ReaderTime]
        var id: String { date }
    }

    private struct MonthHistoryGroup: Identifiable {
        let monthKey: String // "YYYY-MM"
        let title: String
        let totalSeconds: Int
        let days: [DayHistoryItem]
        var id: String { monthKey }
    }

    @State private var segment: Segment
    @State private var noteFilter: NoteFilter = .all
    @State private var noteSort: NoteSort = .chapter
    @State private var detail: ArchiveBookDetailData?
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var selectedTrendDate: String?
    @State private var expandedMonths: Set<String> = []
    @State private var initializedExpandedMonths = false

    init(
        model: AppModel,
        entry: ArchiveBookEntry,
        allowOpenDetail: Bool = true,
        isPreview: Bool = false,
        previewDetail: ArchiveBookDetailData? = nil,
        initialSegment: Segment = .notes
    ) {
        self.model = model
        self.entry = entry
        self.allowOpenDetail = allowOpenDetail
        self.isPreview = isPreview
        self.previewDetail = previewDetail
        self.initialSegment = initialSegment
        _segment = State(initialValue: initialSegment)
    }

    private var libraryItem: LibraryBookItem? {
        model.resolveLibraryItem(for: entry)
    }

    private var effectiveDetail: ArchiveBookDetailData {
        previewDetail ?? detail ?? ArchiveBookDetailData(
            marks: [],
            sessions: [],
            totalSeconds: entry.durationSeconds,
            readingDays: entry.readingDays ?? 0
        )
    }

    private var filteredMarks: [ArchiveMarkItem] {
        let base = effectiveDetail.marks.filter { mark in
            switch noteFilter {
            case .all: return true
            case .highlight: return mark.type == .highlight
            case .idea: return mark.type == .note
            case .bookmark: return mark.type == .bookmark
            }
        }
        if noteSort == .recent {
            return base.sorted { ($0.createdAt ?? 0, $0.id) > ($1.createdAt ?? 0, $1.id) }
        }
        return base
    }

    private var chapterGroups: [(chapter: String, items: [ArchiveMarkItem])] {
        var order: [String] = []
        var grouped: [String: [ArchiveMarkItem]] = [:]
        for item in filteredMarks {
            let key = item.chapter?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false
                ? item.chapter!.trimmingCharacters(in: .whitespacesAndNewlines)
                : bookDockText("未分章节")
            if grouped[key] == nil { order.append(key) }
            grouped[key, default: []].append(item)
        }
        return order.map { ($0, grouped[$0] ?? []) }
    }

    private var monthHistoryGroups: [MonthHistoryGroup] {
        let sessionsByDate = Dictionary(grouping: effectiveDetail.sessions, by: \.date)
        var daySecondsMap = Dictionary(uniqueKeysWithValues: effectiveDetail.daily.map { ($0.date, $0.durationSeconds) })
        for (date, list) in sessionsByDate {
            let sum = list.reduce(0) { $0 + $1.durationSeconds }
            daySecondsMap[date] = max(daySecondsMap[date] ?? 0, sum)
        }

        let currentYear = Calendar.current.component(.year, from: .now)
        let sortedDates = daySecondsMap.keys.sorted(by: >)
        var monthOrder: [String] = []
        var byMonth: [String: [DayHistoryItem]] = [:]

        for date in sortedDates {
            let sec = daySecondsMap[date] ?? 0
            guard sec > 0 else { continue }
            let monthKey = String(date.prefix(7))
            if byMonth[monthKey] == nil { monthOrder.append(monthKey) }
            let daySessions = (sessionsByDate[date] ?? []).sorted { ($0.startedAt ?? 0) > ($1.startedAt ?? 0) }
            byMonth[monthKey, default: []].append(DayHistoryItem(date: date, durationSeconds: sec, sessions: daySessions))
        }

        return monthOrder.map { key in
            let days = byMonth[key] ?? []
            let total = days.reduce(0) { $0 + $1.durationSeconds }
            return MonthHistoryGroup(
                monthKey: key,
                title: formatMonthTitle(key, currentYear: currentYear),
                totalSeconds: total,
                days: days
            )
        }
    }

    private var peakDay: BookDockServer.ReadingDailyItem? {
        if let maxDaily = effectiveDetail.daily.filter({ $0.durationSeconds > 0 }).max(by: { $0.durationSeconds < $1.durationSeconds }) {
            return maxDaily
        }
        let grouped = Dictionary(grouping: effectiveDetail.sessions, by: \.date).mapValues { $0.reduce(0) { $0 + $1.durationSeconds } }
        guard let best = grouped.max(by: { $0.value < $1.value }), best.value > 0 else { return nil }
        return BookDockServer.ReadingDailyItem(date: best.key, durationSeconds: best.value)
    }

    private var progressFraction: Double? {
        guard let raw = entry.progress, raw > 0 else { return nil }
        return min(1, max(0, raw > 1 ? raw / 100 : raw))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                compactBookHeader

                Picker("", selection: $segment) {
                    ForEach(Segment.allCases) { item in
                        Text(item.label).tag(item)
                    }
                }
                .pickerStyle(.segmented)

                if loading && detail == nil && previewDetail == nil {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 36)
                } else if let errorMessage, detail == nil && previewDetail == nil {
                    VStack(spacing: 10) {
                        Text(errorMessage)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        Button(bookDockText("重试")) {
                            Task { await loadDetail() }
                        }
                        .buttonStyle(.bordered)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 32)
                } else if segment == .notes {
                    notesContent
                } else {
                    sessionsContent
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)
            .padding(.bottom, 36)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(bookDockText("阅读记录与笔记"))
        .navigationBarTitleDisplayMode(.inline)
        .tint(.primary)
        .onAppear {
            seedDefaultExpandedMonthIfNeeded()
        }
        .onChange(of: monthHistoryGroups.first?.monthKey) { _, _ in
            seedDefaultExpandedMonthIfNeeded()
        }
        .task(id: entry.id) {
            guard !isPreview else { return }
            await loadDetail()
        }
    }

    private func seedDefaultExpandedMonthIfNeeded() {
        guard !initializedExpandedMonths, let latest = monthHistoryGroups.first?.monthKey else { return }
        expandedMonths = [latest]
        initializedExpandedMonths = true
    }

    private var compactBookHeader: some View {
        let bookIdentity = HStack(spacing: 14) {
            BookCoverView(book: entry.previewLibraryItem, server: model.server, compact: true)
                .frame(width: 50)
                .shadow(color: .black.opacity(0.08), radius: 5, y: 2)

            VStack(alignment: .leading, spacing: 5) {
                Text(entry.title)
                    .font(.headline)
                    .foregroundStyle(.primary)
                    .lineLimit(2)

                if let author = entry.author, !author.isEmpty {
                    Text(author)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                HStack(spacing: 6) {
                    if let status = entry.readStatus {
                        HStack(spacing: 4) {
                            Circle()
                                .fill(statusDotColor(status))
                                .frame(width: 5.5, height: 5.5)
                            Text(status.label)
                                .font(.caption2.weight(.medium))
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(Color(.systemGroupedBackground), in: Capsule())
                    }

                    if effectiveDetail.roundCount > 1 {
                        Text(bookDockText("第 \(effectiveDetail.roundCount) 遍"))
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(Color(.systemGroupedBackground), in: Capsule())
                    } else if entry.isImported {
                        Text(bookDockText("外部导入"))
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(.tertiary)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(Color(.systemGroupedBackground), in: Capsule())
                    }
                }
                .padding(.top, 1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .contentShape(Rectangle())

        return HStack(spacing: 12) {
            if allowOpenDetail, let book = libraryItem {
                NavigationLink {
                    BookDetailView(model: model, initialBook: book)
                } label: {
                    bookIdentity
                }
                .buttonStyle(.plain)
            } else {
                bookIdentity
            }

            if let book = libraryItem {
                Button {
                    model.openBook(book)
                } label: {
                    Text(bookDockText("阅读"))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(Color(.systemGroupedBackground), in: Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func statusDotColor(_ status: ReaderReadStatus) -> Color {
        switch status {
        case .reading: return ArchiveTheme.chartAccent
        case .finished: return ArchiveTheme.indigoAccent
        case .wishlist: return ArchiveTheme.amberAccent
        case .idle, .abandoned: return .secondary
        }
    }

    private var notesContent: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(spacing: 8) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(NoteFilter.allCases) { filter in
                            Button {
                                noteFilter = filter
                            } label: {
                                Text(filter.label)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(noteFilter == filter ? Color(.systemBackground) : .secondary)
                                    .padding(.horizontal, 11)
                                    .padding(.vertical, 5)
                                    .background(
                                        noteFilter == filter ? Color.primary : Color(.secondarySystemGroupedBackground),
                                        in: Capsule()
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                Button {
                    noteSort = noteSort == .chapter ? .recent : .chapter
                } label: {
                    HStack(spacing: 3) {
                        Image(systemName: "arrow.up.arrow.down")
                            .font(.caption2)
                        Text(noteSort.label)
                            .font(.caption.weight(.medium))
                    }
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 5)
                    .background(Color(.secondarySystemGroupedBackground), in: Capsule())
                }
                .buttonStyle(.plain)
            }

            if filteredMarks.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "highlighter")
                        .font(.title3)
                        .foregroundStyle(.tertiary)
                    Text(bookDockText("暂无笔记与书签"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 40)
            } else if noteSort == .chapter {
                LazyVStack(alignment: .leading, spacing: 18, pinnedViews: .sectionHeaders) {
                    ForEach(chapterGroups, id: \.chapter) { group in
                        Section {
                            VStack(alignment: .leading, spacing: 12) {
                                ForEach(group.items) { mark in
                                    markCard(mark)
                                }
                            }
                        } header: {
                            Text(group.chapter)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.vertical, 6)
                                .background(Color(.systemGroupedBackground).opacity(0.95))
                        }
                    }
                }
            } else {
                LazyVStack(alignment: .leading, spacing: 12) {
                    ForEach(filteredMarks) { mark in
                        markCard(mark, showChapter: true)
                    }
                }
            }
        }
    }

    private func markCard(_ mark: ArchiveMarkItem, showChapter: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if showChapter, let chapter = mark.chapter, !chapter.isEmpty {
                Text(chapter)
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.tertiary)
            }

            HStack(alignment: .top, spacing: 10) {
                RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                    .fill(markAccentColor(mark))
                    .frame(width: 2.5)

                VStack(alignment: .leading, spacing: 8) {
                    if !mark.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text(mark.text.trimmingCharacters(in: .whitespacesAndNewlines))
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                            .lineSpacing(5)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    if let note = mark.note?.trimmingCharacters(in: .whitespacesAndNewlines), !note.isEmpty {
                        Text(note)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineSpacing(4)
                            .padding(10)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(Color(.systemGroupedBackground), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    }
                }
            }

            HStack {
                Text(mark.type.label)
                    .font(.caption2)
                    .foregroundStyle(.tertiary)

                if let createdAt = mark.createdAt {
                    Text("·")
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                    Text(formatMarkDate(createdAt))
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                }

                Spacer()

                Button {
                    let payload = [mark.text, mark.note]
                        .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
                        .filter { !$0.isEmpty }
                        .joined(separator: "\n\n")
                    UIPasteboard.general.string = payload
                    model.showToast(.info, bookDockText("已复制"))
                } label: {
                    Image(systemName: "doc.on.doc")
                        .font(.caption)
                        .foregroundStyle(.tertiary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(bookDockText("复制"))
            }
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var sessionsContent: some View {
        let totalSeconds = effectiveDetail.totalSeconds
        let days = effectiveDetail.readingDays
        let dailyAverage = days > 0 ? totalSeconds / days : 0
        let recentDaily = Array(effectiveDetail.daily.suffix(14))
        let startDateStr = effectiveDetail.earliestDate ?? effectiveDetail.daily.first?.date

        return VStack(alignment: .leading, spacing: 16) {
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
                bookMetricTile(
                    label: bookDockText("累计时长"),
                    subtitle: startDateStr.map { bookDockText("\(formatMonthDayText($0))开始阅读") },
                    badge: {
                        iconBadge("clock.fill", accent: ArchiveTheme.chartAccent)
                    },
                    value: {
                        ArchiveDurationHeroText(seconds: totalSeconds, numberSize: 22, unitSize: 12)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                )

                bookMetricTile(
                    label: bookDockText("阅读天数"),
                    subtitle: days > 0 ? bookDockText("日均 \(formatArchiveDuration(dailyAverage))") : nil,
                    badge: {
                        iconBadge("calendar", accent: ArchiveTheme.amberAccent)
                    },
                    value: {
                        numberUnitText("\(days)", unit: bookDockText("天"))
                    }
                )

                bookMetricTile(
                    label: bookDockText("单日最久"),
                    subtitle: peakDay.map { formatMonthDayText($0.date) },
                    badge: {
                        iconBadge("flame.fill", accent: ArchiveTheme.indigoAccent)
                    },
                    value: {
                        if let best = peakDay {
                            ArchiveDurationHeroText(seconds: best.durationSeconds, numberSize: 22, unitSize: 12)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        } else {
                            Text("—")
                                .font(.system(size: 22, weight: .bold, design: .rounded))
                                .foregroundStyle(.secondary)
                        }
                    }
                )

                bookMetricTile(
                    label: bookDockText("阅读进度"),
                    subtitle: progressSubtitle,
                    badge: {
                        miniProgressRingBadge(fraction: progressFraction ?? (entry.readStatus == .finished ? 1 : 0))
                    },
                    value: {
                        if let fraction = progressFraction {
                            numberUnitText("\(Int((fraction * 100).rounded()))", unit: "%")
                        } else if entry.readStatus == .finished {
                            Text(bookDockText("已读完"))
                                .font(.system(size: 18, weight: .bold, design: .rounded))
                                .foregroundStyle(.primary)
                        } else {
                            Text("—")
                                .font(.system(size: 22, weight: .bold, design: .rounded))
                                .foregroundStyle(.secondary)
                        }
                    }
                )
            }

            if recentDaily.contains(where: { $0.durationSeconds > 0 }) {
                bookDailyTrendCard(recentDaily)
            }

            if monthHistoryGroups.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "clock")
                        .font(.title3)
                        .foregroundStyle(.tertiary)
                    Text(bookDockText("暂无阅读时长记录"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 36)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            } else {
                VStack(alignment: .leading, spacing: 10) {
                    Text(bookDockText("阅读明细"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 4)

                    VStack(spacing: 10) {
                        ForEach(monthHistoryGroups) { group in
                            monthHistoryCard(group)
                        }
                    }
                }
            }
        }
    }

    private var progressSubtitle: String? {
        if entry.readStatus == .finished || (progressFraction ?? 0) >= 0.995 {
            return effectiveDetail.roundCount > 1
                ? bookDockText("第 \(effectiveDetail.roundCount) 遍")
                : bookDockText("已读完")
        }
        if let remaining = effectiveDetail.remainingSeconds, remaining >= 60 {
            return bookDockText("预计剩余 \(formatArchiveDuration(remaining))")
        }
        if effectiveDetail.roundCount > 1 {
            return bookDockText("第 \(effectiveDetail.roundCount) 遍")
        }
        return nil
    }

    private func bookMetricTile<Badge: View, Value: View>(
        label: String,
        subtitle: String?,
        @ViewBuilder badge: () -> Badge,
        @ViewBuilder value: () -> Value
    ) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .center) {
                Text(label)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                Spacer(minLength: 6)
                badge()
            }
            value()
            if let subtitle {
                Text(subtitle)
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                    .lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func iconBadge(_ systemName: String, accent: Color) -> some View {
        Image(systemName: systemName)
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(accent)
            .frame(width: 26, height: 26)
            .background(accent.opacity(0.13), in: Circle())
    }

    private func miniProgressRingBadge(fraction: Double) -> some View {
        ZStack {
            Circle()
                .stroke(ArchiveTheme.chartAccent.opacity(0.18), lineWidth: 3)
            Circle()
                .trim(from: 0, to: min(1, max(0, fraction)))
                .stroke(ArchiveTheme.chartAccent, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                .rotationEffect(.degrees(-90))
        }
        .frame(width: 22, height: 22)
        .padding(2)
    }

    private func numberUnitText(_ number: String, unit: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 2) {
            Text(number)
                .font(.system(size: 22, weight: .bold, design: .rounded).monospacedDigit())
                .foregroundStyle(.primary)
            Text(unit)
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(.secondary)
        }
    }

    private func bookDailyTrendCard(_ items: [BookDockServer.ReadingDailyItem]) -> some View {
        let rawMax = max(1, items.map { Double($0.durationSeconds) / 60.0 }.max() ?? 1)
        let yUpper = niceBookAxisUpperMinutes(rawMax)
        let yTicks: [Double] = [0, yUpper / 2, yUpper]
        let selectedItem = selectedTrendDate.flatMap { date in items.first { $0.date == date } }

        return VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Text(bookDockText("阅读趋势"))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                Spacer()
                if let item = selectedItem {
                    Text("\(formatMonthDayText(item.date)) · \(formatArchiveDuration(item.durationSeconds))")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(ArchiveTheme.chartAccent)
                }
            }

            Chart(items) { item in
                BarMark(
                    x: .value("Date", item.date),
                    y: .value("Minutes", Double(item.durationSeconds) / 60.0)
                )
                .foregroundStyle(
                    selectedTrendDate == nil || selectedTrendDate == item.date
                        ? ArchiveTheme.chartAccent.opacity(selectedTrendDate == item.date ? 1.0 : 0.85)
                        : ArchiveTheme.chartAccent.opacity(0.24)
                )
                .cornerRadius(3.5)
            }
            .chartXSelection(value: $selectedTrendDate)
            .chartYScale(domain: 0...yUpper)
            .chartXAxis {
                AxisMarks(values: bookTrendAxisDates(items)) { value in
                    AxisValueLabel {
                        if let date = value.as(String.self) {
                            Text(shortDateLabel(date))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .chartYAxis {
                AxisMarks(position: .trailing, values: yTicks) { value in
                    AxisGridLine(stroke: StrokeStyle(lineWidth: 0.5, dash: [3, 3]))
                        .foregroundStyle(Color(.separator).opacity(0.6))
                    AxisValueLabel {
                        if let mins = value.as(Double.self) {
                            Text(formatBookAxisMinutes(mins))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.tertiary)
                        }
                    }
                }
            }
            .frame(height: 124)
        }
        .padding(16)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func monthHistoryCard(_ group: MonthHistoryGroup) -> some View {
        let isExpanded = expandedMonths.contains(group.monthKey)
        let maxDaySeconds = max(1, group.days.map(\.durationSeconds).max() ?? 1)

        return VStack(alignment: .leading, spacing: 0) {
            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    if isExpanded {
                        expandedMonths.remove(group.monthKey)
                    } else {
                        expandedMonths.insert(group.monthKey)
                    }
                }
            } label: {
                HStack(spacing: 8) {
                    Text(group.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Spacer()
                    Text(bookDockText("\(formatArchiveDuration(group.totalSeconds)) · \(group.days.count) 天"))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                    Image(systemName: "chevron.right")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.tertiary)
                        .rotationEffect(.degrees(isExpanded ? 90 : 0))
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if isExpanded {
                Divider()
                    .padding(.horizontal, 16)

                VStack(spacing: 8) {
                    ForEach(group.days) { day in
                        dayHistoryRow(day, maxSeconds: maxDaySeconds)
                    }
                }
                .padding(14)
            }
        }
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func dayHistoryRow(_ day: DayHistoryItem, maxSeconds: Int) -> some View {
        let ratio = CGFloat(day.durationSeconds) / CGFloat(maxSeconds)
        let timedSessions = day.sessions.filter { $0.startedAt != nil && $0.endedAt != nil }

        return VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 10) {
                Text(formatDayOfMonth(day.date))
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .foregroundStyle(.secondary)
                    .frame(width: 34, alignment: .leading)

                Text(formatArchiveDuration(day.durationSeconds))
                    .font(.subheadline.weight(.medium).monospacedDigit())
                    .foregroundStyle(.primary)

                Spacer()

                if timedSessions.count == 1, let single = timedSessions.first {
                    Text(formatSessionTimeRange(single))
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.tertiary)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background {
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(Color(.systemGroupedBackground))
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(ArchiveTheme.chartAccent.opacity(0.14))
                            .frame(width: max(12, geo.size.width * ratio))
                    }
                }
            }

            if timedSessions.count > 1 {
                HStack(spacing: 8) {
                    ForEach(timedSessions.prefix(3)) { session in
                        Text("\(formatSessionTimeRange(session)) (\(formatArchiveDuration(session.durationSeconds)))")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.tertiary)
                    }
                }
                .padding(.leading, 46)
            }
        }
    }

    private func niceBookAxisUpperMinutes(_ rawMax: Double) -> Double {
        if rawMax <= 30 { return 30 }
        if rawMax <= 60 { return 60 }
        if rawMax <= 120 { return 120 }
        if rawMax <= 180 { return 180 }
        return ceil(rawMax / 60.0) * 60.0
    }

    private func formatBookAxisMinutes(_ minutes: Double) -> String {
        let m = Int(minutes.rounded())
        if m <= 0 { return "0" }
        if m >= 60 {
            if m % 60 == 0 { return bookDockText("\(m / 60)小时") }
            return bookDockText("\(m / 60)小时\(m % 60)分")
        }
        return bookDockText("\(m)分")
    }

    private func markAccentColor(_ mark: ArchiveMarkItem) -> Color {
        if mark.type == .bookmark { return Color.secondary.opacity(0.6) }
        switch mark.color.lowercased() {
        case "green": return Color.green.opacity(0.75)
        case "blue": return Color.blue.opacity(0.75)
        case "purple": return Color.purple.opacity(0.75)
        case "red": return Color.red.opacity(0.75)
        default: return Color.orange.opacity(0.8)
        }
    }

    private func formatMarkDate(_ ms: Int) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
        return date.formatted(date: .abbreviated, time: .shortened)
    }

    private func bookTrendAxisDates(_ items: [BookDockServer.ReadingDailyItem]) -> [String] {
        guard items.count > 2 else { return items.map(\.date) }
        return [items.first!.date, items[items.count / 2].date, items.last!.date]
    }

    private func shortDateLabel(_ iso: String) -> String {
        let parts = iso.split(separator: "-")
        guard parts.count == 3, let m = Int(parts[1]), let d = Int(parts[2]) else { return iso }
        return "\(m)/\(d)"
    }

    private func formatMonthDayText(_ iso: String) -> String {
        let parts = iso.split(separator: "-")
        guard parts.count == 3, let m = Int(parts[1]), let d = Int(parts[2]) else { return iso }
        return "\(m)月\(d)日"
    }

    private func formatDayOfMonth(_ iso: String) -> String {
        let parts = iso.split(separator: "-")
        guard parts.count == 3, let d = Int(parts[2]) else { return iso }
        return bookDockText("\(d)日")
    }

    private func formatMonthTitle(_ monthKey: String, currentYear: Int) -> String {
        let parts = monthKey.split(separator: "-")
        guard parts.count == 2, let y = Int(parts[0]), let m = Int(parts[1]) else { return monthKey }
        if y == currentYear {
            return bookDockText("\(m)月")
        }
        return bookDockText("\(String(y))年\(m)月")
    }

    private func formatSessionTimeRange(_ session: ReaderTime) -> String {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm"
        if let start = session.startedAt, let end = session.endedAt {
            let s = formatter.string(from: Date(timeIntervalSince1970: TimeInterval(start) / 1000))
            let e = formatter.string(from: Date(timeIntervalSince1970: TimeInterval(end) / 1000))
            return "\(s) – \(e)"
        }
        return bookDockText("手动记录")
    }

    private func loadDetail() async {
        loading = true
        errorMessage = nil
        defer { loading = false }
        do {
            detail = try await model.loadArchiveDetail(for: entry)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

#if DEBUG
private extension ArchiveBookDetailData {
    static var previewSample: ArchiveBookDetailData {
        let nowMs = Int(Date().timeIntervalSince1970 * 1000)
        return ArchiveBookDetailData(
            marks: [
                ArchiveMarkItem(
                    id: "m1",
                    type: .note,
                    text: "给岁月以文明，而不是给文明以岁月。",
                    note: "整部书最震撼的一句，把时间尺度拉到宇宙级后，人类历史显得既渺小又倔强。",
                    chapter: "第三章 · 红岸基地",
                    color: "yellow",
                    createdAt: nowMs - 7_200_000
                ),
                ArchiveMarkItem(
                    id: "m2",
                    type: .highlight,
                    text: "弱小和无知不是生存的障碍，傲慢才是。",
                    note: nil,
                    chapter: "第三章 · 红岸基地",
                    color: "blue",
                    createdAt: nowMs - 86_400_000
                ),
                ArchiveMarkItem(
                    id: "m3",
                    type: .bookmark,
                    text: "古筝行动开始前的夜晚",
                    note: nil,
                    chapter: "第七章 · 古筝行动",
                    color: "yellow",
                    createdAt: nowMs - 172_800_000
                )
            ],
            sessions: [
                ReaderTime(id: "s1", startedAt: nowMs - 7_200_000, endedAt: nowMs - 4_500_000, durationSeconds: 2_700, date: "2026-11-26"),
                ReaderTime(id: "s2", startedAt: nowMs - 93_600_000, endedAt: nowMs - 90_000_000, durationSeconds: 3_600, date: "2026-11-25"),
                ReaderTime(id: "s3", startedAt: nowMs - 180_000_000, endedAt: nowMs - 178_200_000, durationSeconds: 1_800, date: "2026-11-24")
            ],
            totalSeconds: 15_900,
            readingDays: 7,
            daily: [
                .init(date: "2026-10-28", durationSeconds: 2_100),
                .init(date: "2026-10-30", durationSeconds: 2_280),
                .init(date: "2026-11-22", durationSeconds: 1_500),
                .init(date: "2026-11-23", durationSeconds: 2_400),
                .init(date: "2026-11-24", durationSeconds: 1_800),
                .init(date: "2026-11-25", durationSeconds: 3_600),
                .init(date: "2026-11-26", durationSeconds: 2_700),
            ],
            roundCount: 2,
            remainingSeconds: 14_400,
            earliestDate: "2026-10-28"
        )
    }
}

#Preview("单书 · 时长") {
    let model = AppModel.preview()
    let entry = model.archiveBooks.first!
    return NavigationStack {
        BookArchiveView(
            model: model,
            entry: entry,
            allowOpenDetail: true,
            isPreview: true,
            previewDetail: .previewSample,
            initialSegment: .sessions
        )
    }
}

#Preview("单书 · 笔记") {
    let model = AppModel.preview()
    let entry = model.archiveBooks.first!
    return NavigationStack {
        BookArchiveView(
            model: model,
            entry: entry,
            allowOpenDetail: true,
            isPreview: true,
            previewDetail: .previewSample,
            initialSegment: .notes
        )
    }
}
#endif
