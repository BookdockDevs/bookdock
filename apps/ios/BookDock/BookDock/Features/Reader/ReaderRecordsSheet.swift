import SwiftUI
import UIKit

struct ReaderRecordsSheet: View {
    enum SectionTab: String, CaseIterable, Identifiable {
        case notes
        case stats
        var id: String { rawValue }
    }

    private enum NoteFilter: String, CaseIterable, Identifiable {
        case all, highlight, note, bookmark
        var id: String { rawValue }

        var label: String {
            switch self {
            case .all: return bookDockText("全部")
            case .highlight: return bookDockText("划线")
            case .note: return bookDockText("想法")
            case .bookmark: return bookDockText("书签")
            }
        }
    }

    private enum NoteSort: String, CaseIterable, Identifiable {
        case chapter, timeDesc, timeAsc
        var id: String { rawValue }

        var label: String {
            switch self {
            case .chapter: return bookDockText("按章节")
            case .timeDesc: return bookDockText("最新优先")
            case .timeAsc: return bookDockText("最早优先")
            }
        }
    }

    private struct ChapterGroup: Identifiable {
        let id: String
        let title: String
        let marks: [ReaderMark]
    }

    let records: ReaderDeviceRecords
    let revisionID: String
    let fraction: Double?
    let busy: Bool
    var chapters: [ReaderControls.Chapter] = []
    var content: ReadingContent? = nil
    var initialLedger: BookDockServer.ReadingBookOverview.Ledger? = nil
    var initialTab: SectionTab = .notes
    var annotationCommands: AnnotationCommands? = nil
    var server: BookDockServer? = nil
    let onJump: (String) -> Void
    let onEditMark: (ReaderMark) -> Void
    let onDeleteMark: (ReaderMark) -> Void
    var onShareMark: ((ReaderMark) -> Void)? = nil

    @Environment(\.dismiss) private var dismiss
    @State private var selectedTab: SectionTab
    @State private var noteFilter: NoteFilter = .all
    @State private var noteSort: NoteSort = .chapter
    @State private var isSelecting = false
    @State private var selectedIDs: Set<String> = []
    @State private var confirmingBatchDelete = false
    @State private var deviceWordCount: Int?
    @State private var ledger: BookDockServer.ReadingBookOverview.Ledger?

    init(
        records: ReaderDeviceRecords,
        revisionID: String,
        fraction: Double?,
        busy: Bool,
        chapters: [ReaderControls.Chapter] = [],
        content: ReadingContent? = nil,
        initialLedger: BookDockServer.ReadingBookOverview.Ledger? = nil,
        initialTab: SectionTab = .notes,
        annotationCommands: AnnotationCommands? = nil,
        server: BookDockServer? = nil,
        onJump: @escaping (String) -> Void,
        onEditMark: @escaping (ReaderMark) -> Void,
        onDeleteMark: @escaping (ReaderMark) -> Void,
        onShareMark: ((ReaderMark) -> Void)? = nil
    ) {
        self.records = records
        self.revisionID = revisionID
        self.fraction = fraction
        self.busy = busy
        self.chapters = chapters
        self.content = content
        self.initialLedger = initialLedger
        self.initialTab = initialTab
        self.annotationCommands = annotationCommands
        self.server = server
        self.onJump = onJump
        self.onEditMark = onEditMark
        self.onDeleteMark = onDeleteMark
        self.onShareMark = onShareMark
        _selectedTab = State(initialValue: initialTab)
        _ledger = State(initialValue: initialLedger)
    }

    private var filteredMarks: [ReaderMark] {
        switch noteFilter {
        case .all: return records.marks
        case .highlight: return records.marks.filter { $0.type == .highlight }
        case .note: return records.marks.filter { $0.type == .note }
        case .bookmark: return records.marks.filter { $0.type == .bookmark }
        }
    }

    private var groupedMarks: [ChapterGroup] {
        let items = filteredMarks
        guard !items.isEmpty else { return [] }

        if noteSort == .chapter {
            var orderLookup: [String: Int] = [:]
            for (index, chapter) in chapters.enumerated() {
                let key = chapter.title.trimmingCharacters(in: .whitespacesAndNewlines)
                if !key.isEmpty, orderLookup[key] == nil {
                    orderLookup[key] = index
                }
            }

            var buckets: [String: [ReaderMark]] = [:]
            var encounterOrder: [String] = []
            for mark in items {
                let title = normalizedChapterTitle(mark.chapter)
                if buckets[title] == nil {
                    encounterOrder.append(title)
                }
                buckets[title, default: []].append(mark)
            }

            let sortedTitles = encounterOrder.sorted { lhs, rhs in
                let lIdx = orderLookup[lhs] ?? Int.max
                let rIdx = orderLookup[rhs] ?? Int.max
                if lIdx != rIdx { return lIdx < rIdx }
                return (encounterOrder.firstIndex(of: lhs) ?? 0) < (encounterOrder.firstIndex(of: rhs) ?? 0)
            }

            return sortedTitles.map { title in
                ChapterGroup(id: "ch:\(title)", title: title, marks: buckets[title] ?? [])
            }
        }

        let sorted = items.enumerated().sorted { lhs, rhs in
            let lTime = lhs.element.createdAt ?? lhs.element.updatedAt ?? 0
            let rTime = rhs.element.createdAt ?? rhs.element.updatedAt ?? 0
            if lTime != rTime {
                return noteSort == .timeDesc ? lTime > rTime : lTime < rTime
            }
            return noteSort == .timeDesc ? lhs.offset > rhs.offset : lhs.offset < rhs.offset
        }.map(\.element)

        var groups: [ChapterGroup] = []
        for mark in sorted {
            let title = normalizedChapterTitle(mark.chapter)
            if let last = groups.last, last.title == title {
                groups[groups.count - 1] = ChapterGroup(
                    id: last.id,
                    title: title,
                    marks: last.marks + [mark]
                )
            } else {
                groups.append(ChapterGroup(
                    id: "t:\(groups.count):\(title)",
                    title: title,
                    marks: [mark]
                ))
            }
        }
        return groups
    }

    private var effectiveTotalSeconds: Int {
        ledger?.totalSeconds ?? records.sessions.reduce(0) { $0 + $1.durationSeconds }
    }

    private var effectiveReadingDays: Int {
        if let days = ledger?.readingDays { return days }
        let totals = ReaderTime.dailyTotals(records.sessions)
        return totals.values.filter { $0 >= 60 }.count
    }

    private var effectiveCoverageIntervals: [(start: Double, end: Double)] {
        if let intervals = ledger?.coverageIntervals, !intervals.isEmpty {
            return intervals.compactMap { pair in
                guard pair.count >= 2 else { return nil }
                let s = min(1, max(0, pair[0]))
                let e = min(1, max(0, pair[1]))
                return e > s ? (s, e) : nil
            }
        }
        if let coverage = ledger?.coverage, coverage > 0 {
            return [(0, min(1, coverage))]
        }
        return []
    }

    private var progressPercentText: String {
        let value: Double?
        if let fraction {
            value = fraction * 100
        } else if let coverage = ledger?.coverage {
            value = coverage * 100
        } else {
            value = nil
        }
        guard let value else { return "—" }
        let clamped = min(100, max(0, value))
        let rounded = Int(clamped.rounded())
        return "\(rounded)%"
    }

    private var roundBadgeLabel: String {
        let round = ledger?.rounds.first(where: { $0.id == ledger?.currentRoundId }) ?? ledger?.rounds.first
        if round?.status == "finished" || (round == nil && records.status == .finished) {
            return bookDockText("已读完")
        }
        let ordinal = max(1, round?.ordinal ?? 1)
        return String(format: bookDockText("第 %lld 轮"), ordinal)
    }

    private var deviceSessionWords: [Double] {
        records.sessions.compactMap {
            DeviceReadingStatistics.knownWords(in: $0, revision: revisionID, wordCount: deviceWordCount)
        }
    }

    private var wordSummary: (count: Int?, partial: Bool) {
        if let ledger { return (ledger.totalWordsRead, ledger.wordState == "partial") }
        let words = deviceSessionWords
        guard !words.isEmpty else { return (nil, false) }
        return (Int(words.reduce(0, +).rounded()), words.count < records.sessions.count)
    }

    private var averageDailyText: String {
        guard effectiveReadingDays > 0, effectiveTotalSeconds > 0 else { return "—" }
        return formatArchiveDuration(effectiveTotalSeconds / effectiveReadingDays)
    }

    private var sessionDays: [(date: String, seconds: Int, sessions: [ReaderTime])] {
        let sessions = records.sessions.sorted { ($0.startedAt ?? 0) > ($1.startedAt ?? 0) }
        let byDate = Dictionary(grouping: sessions) { $0.buckets.first?.date ?? $0.date }
        let totals = ReaderTime.dailyTotals(sessions)
        return Set(totals.keys).union(byDate.keys).sorted(by: >).map { date in
            (date, totals[date] ?? 0, byDate[date] ?? [])
        }
    }

    var body: some View {
        NavigationStack {
            Group {
                if selectedTab == .notes {
                    notesView
                } else {
                    statsView
                }
            }
            .disabled(busy)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if selectedTab == .notes {
                    if isSelecting {
                        ToolbarItem(placement: .topBarLeading) {
                            Button(bookDockText("完成")) {
                                exitSelectionMode()
                            }
                            .fontWeight(.semibold)
                        }
                    } else if !records.marks.isEmpty {
                        ToolbarItem(placement: .topBarLeading) {
                            filterAndSortMenu
                        }
                    }
                }

                ToolbarItem(placement: .principal) {
                    Picker("", selection: $selectedTab) {
                        Text(bookDockText("笔记")).tag(SectionTab.notes)
                        Text(bookDockText("数据")).tag(SectionTab.stats)
                    }
                    .pickerStyle(.segmented)
                    .frame(width: 168)
                }

                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        dismiss()
                    } label: {
                        Label(bookDockText("关闭"), systemImage: "xmark")
                    }
                }
            }
            .onChange(of: selectedTab) { _, tab in
                if tab != .notes {
                    exitSelectionMode()
                }
            }
            .task {
                if case let .device(bookID, revisionID) = content {
                    guard let book = try? DeviceLibrary.book(bookID), book.content.revisionID == revisionID else { return }
                    let cached = await DeviceReadingStatistics.cacheEpubWordCount(book)
                    if !Task.isCancelled { deviceWordCount = cached }
                    return
                }
                guard ledger == nil, let content, let server else { return }
                if let fetched = try? await server.readingCompletionLedger(for: content) {
                    ledger = fetched
                }
            }
            .confirmationDialog(
                String(format: bookDockText("删除选中的 %lld 条笔记？"), selectedIDs.count),
                isPresented: $confirmingBatchDelete,
                titleVisibility: .visible
            ) {
                Button(bookDockText("删除"), role: .destructive) {
                    let targets = records.marks.filter { selectedIDs.contains($0.id) }
                    exitSelectionMode()
                    for mark in targets {
                        onDeleteMark(mark)
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    @ViewBuilder
    private var notesView: some View {
        Group {
            if records.marks.isEmpty {
                ContentUnavailableView(
                    bookDockText("还没有笔记"),
                    systemImage: "highlighter",
                    description: Text(bookDockText("长按正文划线或写想法，从阅读工具栏添加书签。"))
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color(.systemGroupedBackground))
            } else if groupedMarks.isEmpty {
                ContentUnavailableView(
                    bookDockText("当前筛选下没有笔记"),
                    systemImage: "line.3.horizontal.decrease.circle"
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color(.systemGroupedBackground))
            } else {
                List {
                    ForEach(groupedMarks) { group in
                        Section {
                            ForEach(group.marks) { mark in
                                markRow(mark)
                                    .swipeActions(edge: .trailing, allowsFullSwipe: !isSelecting) {
                                        if !isSelecting {
                                            Button(bookDockText("删除"), role: .destructive) {
                                                onDeleteMark(mark)
                                            }
                                            Button(bookDockText("编辑")) {
                                                onEditMark(mark)
                                            }
                                            .tint(.accentColor)
                                        }
                                    }
                            }
                        } header: {
                            HStack {
                                Text(group.title)
                                    .lineLimit(1)
                                Spacer()
                                Text("\(group.marks.count)")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .listStyle(.insetGrouped)
                .listSectionSpacing(.compact)
                .contentMargins(.top, 8, for: .scrollContent)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if isSelecting {
                selectionBottomBar
            }
        }
    }

    private var filterAndSortMenu: some View {
        let isFiltered = noteFilter != .all
        return Menu {
            Section(bookDockText("筛选")) {
                ForEach(NoteFilter.allCases) { filter in
                    let count = filterCount(filter)
                    Button {
                        noteFilter = filter
                    } label: {
                        HStack {
                            Text(count > 0 ? "\(filter.label) (\(count))" : filter.label)
                            if noteFilter == filter {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            }

            Section(bookDockText("排序")) {
                ForEach(NoteSort.allCases) { option in
                    Button {
                        noteSort = option
                    } label: {
                        HStack {
                            Text(option.label)
                            if noteSort == option {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            }
        } label: {
            Image(systemName: isFiltered
                  ? "line.3.horizontal.decrease.circle.fill"
                  : "line.3.horizontal.decrease.circle")
                .foregroundStyle(isFiltered ? Color.accentColor : Color.primary)
        }
        .accessibilityLabel(bookDockText("筛选与排序"))
    }

    private var selectionBottomBar: some View {
        let visibleIDs = Set(filteredMarks.map(\.id))
        let allSelected = !visibleIDs.isEmpty && visibleIDs.isSubset(of: selectedIDs)
        return VStack(spacing: 0) {
            Divider()
            HStack {
                Button(allSelected ? bookDockText("取消全选") : bookDockText("全选")) {
                    if allSelected {
                        selectedIDs.subtract(visibleIDs)
                    } else {
                        selectedIDs.formUnion(visibleIDs)
                    }
                }
                .font(.subheadline)

                Spacer()

                Button(role: .destructive) {
                    confirmingBatchDelete = true
                } label: {
                    Text(selectedIDs.isEmpty
                         ? bookDockText("删除")
                         : String(format: bookDockText("删除 (%lld)"), selectedIDs.count))
                        .font(.subheadline.weight(.semibold))
                }
                .disabled(selectedIDs.isEmpty)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .background(.bar)
        }
    }

    private var estimatedRemainingSeconds: Int? {
        guard let progress = fraction ?? ledger?.coverage,
              progress > 0.01,
              effectiveTotalSeconds > 0 else { return nil }
        let clamped = min(1.0, progress)
        return max(0, Int((Double(effectiveTotalSeconds) * (1.0 - clamped) / clamped).rounded()))
    }

    private var statsView: some View {
        let days = sessionDays
        let words = wordSummary
        let isEmpty = effectiveTotalSeconds == 0 && days.isEmpty && effectiveReadingDays == 0
        let maxDaySeconds = max(1, days.map(\.seconds).max() ?? 1)
        return Group {
            if isEmpty {
                ContentUnavailableView(
                    bookDockText("还没有阅读数据"),
                    systemImage: "chart.bar",
                    description: Text(bookDockText("开始阅读后，这里会记录你的阅读时长与进度"))
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color(.systemGroupedBackground))
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        VStack(spacing: 14) {
                            HStack(spacing: 16) {
                                VStack(spacing: 8) {
                                    CoverageRingView(
                                        intervals: effectiveCoverageIntervals,
                                        centerText: progressPercentText
                                    )
                                    .frame(width: 84, height: 84)

                                    Text(roundBadgeLabel)
                                        .font(.caption2.weight(.medium))
                                        .foregroundStyle(.secondary)
                                        .padding(.horizontal, 8)
                                        .padding(.vertical, 3)
                                        .background(Color(.secondarySystemFill), in: Capsule())
                                }

                                Grid(alignment: .leading, horizontalSpacing: 14, verticalSpacing: 12) {
                                    GridRow {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(bookDockText("总时长"))
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                            ArchiveDurationHeroText(seconds: effectiveTotalSeconds, numberSize: 19, unitSize: 11)
                                                .lineLimit(1)
                                                .minimumScaleFactor(0.75)
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)

                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(bookDockText("预计剩余"))
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                            if let remaining = estimatedRemainingSeconds {
                                                ArchiveDurationHeroText(seconds: remaining, numberSize: 19, unitSize: 11)
                                                    .lineLimit(1)
                                                    .minimumScaleFactor(0.75)
                                            } else {
                                                Text("—")
                                                    .font(.system(size: 19, weight: .bold, design: .rounded))
                                                    .foregroundStyle(.secondary)
                                            }
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                    }

                                    GridRow {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(bookDockText("阅读天数"))
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                            ArchiveMetricNumberUnit(
                                                number: "\(effectiveReadingDays)",
                                                unit: bookDockText("天"),
                                                numberSize: 19,
                                                unitSize: 11
                                            )
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)

                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(bookDockText("已读字数"))
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                            if let count = words.count, count > 0 {
                                                ArchiveWordMetricHero(words: count, numberSize: 19, unitSize: 11)
                                                    .lineLimit(1)
                                                    .minimumScaleFactor(0.75)
                                            } else {
                                                Text("—")
                                                    .font(.system(size: 19, weight: .bold, design: .rounded))
                                                    .foregroundStyle(.secondary)
                                            }
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                    }
                                }
                            }
                        }
                        .padding(16)
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))

                        if !days.isEmpty {
                            VStack(alignment: .leading, spacing: 10) {
                                Text(bookDockText("阅读明细"))
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                    .padding(.horizontal, 4)

                                VStack(spacing: 8) {
                                    ForEach(days, id: \.date) { day in
                                        readerDayRow(day: day, maxSeconds: maxDaySeconds)
                                    }
                                }
                                .padding(14)
                                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 12)
                    .padding(.bottom, 24)
                }
                .background(Color(.systemGroupedBackground))
            }
        }
    }

    private func readerDayRow(day: (date: String, seconds: Int, sessions: [ReaderTime]), maxSeconds: Int) -> some View {
        let ratio = CGFloat(day.seconds) / CGFloat(maxSeconds)

        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                Text(shortDayLabel(day.date))
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .foregroundStyle(.secondary)
                    .frame(width: 44, alignment: .leading)

                Text(formatArchiveDuration(day.seconds))
                    .font(.subheadline.weight(.medium).monospacedDigit())
                    .foregroundStyle(.primary)

                Spacer()

                if day.sessions.count == 1, let single = day.sessions.first {
                    HStack(spacing: 4) {
                        Text(ReadingHistorySessionRow.summaryText(for: single))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.tertiary)
                        if single.source == "auto" {
                            Image(systemName: "timer")
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                                .accessibilityLabel(bookDockText("自动计时"))
                        }
                    }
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

            if day.sessions.count > 1 {
                VStack(alignment: .leading, spacing: 2) {
                    ForEach(day.sessions) { session in
                        ReadingHistorySessionRow(session: session)
                            .padding(.horizontal, 8)
                    }
                }
                .padding(.leading, 44)
            }
        }
    }

    private func shortDayLabel(_ iso: String) -> String {
        let parts = iso.split(separator: "-")
        guard parts.count == 3, let month = Int(parts[1]), let day = Int(parts[2]) else { return iso }
        return "\(month)/\(day)"
    }

    private func markRow(_ mark: ReaderMark) -> some View {
        let cfi = mark.navigation(in: revisionID)
        let accent = markColor(mark)
        let isSelected = selectedIDs.contains(mark.id)
        let timestampText = formattedTimestamp(mark.createdAt ?? mark.updatedAt)
        let canViewIdeaDetail = !isSelecting && mark.type == .note

        let rowContent = HStack(alignment: .top, spacing: 12) {
            if isSelecting {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isSelected ? Color.accentColor : Color.secondary)
                    .padding(.top, 2)
            }

            VStack(alignment: .leading, spacing: 6) {
                switch mark.type {
                case .bookmark:
                    let bookmark = mark.bookmarkText
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: "bookmark.fill")
                            .font(.subheadline)
                            .foregroundStyle(.blue)
                        VStack(alignment: .leading, spacing: 4) {
                            if let title = bookmark.title ?? (bookmark.excerpt == nil ? mark.chapter ?? mark.type.label : nil) {
                                Text(title).font(.subheadline).foregroundStyle(.primary).lineLimit(2)
                            }
                            if let excerpt = bookmark.excerpt {
                                Text(excerpt).font(.caption).foregroundStyle(.secondary).lineLimit(4)
                            }
                        }
                        .multilineTextAlignment(.leading)
                    }

                case .highlight:
                    HStack(alignment: .top, spacing: 9) {
                        RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                            .fill(accent)
                            .frame(width: 3)
                        Text(mark.text.isEmpty ? (mark.chapter ?? mark.type.label) : mark.text)
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                            .lineLimit(4)
                            .multilineTextAlignment(.leading)
                    }
                    .fixedSize(horizontal: false, vertical: true)

                case .note:
                    let ideaBody = VStack(alignment: .leading, spacing: 6) {
                        if let note = mark.note, !note.isEmpty {
                            Text(note)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.primary)
                                .multilineTextAlignment(.leading)
                        }
                        if let imgs = mark.images, !imgs.isEmpty, let annotationCommands {
                            IdeaImageStripView(
                                images: imgs,
                                commands: annotationCommands,
                                server: server,
                                thumbnailSize: 56
                            )
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())

                    if canViewIdeaDetail {
                        NavigationLink {
                            let isRemote = if case .server = content { true } else { false }
                            DiscussionDetailView(
                                target: isRemote
                                    ? .idea(id: mark.id, revisionID: revisionID)
                                    : .localIdea(mark),
                                server: isRemote ? server : nil,
                                annotationCommands: annotationCommands,
                                onEditIdea: {
                                    dismiss()
                                    onEditMark(mark)
                                },
                                onShareIdea: onShareMark.map { share in
                                    {
                                        dismiss()
                                        share(mark)
                                    }
                                },
                                onDeleteIdea: {
                                    dismiss()
                                    onDeleteMark(mark)
                                }
                            )
                        } label: {
                            ideaBody
                        }
                        .buttonStyle(.plain)
                    } else {
                        ideaBody
                    }

                    let snippet = mark.text.isEmpty ? (mark.chapter ?? mark.type.label) : mark.text
                    let snippetView = HStack(alignment: .top, spacing: 9) {
                        RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                            .fill(accent.opacity(0.8))
                            .frame(width: 3)
                        Text(snippet)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(3)
                            .multilineTextAlignment(.leading)
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())

                    if canViewIdeaDetail, let cfi {
                        Button {
                            dismiss()
                            onJump(cfi)
                        } label: {
                            snippetView
                        }
                        .buttonStyle(.plain)
                    } else {
                        snippetView
                    }
                }

                if mark.type != .note, let imgs = mark.images, !imgs.isEmpty, let annotationCommands {
                    IdeaImageStripView(
                        images: imgs,
                        commands: annotationCommands,
                        server: server,
                        thumbnailSize: 56
                    )
                }

                if timestampText != nil || cfi == nil {
                    HStack(spacing: 8) {
                        if let timestampText {
                            Text(timestampText)
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                        }
                        if cfi == nil {
                            Text(bookDockText("定位不可用"))
                                .font(.caption2)
                                .foregroundStyle(.orange)
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .padding(.vertical, 4)

        return Group {
            if canViewIdeaDetail {
                rowContent
            } else {
                Button {
                    if isSelecting {
                        if isSelected {
                            selectedIDs.remove(mark.id)
                        } else {
                            selectedIDs.insert(mark.id)
                        }
                    } else if let cfi {
                        dismiss()
                        onJump(cfi)
                    }
                } label: {
                    rowContent
                }
                .buttonStyle(.plain)
                .disabled(!isSelecting && cfi == nil)
            }
        }
        .contextMenu {
            if !isSelecting {
                if let onShareMark, copyableText(for: mark) != nil {
                    Button {
                        onShareMark(mark)
                    } label: {
                        Label(bookDockText("分享"), systemImage: "square.and.arrow.up")
                    }
                }

                if let copyValue = copyableText(for: mark) {
                    Button {
                        UIPasteboard.general.string = copyValue
                    } label: {
                        Label(bookDockText("复制"), systemImage: "doc.on.doc")
                    }
                }

                Button {
                    onEditMark(mark)
                } label: {
                    Label(bookDockText("编辑"), systemImage: "pencil")
                }

                Button {
                    isSelecting = true
                    selectedIDs = [mark.id]
                } label: {
                    Label(bookDockText("多选"), systemImage: "checkmark.circle")
                }

                Divider()

                Button(role: .destructive) {
                    onDeleteMark(mark)
                } label: {
                    Label(bookDockText("删除"), systemImage: "trash")
                }
            }
        }
    }

    private func filterCount(_ filter: NoteFilter) -> Int {
        switch filter {
        case .all: return records.marks.count
        case .highlight: return records.marks.filter { $0.type == .highlight }.count
        case .note: return records.marks.filter { $0.type == .note }.count
        case .bookmark: return records.marks.filter { $0.type == .bookmark }.count
        }
    }

    private func normalizedChapterTitle(_ raw: String?) -> String {
        let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? bookDockText("未归类") : trimmed
    }

    private func markColor(_ mark: ReaderMark) -> Color {
        if mark.type == .bookmark { return .blue }
        return ReaderHighlightColor(rawValue: mark.color)?.color ?? .yellow
    }

    private func copyableText(for mark: ReaderMark) -> String? {
        if mark.type == .bookmark { return mark.bookmarkText.copyText }
        let note = mark.note?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let text = mark.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !note.isEmpty && !text.isEmpty {
            return "\(note)\n\n「\(text)」"
        }
        if !note.isEmpty { return note }
        if !text.isEmpty { return text }
        return nil
    }

    private func formattedTimestamp(_ ms: Int?) -> String? {
        guard let ms, ms > 0 else { return nil }
        let date = Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
        return date.formatted(.dateTime.month().day().hour().minute())
    }

    private func wordsReadText(_ words: Int?) -> String {
        guard let words, words > 0 else { return "—" }
        if words >= 10_000 {
            return "\(formatWordCountInTenThousands(words))\(bookDockText("万字"))"
        }
        return "\(words.formatted())\(bookDockText("字"))"
    }

    private func exitSelectionMode() {
        isSelecting = false
        selectedIDs.removeAll()
    }
}

private struct CoverageRingView: View {
    let intervals: [(start: Double, end: Double)]
    let centerText: String

    var body: some View {
        ZStack {
            Circle()
                .stroke(Color.primary.opacity(0.08), lineWidth: 8)

            ForEach(Array(intervals.enumerated()), id: \.offset) { _, segment in
                Circle()
                    .trim(from: segment.start, to: segment.end)
                    .stroke(Color.green, style: StrokeStyle(lineWidth: 8, lineCap: .round))
                    .rotationEffect(.degrees(-90))
            }

            Text(centerText)
                .font(.subheadline.bold().monospacedDigit())
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
    }
}

#if DEBUG
#Preview("笔记") {
    let nowMs = Int(Date().timeIntervalSince1970 * 1000)
    Color(red: 0.98, green: 0.96, blue: 0.90)
        .ignoresSafeArea()
        .sheet(isPresented: .constant(true)) {
            ReaderRecordsSheet(
                records: ReaderDeviceRecords(
                    marks: [
                        ReaderMark(id: "1", type: .bookmark, cfiRange: "epubcfi(/6/4!/4/2)", cfiAnchor: "epubcfi(/6/4!/4/2)", text: "实验记录", note: nil, chapter: "第一章 科学边界", style: "underline", color: "yellow", revisionId: "rev-1", locationAvailable: true, createdAt: nowMs - 7_200_000, contextText: "窗外的灯熄了。她把今天的实验结果一条条抄进笔记。"),
                        ReaderMark(id: "2", type: .highlight, cfiRange: "epubcfi(/6/4!/4/6)", cfiAnchor: nil, text: "整个宇宙将为你闪烁。", note: nil, chapter: "第一章 科学边界", style: "highlight", color: "yellow", revisionId: "rev-1", locationAvailable: true, createdAt: nowMs - 5_400_000),
                        ReaderMark(id: "3", type: .highlight, cfiRange: "epubcfi(/6/4!/4/10)", cfiAnchor: nil, text: "物理学从来就没有存在过，将来也不会存在。", note: nil, chapter: "第二章 台球", style: "underline", color: "blue", revisionId: "rev-1", locationAvailable: true, createdAt: nowMs - 3_600_000),
                        ReaderMark(id: "4", type: .note, cfiRange: "epubcfi(/6/4!/4/14)", cfiAnchor: nil, text: "物理学还存在吗？", note: "全书的核心悬念起点，这里作者把科学危机具象化了。", chapter: "第二章 台球", style: "underline", color: "purple", revisionId: "rev-1", locationAvailable: true, createdAt: nowMs - 1_800_000),
                    ],
                    sessions: [
                        ReaderTime(id: "t1", startedAt: nowMs - 5_400_000, endedAt: nowMs - 2_700_000, durationSeconds: 2700, date: "2026-11-28", timezone: "Asia/Shanghai", source: "auto"),
                        ReaderTime(id: "t2", startedAt: nowMs - 90_000_000, endedAt: nowMs - 88_200_000, durationSeconds: 1800, date: "2026-11-26", timezone: "Asia/Shanghai", source: "manual"),
                    ],
                    status: .reading
                ),
                revisionID: "rev-1",
                fraction: 0.42,
                busy: false,
                chapters: [
                    ReaderControls.Chapter(title: "第一章 科学边界", href: "ch1.xhtml", depth: 0),
                    ReaderControls.Chapter(title: "第二章 台球", href: "ch2.xhtml", depth: 0),
                ],
                initialLedger: BookDockServer.ReadingBookOverview.Ledger(
                    sourceAvailable: true,
                    currentRoundId: "r1",
                    rounds: [BookDockServer.ReadingBookOverview.Round(id: "r1", ordinal: 1, status: "reading", startedAt: nil, endedAt: nil, totalSeconds: 4500)],
                    coverage: 0.42,
                    coverageIntervals: [[0.0, 0.28], [0.34, 0.42]],
                    totalSeconds: 4500,
                    readingDays: 2,
                    totalWordsRead: 32500,
                    earliestDate: "2026-11-26"
                ),
                onJump: { _ in },
                onEditMark: { _ in },
                onDeleteMark: { _ in },
                onShareMark: { _ in }
            )
        }
}

#Preview("笔记 · 数据") {
    let nowMs = Int(Date().timeIntervalSince1970 * 1000)
    Color(red: 0.98, green: 0.96, blue: 0.90)
        .ignoresSafeArea()
        .sheet(isPresented: .constant(true)) {
            ReaderRecordsSheet(
                records: ReaderDeviceRecords(
                    marks: [],
                    sessions: [
                        ReaderTime(id: "t1", startedAt: nowMs - 5_400_000, endedAt: nowMs - 2_700_000, durationSeconds: 2700, date: "2026-11-28", timezone: "Asia/Shanghai", source: "auto"),
                        ReaderTime(id: "t2", startedAt: nowMs - 90_000_000, endedAt: nowMs - 88_200_000, durationSeconds: 1800, date: "2026-11-26", timezone: "Asia/Shanghai", source: "manual"),
                    ],
                    status: .reading
                ),
                revisionID: "rev-1",
                fraction: 0.42,
                busy: false,
                initialLedger: BookDockServer.ReadingBookOverview.Ledger(
                    sourceAvailable: true,
                    currentRoundId: "r1",
                    rounds: [BookDockServer.ReadingBookOverview.Round(id: "r1", ordinal: 1, status: "reading", startedAt: nil, endedAt: nil, totalSeconds: 4500)],
                    coverage: 0.42,
                    coverageIntervals: [[0.0, 0.28], [0.34, 0.42]],
                    totalSeconds: 4500,
                    readingDays: 2,
                    totalWordsRead: 32500,
                    earliestDate: "2026-11-26"
                ),
                initialTab: .stats,
                onJump: { _ in },
                onEditMark: { _ in },
                onDeleteMark: { _ in }
            )
        }
}
#endif
