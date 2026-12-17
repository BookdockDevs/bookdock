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

    @Environment(\.dismiss) private var dismiss
    @Environment(\.undoManager) private var undoManager

    enum Segment: String, CaseIterable, Identifiable {
        case notes, sessions
        var id: String { rawValue }
        var label: String {
            switch self {
            case .notes: return bookDockText("笔记")
            case .sessions: return bookDockText("数据")
            }
        }
    }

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

    enum NoteSort: String, CaseIterable {
        case chapter, chapterDescending, recent, earliest

        var isChapter: Bool { self == .chapter || self == .chapterDescending }

        var label: String {
            switch self {
            case .chapter: return bookDockText("章节顺序")
            case .chapterDescending: return bookDockText("章节倒序")
            case .recent: return bookDockText("最新在前")
            case .earliest: return bookDockText("最早在前")
            }
        }
    }

    private enum NoteRow: Identifiable {
        case mark(ArchiveMarkItem)
        case deviceReview(DeviceBookReview)
        case instanceReview(InstanceReview)

        var id: String {
            switch self {
            case .mark(let item): return "mark:" + item.id
            case .deviceReview: return "review:device"
            case .instanceReview(let item): return "review:" + item.id
            }
        }

        var createdAt: Int {
            switch self {
            case .mark(let item): return item.createdAt ?? 0
            case .deviceReview(let item): return item.createdAt
            case .instanceReview(let item): return item.createdAt
            }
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

    @State private var archiveAccount: ServerAccount?
    @State private var segment: Segment
    @State private var noteFilter: ArchiveRecordKind?
    @State private var colors: Set<ReaderHighlightColor> = []
    @State private var styles: Set<ReaderHighlightStyle> = []
    @State private var chapters: [ArchiveChapter] = []
    @State private var showLocator = false
    @State private var editingReview: ReviewEdit?
    @State private var deletingReview: NoteRow?

    private struct ReviewEdit: Identifiable {
        let id = UUID()
        let mode: BookReviewEditorSheet.Mode
    }
    @State private var noteSort: NoteSort = .chapter
    @State private var detail: ArchiveBookDetailData?
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var selectedTrendDate: String?
    @State private var trendMetric: TrendMetric = .time
    @State private var trendChartWidth: CGFloat = 0
    @State private var editingCards = false
    @State private var expandedMonths: Set<String> = []
    @State private var initializedExpandedMonths = false
    @State private var loadedSessions: [ReaderTime] = []
    @State private var nextSessionCursor: String?
    @State private var loadingMoreSessions = false
    @State private var loadMoreError: String?
    @State private var showAddTimeSheet = false
    @State private var editingSession: ReaderTime?
    @State private var deletingSession: ReaderTime?
    @State private var editingMark: ArchiveMarkItem?
    @State private var deletingMark: ArchiveMarkItem?
    @State private var pendingClearScope: ArchiveScope?
    @State private var selectingNotes = false
    @State private var selectedNoteIDs: Set<String> = []
    @State private var confirmingBatchDeleteNotes = false
    private struct ShareArchiveDraft: Identifiable {
        let id = UUID()
        let source: ReaderShareSource
    }

    @State private var exportedShareFile: ShareableCatalogFile?
    @State private var shareDraft: ShareArchiveDraft?
    @State private var showExportArchiveSheet = false
    @State private var mutating = false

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
        _archiveAccount = State(initialValue: entry.isDevice ? nil : model.server?.account)
    }

    private var libraryItem: LibraryBookItem? {
        model.resolveLibraryItem(for: entry)
    }

    private var archiveContent: ReadingContent? {
        guard entry.isDevice || model.server?.account == archiveAccount else { return nil }
        return model.archiveReadingContent(for: entry)
    }

    private var effectiveContent: ReadingContent? {
        archiveContent ?? (isPreview ? .device(bookID: UUID(), revisionID: "preview") : nil)
    }

    private func canEditSession(_ session: ReaderTime) -> Bool {
        session.source != "auto" && !(session.source == "legacy" && session.endedAt == nil)
    }

    private var displayedSessions: [ReaderTime] {
        isPreview ? effectiveDetail.sessions : loadedSessions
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
        effectiveDetail.marks.filter { mark in
            guard noteFilter == nil || noteFilter == ArchiveRecordKind(mark.type) else { return false }
            guard noteFilter == .highlight else { return true }
            return (colors.isEmpty || ReaderHighlightColor(rawValue: mark.color).map(colors.contains) == true)
                && (styles.isEmpty || ReaderHighlightStyle(rawValue: mark.style).map(styles.contains) == true)
        }
    }

    private var reviewRows: [NoteRow] {
        guard !selectingNotes, noteFilter == nil || noteFilter == .review else { return [] }
        return effectiveDetail.instanceReviews.map(NoteRow.instanceReview)
            + (effectiveDetail.deviceReview.map { [.deviceReview($0)] } ?? [])
    }

    private var timeRows: [NoteRow] {
        (filteredMarks.map(NoteRow.mark) + reviewRows).sorted {
            if $0.createdAt != $1.createdAt {
                return noteSort == .earliest ? $0.createdAt < $1.createdAt : $0.createdAt > $1.createdAt
            }
            return $0.id < $1.id
        }
    }

    private var chapterGroups: [ArchiveNoteChapter] {
        ArchiveNoteChapter.groups(filteredMarks, chapters: chapters, reversed: noteSort == .chapterDescending)
    }

    private var monthHistoryGroups: [MonthHistoryGroup] {
        let sessionsByDate = Dictionary(grouping: displayedSessions) { session in
            session.buckets.first?.date ?? session.date
        }
        var daySecondsMap = Dictionary(uniqueKeysWithValues: effectiveDetail.daily.map { ($0.date, $0.durationSeconds) })
        for (date, sum) in ReaderTime.dailyTotals(displayedSessions) {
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
        let grouped = ReaderTime.dailyTotals(displayedSessions)
        guard let best = grouped.max(by: { $0.value < $1.value }), best.value > 0 else { return nil }
        return BookDockServer.ReadingDailyItem(date: best.key, durationSeconds: best.value)
    }

    private var progressFraction: Double? {
        guard let raw = entry.progress, raw > 0 else { return nil }
        return min(1, max(0, raw > 1 ? raw / 100 : raw))
    }

    var body: some View {
        archiveSheets
            .alert(bookDockText("删除书评？"), isPresented: Binding(
                get: { deletingReview != nil },
                set: { if !$0 { deletingReview = nil } }
            )) {
                Button(bookDockText("删除"), role: .destructive) {
                    if let row = deletingReview {
                        deletingReview = nil
                        Task { await deleteReview(row) }
                    }
                }
            }
            .alert(
                bookDockText("删除这条想法？"),
                isPresented: Binding(
                    get: { deletingMark != nil },
                    set: { if !$0 { deletingMark = nil } }
                )
            ) {
                Button(bookDockText("删除"), role: .destructive) {
                    if let mark = deletingMark {
                        deletingMark = nil
                        Task { await performDeleteMark(mark) }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    deletingMark = nil
                }
            }
            .alert(
                bookDockText("删除这条阅读记录？"),
                isPresented: Binding(
                    get: { deletingSession != nil },
                    set: { if !$0 { deletingSession = nil } }
                )
            ) {
                Button(bookDockText("删除"), role: .destructive) {
                    if let session = deletingSession {
                        deletingSession = nil
                        Task { await performDeleteSession(session) }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    deletingSession = nil
                }
            }
            .alert(
                clearAlertTitle,
                isPresented: Binding(
                    get: { pendingClearScope != nil },
                    set: { if !$0 { pendingClearScope = nil } }
                )
            ) {
                Button(clearAlertConfirmLabel, role: .destructive) {
                    if let scope = pendingClearScope {
                        pendingClearScope = nil
                        Task { await performClearArchive(scope) }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    pendingClearScope = nil
                }
            } message: {
                Text(clearAlertMessage)
            }
    }

    private var archiveSheets: some View {
        archiveScaffold
            .sheet(isPresented: $showAddTimeSheet) {
                if let content = effectiveContent {
                    ArchiveTimeFormSheet(model: model, content: content, editing: nil) {
                        await reloadAfterMutation()
                    }
                }
            }
            .sheet(item: $editingSession) { session in
                if let content = effectiveContent {
                    ArchiveTimeFormSheet(model: model, content: content, editing: session) {
                        await reloadAfterMutation()
                    }
                }
            }
            .sheet(item: $editingMark) { mark in
                if let content = effectiveContent {
                    ArchiveNoteEditSheet(model: model, content: content, mark: mark) {
                        await reloadAfterMutation()
                    }
                }
            }
            .sheet(item: $exportedShareFile) { item in
                ArchiveActivityShareSheet(url: item.file.url) {
                    try? FileManager.default.removeItem(at: item.file.url)
                }
            }
            .sheet(item: $shareDraft) { item in
                ReaderShareSheet(source: item.source, server: model.server)
            }
            .sheet(isPresented: $showLocator) {
                if let server = model.server, let archiveID = entry.serverBookID {
                    ArchiveLocatorSheet(server: server, archiveID: archiveID, title: entry.title) {
                        await model.refreshArchive()
                        dismiss()
                    }
                }
            }
            .sheet(item: $editingReview) { edit in
                BookReviewEditorSheet(mode: edit.mode) { await reloadAfterMutation() }
            }
            .sheet(isPresented: $showExportArchiveSheet) {
                ArchiveDataExportSheet(model: model, bookEntry: entry)
            }
            .sheet(isPresented: $editingCards) {
                bookSummaryCardEditor
            }
    }

    private var archiveScaffold: some View {
        archiveScroll
            .toolbar { archiveToolbar }
            .safeAreaInset(edge: .bottom) { selectionBar }
            .onChange(of: segment) { _, newSegment in
                if newSegment != .notes {
                    selectingNotes = false
                    selectedNoteIDs.removeAll()
                }
            }
            .onAppear {
                seedDefaultExpandedMonthIfNeeded()
            }
            .onChange(of: monthHistoryGroups.first?.monthKey) { _, _ in
                seedDefaultExpandedMonthIfNeeded()
            }
            .onChange(of: model.server?.account) { _, account in
                if !entry.isDevice && account != archiveAccount { dismiss() }
            }
            .task(id: entry.id) {
                guard !isPreview else { return }
                await loadDetail()
                if let id = entry.deviceBookID, let book = try? DeviceLibrary.book(id),
                   book.format == "epub", DeviceReadingStatistics.contentWordCount(book) == nil,
                   !loadedSessions.isEmpty, await DeviceReadingStatistics.cacheEpubWordCount(book) != nil,
                   !Task.isCancelled {
                    await loadDetail()
                }
            }
    }

    private var archiveScroll: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                compactBookHeader
                Picker("", selection: $segment) {
                    ForEach(Segment.allCases) { item in
                        Text(item.label).tag(item)
                    }
                }
                .pickerStyle(.segmented)

                if let errorMessage, detail == nil && previewDetail == nil {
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
                } else if detail == nil && !isPreview {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 36)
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
        .navigationTitle(bookDockText("阅读档案"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbarRole(.editor)
        .tint(.primary)
    }

    @ToolbarContentBuilder
    private var archiveToolbar: some ToolbarContent {
        if selectingNotes && segment == .notes {
            ToolbarItemGroup(placement: .topBarTrailing) {
                let visibleIDs = filteredMarks.map(\.id)
                let allSelected = !visibleIDs.isEmpty && visibleIDs.allSatisfy { selectedNoteIDs.contains($0) }
                Button(allSelected ? bookDockText("取消全选") : bookDockText("全选")) {
                    if allSelected {
                        selectedNoteIDs.subtract(visibleIDs)
                    } else {
                        selectedNoteIDs.formUnion(visibleIDs)
                    }
                }
                .disabled(visibleIDs.isEmpty || mutating)

                Button(bookDockText("完成")) {
                    selectingNotes = false
                    selectedNoteIDs.removeAll()
                }
                .fontWeight(.semibold)
            }
        } else if segment == .sessions || effectiveContent != nil || (entry.isDevice && entry.isImported) {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    if segment == .sessions {
                        Button {
                            editingCards = true
                        } label: {
                            Label(bookDockText("编辑卡片"), systemImage: "square.grid.2x2")
                        }
                    }

                    if segment == .notes && !filteredMarks.isEmpty {
                        Button {
                            selectedNoteIDs.removeAll()
                            selectingNotes = true
                        } label: {
                            Label(bookDockText("选择笔记"), systemImage: "checkmark.circle")
                        }
                    }

                    if effectiveDetail.sourceAvailable && !entry.isImported && effectiveContent != nil {
                        Button {
                            showAddTimeSheet = true
                        } label: {
                            Label(bookDockText("补录阅读时长"), systemImage: "plus.circle")
                        }
                    }

                    Button {
                        showExportArchiveSheet = true
                    } label: {
                        Label(bookDockText("导出本书档案"), systemImage: "square.and.arrow.up")
                    }

                    if (entry.isImported || detail?.sourceAvailable == false), entry.serverBookID != nil, model.server != nil {
                        Button {
                            showLocator = true
                        } label: {
                            Label(bookDockText("关联书籍"), systemImage: "link")
                        }
                    }

                    Divider()

                    Menu {
                        Button {
                            pendingClearScope = .time
                        } label: {
                            Text(bookDockText("仅清理时长"))
                        }

                        Button {
                            pendingClearScope = .notes
                        } label: {
                            Text(bookDockText("仅清理笔记"))
                        }

                        Button(role: .destructive) {
                            pendingClearScope = .all
                        } label: {
                            Text(bookDockText("清理全部档案"))
                        }
                    } label: {
                        Label(bookDockText("清理档案"), systemImage: "trash")
                    }
                } label: {
                    Image(systemName: "ellipsis")
                }
                .accessibilityLabel(bookDockText("更多操作"))
                .disabled(mutating)
            }
        }
    }

    @ViewBuilder
    private var selectionBar: some View {
        if selectingNotes && segment == .notes {
            VStack(spacing: 0) {
                Divider()
                HStack(spacing: 14) {
                    Text(bookDockText("已选 \(selectedNoteIDs.count) 条"))
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                    Spacer()
                    Menu {
                        Button("Markdown") { performBatchExportNotes(format: .markdown) }
                        Button(bookDockText("纯文本")) { performBatchExportNotes(format: .text) }
                        Button("JSON") { performBatchExportNotes(format: .json) }
                        Button("CSV") { performBatchExportNotes(format: .csv) }
                    } label: {
                        Label(bookDockText("导出"), systemImage: "square.and.arrow.up")
                            .font(.subheadline.weight(.medium))
                    }
                    .disabled(selectedNoteIDs.isEmpty || mutating)

                    if effectiveContent != nil {
                        Button(role: .destructive) {
                            confirmingBatchDeleteNotes = true
                        } label: {
                            Label(bookDockText("删除"), systemImage: "trash")
                                .font(.subheadline.weight(.medium))
                        }
                        .disabled(selectedNoteIDs.isEmpty || mutating)
                        .confirmationDialog(
                            bookDockText("删除选中的 \(selectedNoteIDs.count) 条笔记？"),
                            isPresented: $confirmingBatchDeleteNotes,
                            titleVisibility: .visible
                        ) {
                            Button(bookDockText("删除"), role: .destructive) {
                                Task { await performBatchDeleteNotes() }
                            }
                            Button(bookDockText("取消"), role: .cancel) {}
                        }
                    }
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .background(.ultraThinMaterial)
            }
        }
    }

    private func seedDefaultExpandedMonthIfNeeded() {
        guard !initializedExpandedMonths, let latest = monthHistoryGroups.first?.monthKey else { return }
        expandedMonths = [latest]
        initializedExpandedMonths = true
    }

    private var compactBookHeader: some View {
        let bookIdentity = HStack(spacing: 14) {
            BookCoverView(book: entry.previewLibraryItem, server: model.server, compact: true, archiveCover: true, importedCoverURL: entry.coverURL)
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

                    if effectiveDetail.completions.count > 1 {
                        Text(String(format: bookDockText("已读完 %lld 次"), effectiveDetail.completions.count))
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
                        noteFilterChip(title: bookDockText("全部"), active: noteFilter == nil) {
                            noteFilter = nil
                        }
                        ForEach(ArchiveRecordKind.allCases) { kind in
                            noteFilterChip(title: kind.label, active: noteFilter == kind) {
                                noteFilter = noteFilter == kind ? nil : kind
                            }
                        }
                    }
                }

                if noteFilter == .highlight {
                    let hasHighlightSubFilter = !colors.isEmpty || !styles.isEmpty
                    Menu {
                        Menu(bookDockText("颜色")) {
                            ForEach(ReaderHighlightColor.allCases) { color in
                                Toggle(color.label, isOn: Binding(
                                    get: { colors.contains(color) },
                                    set: { if $0 { colors.insert(color) } else { colors.remove(color) } }
                                ))
                            }
                        }
                        Menu(bookDockText("样式")) {
                            ForEach(ReaderHighlightStyle.allCases) { style in
                                Toggle(style.label, isOn: Binding(
                                    get: { styles.contains(style) },
                                    set: { if $0 { styles.insert(style) } else { styles.remove(style) } }
                                ))
                            }
                        }
                        if hasHighlightSubFilter {
                            Divider()
                            Button(role: .destructive) {
                                colors.removeAll()
                                styles.removeAll()
                            } label: {
                                Label(bookDockText("清除筛选"), systemImage: "xmark.circle")
                            }
                        }
                    } label: {
                        Image(systemName: hasHighlightSubFilter
                              ? "line.3.horizontal.decrease.circle.fill"
                              : "line.3.horizontal.decrease.circle")
                            .font(.subheadline)
                            .foregroundStyle(hasHighlightSubFilter ? Color.accentColor : .secondary)
                            .frame(width: 30, height: 30)
                            .background(Color(.secondarySystemGroupedBackground), in: Circle())
                    }
                    .accessibilityLabel(bookDockText("筛选划线"))
                }

                Menu {
                    Picker(bookDockText("排序"), selection: $noteSort) {
                        ForEach(NoteSort.allCases, id: \.self) { sort in
                            Text(sort.label).tag(sort)
                        }
                    }
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "arrow.up.arrow.down")
                            .font(.caption2.weight(.semibold))
                        Text(noteSort.label)
                            .font(.caption.weight(.medium))
                            .lineLimit(1)
                    }
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 10)
                    .frame(height: 30)
                    .background(Color(.secondarySystemGroupedBackground), in: Capsule())
                }
                .accessibilityLabel(bookDockText("排序"))
                .accessibilityValue(noteSort.label)
            }
            .disabled(selectingNotes)

            if filteredMarks.isEmpty && reviewRows.isEmpty {
                ContentUnavailableView {
                    Label(bookDockText("暂无笔记与书评"), systemImage: "highlighter")
                }
            } else if noteSort.isChapter {
                LazyVStack(alignment: .leading, spacing: 18, pinnedViews: .sectionHeaders) {
                    if noteSort == .chapter {
                        ForEach(reviewRows) { noteRow($0) }
                    }
                    ForEach(chapterGroups, id: \.id) { group in
                        Section {
                            ForEach(group.items) { markCard($0) }
                        } header: {
                            Text(group.title)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.vertical, 6)
                                .background(Color(.systemGroupedBackground))
                        }
                    }
                    if noteSort == .chapterDescending {
                        ForEach(reviewRows) { noteRow($0) }
                    }
                }
            } else {
                LazyVStack(alignment: .leading, spacing: 12) {
                    ForEach(timeRows) { noteRow($0) }
                }
            }
        }
    }

    @ViewBuilder
    private func noteRow(_ row: NoteRow) -> some View {
        switch row {
        case .mark(let mark):
            markCard(mark, showChapter: true)
        case .deviceReview(let review):
            reviewCard(title: review.title, body: review.body, format: review.bodyFormat, rating: review.rating)
                .contextMenu {
                    if let content = archiveContent {
                        Button(bookDockText("编辑")) {
                            editingReview = ReviewEdit(mode: .device(content: content, existing: review))
                        }
                        Button(bookDockText("删除"), role: .destructive) { deletingReview = row }
                    }
                }
        case .instanceReview(let review):
            NavigationLink {
                DiscussionDetailView(target: .review(id: review.id), server: model.server)
            } label: {
                reviewCard(title: review.title, body: review.body, format: review.bodyFormat, rating: review.rating)
            }
            .buttonStyle(.plain)
            .contextMenu {
                if review.own, let server = model.server, let bookID = entry.serverBookID, effectiveDetail.sourceAvailable {
                    Button(bookDockText("编辑")) {
                        Task {
                            do {
                                let context = try await server.reviewContext(bookVersionID: bookID)
                                guard model.server === server else { return }
                                editingReview = ReviewEdit(mode: .server(
                                    bookVersionID: bookID, composer: context.composer, existing: review, server: server
                                ))
                            } catch { model.showError(error) }
                        }
                    }
                }
                if review.canDelete {
                    Button(bookDockText("删除"), role: .destructive) { deletingReview = row }
                }
            }
        }
    }

    private func reviewCard(title: String?, body: String?, format: ReviewBodyFormat, rating: Double?) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title.flatMap { $0.isEmpty ? nil : $0 } ?? bookDockText("书评")).font(.headline)
            if let rating { StarRatingView(rating: rating, starSize: 14) }
            if let body, !body.isEmpty {
                if format == .markdown, let markdown = try? AttributedString(markdown: body, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)) {
                    Text(markdown).font(.subheadline)
                } else {
                    Text(body).font(.subheadline)
                }
            }
        }
        .foregroundStyle(.primary)
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14))
    }

    private func deleteReview(_ row: NoteRow) async {
        guard !mutating else { return }
        mutating = true
        defer { mutating = false }
        do {
            switch row {
            case .mark: return
            case .deviceReview(let review):
                guard let content = archiveContent else { return }
                _ = try DeviceReadingRecords(content: content).saveReview(nil, expected: review)
            case .instanceReview(let review):
                guard let server = model.server else { return }
                try await server.deleteReview(review.id)
            }
            await reloadAfterMutation()
        } catch { model.showError(error) }
    }

    private func noteFilterChip(title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption.weight(.medium))
                .foregroundStyle(active ? Color(.systemBackground) : .secondary)
                .padding(.horizontal, 11)
                .frame(height: 30)
                .background(
                    active ? Color.primary : Color(.secondarySystemGroupedBackground),
                    in: Capsule()
                )
        }
        .buttonStyle(.plain)
    }

    private func markCard(_ mark: ArchiveMarkItem, showChapter: Bool = false) -> some View {
        let canJump = !selectingNotes && !isPreview && libraryItem != nil && archiveContent.flatMap { mark.navigation(in: $0.revisionID) } != nil
        let canViewIdeaDetail = !selectingNotes && !isPreview && mark.type == .note
        let canEdit = effectiveContent != nil && (mark.type == .note || mark.type == .bookmark)
        let isSelected = selectedNoteIDs.contains(mark.id)
        let bookmark = mark.type == .bookmark ? mark.bookmarkText : nil
        let title = bookmark == nil ? mark.text.trimmingCharacters(in: .whitespacesAndNewlines) : bookmark?.title
        let ideaDetailContent = Group {
            if let note = mark.note?.trimmingCharacters(in: .whitespacesAndNewlines), !note.isEmpty {
                Text(note)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                    .lineSpacing(4)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if let imgs = mark.images, !imgs.isEmpty, let content = effectiveContent {
                IdeaImageStripView(
                    images: imgs,
                    commands: AnnotationCommands(content: content, remote: model.remoteStore),
                    server: model.server,
                    thumbnailSize: 56
                )
            }
        }
        let cardBody = HStack(alignment: .top, spacing: 12) {
            if selectingNotes {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isSelected ? Color.primary : Color.secondary.opacity(0.6))
                    .padding(.top, 2)
            }

            VStack(alignment: .leading, spacing: 10) {
                if showChapter, let chapter = mark.chapter, !chapter.isEmpty {
                    Text(chapter)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.tertiary)
                }

                if let bookmark {
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: "bookmark.fill")
                            .font(.subheadline)
                            .foregroundStyle(.blue)
                            .padding(.top, 2)

                        VStack(alignment: .leading, spacing: 5) {
                            let heading = (bookmark.title?.isEmpty == false ? bookmark.title : nil)
                                ?? (bookmark.excerpt == nil ? (mark.chapter ?? mark.type.label) : nil)
                            if let heading {
                                Text(heading)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(2)
                            }
                            if let excerpt = bookmark.excerpt {
                                Text(excerpt)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineSpacing(3)
                                    .lineLimit(3)
                            }
                        }
                    }
                } else if mark.type == .note {
                    VStack(alignment: .leading, spacing: 8) {
                        if canViewIdeaDetail {
                            NavigationLink {
                                DiscussionDetailView(
                                    target: (!entry.isDevice && model.server != nil)
                                        ? .idea(id: mark.id, revisionID: archiveContent?.revisionID)
                                        : .localIdea(mark.asReaderMark),
                                    server: !entry.isDevice ? model.server : nil,
                                    annotationCommands: effectiveContent.map { AnnotationCommands(content: $0, remote: model.remoteStore) }
                                )
                            } label: {
                                VStack(alignment: .leading, spacing: 8) {
                                    ideaDetailContent
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        } else {
                            ideaDetailContent
                        }

                        if let title, !title.isEmpty {
                            let excerptView = HStack(alignment: .top, spacing: 8) {
                                RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                                    .fill(markAccentColor(mark))
                                    .frame(width: 2.5)
                                Text(title)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineSpacing(4)
                                    .lineLimit(3)
                            }
                            .padding(10)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(Color(.systemGroupedBackground), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                            .contentShape(Rectangle())

                            if canViewIdeaDetail && canJump {
                                Button {
                                    if let book = libraryItem {
                                        model.openBook(book, archiveMark: mark)
                                    }
                                } label: {
                                    excerptView
                                }
                                .buttonStyle(.plain)
                            } else {
                                excerptView
                            }
                        }
                    }
                } else {
                    HStack(alignment: .top, spacing: 10) {
                        RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                            .fill(markAccentColor(mark))
                            .frame(width: 2.5)

                        VStack(alignment: .leading, spacing: 8) {
                            if let title, !title.isEmpty {
                                Text(title)
                                    .font(.subheadline)
                                    .foregroundStyle(.primary)
                                    .lineSpacing(5)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            ideaDetailContent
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
                }
            }
        }
        .padding(14)
        .background(
            isSelected && selectingNotes
                ? Color.primary.opacity(0.06)
                : Color(.secondarySystemGroupedBackground),
            in: RoundedRectangle(cornerRadius: 14, style: .continuous)
        )
        .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

        return Group {
            if selectingNotes {
                Button {
                    if isSelected {
                        selectedNoteIDs.remove(mark.id)
                    } else {
                        selectedNoteIDs.insert(mark.id)
                    }
                } label: {
                    cardBody
                }
                .buttonStyle(.plain)
            } else if canJump && !canViewIdeaDetail {
                Button {
                    if let book = libraryItem {
                        model.openBook(book, archiveMark: mark)
                    }
                } label: {
                    cardBody
                }
                .buttonStyle(.plain)
            } else {
                cardBody
            }
        }
        .contextMenu {
            if !selectingNotes {
                if canJump {
                    Button {
                        if let book = libraryItem {
                            model.openBook(book, archiveMark: mark)
                        }
                    } label: {
                        Label(bookDockText("跳转原文"), systemImage: "book.pages")
                    }
                }

                Button {
                    let payload = bookmark?.copyText ?? [mark.text, mark.note]
                        .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
                        .filter { !$0.isEmpty }
                        .joined(separator: "\n\n")
                    UIPasteboard.general.string = payload
                    model.showToast(.info, bookDockText("已复制"))
                } label: {
                    Label(bookDockText("复制"), systemImage: "doc.on.doc")
                }

                if bookmark?.copyText != nil || !mark.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                   mark.note?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false {
                    Button {
                        shareDraft = ShareArchiveDraft(source: ReaderShareSource(
                            title: entry.title,
                            chapter: mark.chapter,
                            excerpt: bookmark?.excerpt ?? mark.text,
                            note: mark.type == .note ? mark.note : nil
                        ))
                    } label: {
                        Label(bookDockText("分享"), systemImage: "square.and.arrow.up")
                    }
                }

                if canEdit {
                    Button {
                        editingMark = mark
                    } label: {
                        Label(bookDockText("编辑"), systemImage: "pencil")
                    }
                }

                if effectiveContent != nil {
                    Divider()
                    Button(role: .destructive) {
                        if mark.type == .note {
                            deletingMark = mark
                        } else {
                            Task { await performDeleteMark(mark) }
                        }
                    } label: {
                        Label(bookDockText("删除"), systemImage: "trash")
                    }
                }
            }
        }
    }

    private var sessionsContent: some View {
        let preferences = model.appPreferences
        let cards = preferences.bookSummaryCardOrder.filter { preferences.enabledBookSummaryCards.contains($0) }

        return VStack(alignment: .leading, spacing: 16) {
            ArchiveMetricGrid(items: cards) { card in
                bookSummaryCard(card)
            }

            if effectiveDetail.referenceDurationSeconds > 0 {
                Text(bookDockText("参考时长 \(formatArchiveDuration(effectiveDetail.referenceDurationSeconds))"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 4)
            }

            if !effectiveDetail.daily.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    Text(bookDockText("阅读趋势"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 4)

                    bookDailyTrendCard(effectiveDetail.daily)
                }
            }

            if monthHistoryGroups.isEmpty {
                VStack(spacing: 12) {
                    Image(systemName: "clock")
                        .font(.title3)
                        .foregroundStyle(.tertiary)
                    Text(bookDockText("暂无阅读时长记录"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    if !isPreview, effectiveDetail.sourceAvailable, !entry.isImported, archiveContent != nil {
                        Button(bookDockText("补录阅读时长")) {
                            showAddTimeSheet = true
                        }
                        .buttonStyle(.bordered)
                        .font(.subheadline)
                    }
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

                    if !isPreview, nextSessionCursor != nil {
                        Group {
                            if let loadMoreError {
                                HStack(spacing: 8) {
                                    Text(loadMoreError)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                    Button(bookDockText("重试")) {
                                        Task { await loadMoreSessions() }
                                    }
                                    .font(.caption.weight(.medium))
                                }
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                            } else {
                                HStack {
                                    Spacer()
                                    ProgressView()
                                    Spacer()
                                }
                                .padding(.vertical, 12)
                                .onAppear {
                                    Task { await loadMoreSessions() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private func bookSummaryCard(_ card: BookSummaryCard) -> some View {
        let totalSeconds = effectiveDetail.totalSeconds
        let days = effectiveDetail.readingDays
        let dailyAverage = days > 0 ? totalSeconds / days : 0
        let (icon, accent): (String, Color) = {
            switch card {
            case .duration: return ("clock.fill", ArchiveTheme.chartAccent)
            case .days: return ("calendar", ArchiveTheme.amberAccent)
            case .average: return ("chart.line.uptrend.xyaxis", ArchiveTheme.chartAccent)
            case .peak: return ("flame.fill", ArchiveTheme.indigoAccent)
            case .words: return ("text.alignleft", ArchiveTheme.plumAccent)
            case .streak: return ("bolt.fill", ArchiveTheme.indigoAccent)
            }
        }()

        return ArchiveMetricTile(label: card.label, icon: icon, accent: accent) {
            VStack(alignment: .leading, spacing: 3) {
                switch card {
                case .duration:
                    ArchiveDurationHeroText(seconds: totalSeconds, numberSize: 22, unitSize: 12)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                case .days:
                    ArchiveMetricNumberUnit(number: "\(days)", unit: bookDockText("天"))
                case .average:
                    if days > 0 {
                        ArchiveDurationHeroText(seconds: dailyAverage, numberSize: 22, unitSize: 12)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    } else {
                        Text("—")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .foregroundStyle(.secondary)
                    }
                case .peak:
                    if let best = peakDay {
                        ArchiveDurationHeroText(seconds: best.durationSeconds, numberSize: 22, unitSize: 12)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    } else {
                        Text("—")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .foregroundStyle(.secondary)
                    }
                case .words:
                    if let words = effectiveDetail.totalWordsRead, words > 0 {
                        ArchiveWordMetricHero(words: words, numberSize: 22, unitSize: 12)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    } else {
                        Text("—")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .foregroundStyle(.secondary)
                    }
                case .streak:
                    ArchiveMetricNumberUnit(number: "\(longestStreak(in: effectiveDetail.daily))", unit: bookDockText("天"))
                }
            }
        }
    }

    private func longestStreak(in daily: [BookDockServer.ReadingDailyItem]) -> Int {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd"
        formatter.locale = Locale(identifier: "en_US_POSIX")
        let dates = daily.filter { $0.durationSeconds >= 60 }.compactMap { formatter.date(from: $0.date) }.sorted()
        guard !dates.isEmpty else { return 0 }
        let calendar = Calendar.current
        var best = 1
        var current = 1
        for idx in 1..<dates.count {
            let diff = calendar.dateComponents([.day], from: calendar.startOfDay(for: dates[idx - 1]), to: calendar.startOfDay(for: dates[idx])).day ?? 0
            if diff == 1 {
                current += 1
                best = max(best, current)
            } else if diff > 1 {
                current = 1
            }
        }
        return best
    }

    private var bookSummaryCardEditor: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(model.appPreferences.bookSummaryCardOrder) { card in
                        Toggle(card.label, isOn: Binding(
                            get: { model.appPreferences.enabledBookSummaryCards.contains(card) },
                            set: { enabled in
                                if enabled {
                                    model.appPreferences.enabledBookSummaryCards.insert(card)
                                } else if model.appPreferences.enabledBookSummaryCards.count > 1 {
                                    model.appPreferences.enabledBookSummaryCards.remove(card)
                                }
                            }
                        ))
                    }
                    .onMove { model.appPreferences.bookSummaryCardOrder.move(fromOffsets: $0, toOffset: $1) }
                }

                Section {
                    Button(bookDockText("恢复默认")) {
                        model.appPreferences.bookSummaryCardOrder = BookSummaryCard.defaultOrder
                        model.appPreferences.enabledBookSummaryCards = BookSummaryCard.defaults
                    }
                }
            }
            .environment(\.editMode, .constant(.active))
            .navigationTitle(bookDockText("编辑卡片"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(bookDockText("完成")) { editingCards = false } }
        }
    }

    private func bookDailyTrendCard(_ items: [BookDockServer.ReadingDailyItem]) -> some View {
        let grouped = Dictionary(grouping: items, by: \.date)
        let buckets = grouped.keys.sorted().map { key in
            BookTrendBucket(id: key, label: shortDateLabel(key),
                            value: trendMetric.value(in: grouped[key] ?? []))
        }
        let rawMax = max(1, buckets.compactMap(\.value).max() ?? 1)
        let yUpper = trendMetric == .time ? niceBookAxisUpperMinutes(rawMax) : ceil(rawMax / 3) * 3
        let yTicks = stride(from: 0.0, through: yUpper, by: yUpper / 3).map { $0 }
        let selectedBucket = buckets.first { $0.id == selectedTrendDate }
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

        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                if let bucket = selectedBucket {
                    Text("\(bucket.label) · \(bucket.value.map(trendMetric.format) ?? "—")")
                        .font(.caption.weight(.medium).monospacedDigit())
                        .foregroundStyle(ArchiveTheme.chartAccent)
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
                        selectedTrendDate = nil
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
                                selectedTrendDate == nil || selectedTrendDate == item.id ? 0.85 : 0.24
                            ))
                            .cornerRadius(3.5)
                    }
                }
                .chartXScale(domain: buckets.map(\.id))
                .modifier(ScrollableChartModifier(enabled: isScrollable, visibleLength: visibleDays, initialX: buckets.last?.id ?? ""))
                .chartOverlay { proxy in
                    GeometryReader { geometry in
                        Rectangle()
                            .fill(.clear)
                            .contentShape(Rectangle())
                            .onTapGesture { location in
                                guard let plotFrame = proxy.plotFrame else {
                                    withAnimation(.easeInOut(duration: 0.16)) { selectedTrendDate = nil }
                                    return
                                }
                                let frame = geometry[plotFrame]
                                let xInPlot = location.x - frame.origin.x
                                if xInPlot >= 0, xInPlot <= frame.width,
                                   let date = proxy.value(atX: xInPlot, as: String.self) {
                                    withAnimation(.easeInOut(duration: 0.16)) {
                                        selectedTrendDate = selectedTrendDate == date ? nil : date
                                    }
                                } else if selectedTrendDate != nil {
                                    withAnimation(.easeInOut(duration: 0.16)) { selectedTrendDate = nil }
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
                                Text(trendMetric == .time ? formatBookAxisMinutes(amount) : trendMetric.format(amount))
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

        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                Text(formatDayOfMonth(day.date))
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .foregroundStyle(.secondary)
                    .frame(width: 34, alignment: .leading)

                Text(formatArchiveDuration(day.durationSeconds))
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
            .contentShape(Rectangle())
            .onTapGesture {
                guard effectiveContent != nil, day.sessions.count == 1, let single = day.sessions.first,
                      canEditSession(single) else { return }
                editingSession = single
            }
            .contextMenu {
                if effectiveContent != nil, day.sessions.count == 1, let single = day.sessions.first {
                    sessionContextMenu(single)
                }
            }

            if day.sessions.count > 1 {
                VStack(alignment: .leading, spacing: 2) {
                    ForEach(day.sessions) { session in
                        Group {
                            if effectiveContent != nil, canEditSession(session) {
                                Button {
                                    editingSession = session
                                } label: {
                                    ReadingHistorySessionRow(session: session)
                                }
                                .buttonStyle(.plain)
                            } else {
                                ReadingHistorySessionRow(session: session)
                            }
                        }
                        .padding(.horizontal, 8)
                        .contextMenu {
                            if effectiveContent != nil {
                                sessionContextMenu(session)
                            }
                        }
                    }
                }
                .padding(.leading, 38)
            }
        }
    }

    @ViewBuilder
    private func sessionContextMenu(_ session: ReaderTime) -> some View {
        if canEditSession(session) {
            Button {
                editingSession = session
            } label: {
                Label(bookDockText("编辑"), systemImage: "pencil")
            }
        }

        Button(role: .destructive) {
            deletingSession = session
        } label: {
            Label(bookDockText("删除"), systemImage: "trash")
        }
    }

    private func niceBookAxisUpperMinutes(_ rawMax: Double) -> Double {
        [3, 6, 15, 30, 60, 120, 180].first { $0 >= rawMax }
            ?? ceil(rawMax / 180) * 180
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

    private var clearAlertTitle: String {
        switch pendingClearScope {
        case .time: return bookDockText("删除本书阅读时长")
        case .notes: return bookDockText("删除本书阅读笔记")
        case .all, .none: return bookDockText("删除本书阅读档案")
        }
    }

    private var clearAlertConfirmLabel: String {
        switch pendingClearScope {
        case .time: return bookDockText("删除时长")
        case .notes: return bookDockText("删除笔记")
        case .all, .none: return bookDockText("删除档案")
        }
    }

    private var clearAlertMessage: String {
        switch pendingClearScope {
        case .time:
            return bookDockText("确定永久删除本书的阅读时长与统计数据吗？笔记与阅读位置会保留，此操作无法撤销。")
        case .notes:
            return bookDockText("确定永久删除本书所有时间的笔记与书评吗？阅读时长与阅读位置会保留，此操作无法撤销。")
        case .all, .none:
            return bookDockText("确定永久删除本书的全部阅读时长、统计、笔记与书评吗？书库书籍与阅读位置会保留，此操作无法撤销。")
        }
    }

    private func loadDetail() async {
        guard entry.isDevice || model.server?.account == archiveAccount else { return }
        loading = true
        errorMessage = nil
        defer { loading = false }
        do {
            let loaded = try await model.loadArchiveDetail(for: entry)
            guard !Task.isCancelled, entry.isDevice || model.server?.account == archiveAccount else { return }
            detail = loaded
            loadedSessions = loaded.sessions
            nextSessionCursor = loaded.nextSessionCursor
            loadMoreError = nil
            if loaded.sourceAvailable, let id = entry.serverBookID, let server = model.server {
                if let fetched = try? await server.archiveChapters(bookID: id),
                   model.server === server, server.account == archiveAccount, !Task.isCancelled {
                    chapters = fetched
                }
            }
        } catch {
            guard !Task.isCancelled, entry.isDevice || model.server?.account == archiveAccount else { return }
            if (error as? ServerError)?.deniesAccess == true {
                detail = nil
                loadedSessions = []
                nextSessionCursor = nil
                chapters = []
            }
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func reloadAfterMutation() async {
        await loadDetail()
        await model.refreshArchive()
    }

    private func loadMoreSessions() async {
        guard !loadingMoreSessions, let cursor = nextSessionCursor, let content = archiveContent,
              let server = model.server else { return }
        loadingMoreSessions = true
        loadMoreError = nil
        defer { loadingMoreSessions = false }
        do {
            let page = try await server.archiveSessions(for: content, cursor: cursor)
            let existingIDs = Set(loadedSessions.map(\.id))
            let appended = page.items.filter { !existingIDs.contains($0.id) }
            loadedSessions.append(contentsOf: appended)
            nextSessionCursor = page.nextCursor
        } catch {
            loadMoreError = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func performDeleteMark(_ mark: ArchiveMarkItem) async {
        guard let content = archiveContent, !mutating else { return }
        mutating = true
        defer { mutating = false }
        do {
            switch content {
            case .server:
                guard let server = model.server else { throw ServerError.status(401) }
                let receipt = try await server.deleteMark(mark.id, content: content)
                if let receipt {
                    undoManager?.registerUndo(withTarget: model) { targetModel in
                        Task { @MainActor in
                            guard targetModel.server === server else { return }
                            do {
                                try await server.undoCatalogMutation(receipt)
                                targetModel.showToast(.info, bookDockText("已撤销删除"))
                                await self.reloadAfterMutation()
                            } catch {
                                targetModel.showError(error)
                            }
                        }
                    }
                    undoManager?.setActionName(bookDockText("删除"))
                }
            case .device:
                let deletion = try AnnotationCommands(content: content).delete(mark.id)
                undoManager?.registerUndo(withTarget: model) { targetModel in
                    Task { @MainActor in
                        do {
                            try AnnotationCommands(content: content).undo(deletion)
                            targetModel.showToast(.info, bookDockText("已撤销删除"))
                            await self.reloadAfterMutation()
                        } catch {
                            targetModel.showError(error)
                        }
                    }
                }
                undoManager?.setActionName(bookDockText("删除"))
            }
            await reloadAfterMutation()
        } catch {
            model.showError(error)
        }
    }

    private func performDeleteSession(_ session: ReaderTime) async {
        guard let content = archiveContent, !mutating else { return }
        mutating = true
        defer { mutating = false }
        do {
            try await ArchiveCommands.deleteTime(session.id, content: content, server: model.server)
            await reloadAfterMutation()
        } catch {
            model.showError(error)
        }
    }

    private func performClearArchive(_ scope: ArchiveScope) async {
        guard !mutating else { return }
        mutating = true
        defer { mutating = false }
        do {
            let remaining: Bool
            if entry.isDevice && entry.isImported {
                remaining = try model.clearDeviceHistory(entry, scope: scope)
            } else if let content = archiveContent {
                remaining = try await ArchiveCommands.clear(scope, content: content, server: model.server)
            } else {
                throw ReaderServiceError.unavailable
            }
            await model.refreshArchive()
            if remaining { await loadDetail() } else { dismiss() }
        } catch {
            model.showError(error)
        }
    }

    private func performBatchDeleteNotes() async {
        guard let content = archiveContent, !selectedNoteIDs.isEmpty, !mutating else { return }
        let ids = Array(selectedNoteIDs)
        mutating = true
        defer { mutating = false }
        do {
            let receipt = try await ArchiveCommands.batchDeleteNotes(ids, content: content, server: model.server)
            if let serverUndo = receipt.undo, let server = model.server {
                undoManager?.registerUndo(withTarget: model) { targetModel in
                    Task { @MainActor in
                        guard targetModel.server === server else { return }
                        do {
                            try await server.undoCatalogMutation(serverUndo)
                            targetModel.showToast(.info, bookDockText("已撤销删除"))
                            await self.reloadAfterMutation()
                        } catch {
                            targetModel.showError(error)
                        }
                    }
                }
                undoManager?.setActionName(bookDockText("删除"))
            } else if let deviceUndo = receipt.deviceAnnotationUndo {
                undoManager?.registerUndo(withTarget: model) { targetModel in
                    Task { @MainActor in
                        do {
                            try AnnotationCommands(content: content).undo(deviceUndo)
                            targetModel.showToast(.info, bookDockText("已撤销删除"))
                            await self.reloadAfterMutation()
                        } catch {
                            targetModel.showError(error)
                        }
                    }
                }
                undoManager?.setActionName(bookDockText("删除"))
            }

            if let failed = receipt.instance?.failed, failed > 0 {
                model.showToast(.error, bookDockText("部分笔记删除失败"))
            } else {
                selectedNoteIDs.removeAll()
                selectingNotes = false
            }
            await reloadAfterMutation()
        } catch {
            model.showError(error)
        }
    }

    private func performBatchExportNotes(format: ArchiveExportFormat) {
        let selected = filteredMarks.filter { selectedNoteIDs.contains($0.id) }.map { item in
            ReaderMark(
                id: item.id,
                type: item.type,
                cfiRange: item.cfiRange,
                cfiAnchor: item.cfiAnchor,
                text: item.text,
                note: item.note,
                chapter: item.chapter,
                style: item.style,
                color: item.color,
                revisionId: item.revisionID,
                locationAvailable: item.locationAvailable,
                createdAt: item.createdAt,
                updatedAt: item.createdAt,
                images: item.images,
                contextText: item.contextText,
                chapterHref: item.chapterHref
            )
        }
        guard !selected.isEmpty else { return }
        do {
            let file = try ArchiveCommands.exportNotes(selected, bookTitle: entry.title, format: format)
            exportedShareFile = ShareableCatalogFile(file: file)
        } catch {
            model.showError(error)
        }
    }
}

private struct ShareableCatalogFile: Identifiable {
    let file: CatalogFile
    var id: URL { file.url }
}

private struct ArchiveActivityShareSheet: UIViewControllerRepresentable {
    let url: URL
    let onDismissed: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            onDismissed()
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

private struct ArchiveNoteEditSheet: View {
    let model: AppModel
    let content: ReadingContent
    let mark: ArchiveMarkItem
    let onSaved: () async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var draftText: String
    @State private var saving = false
    @State private var errorMessage: String?

    init(model: AppModel, content: ReadingContent, mark: ArchiveMarkItem, onSaved: @escaping () async -> Void) {
        self.model = model
        self.content = content
        self.mark = mark
        self.onSaved = onSaved
        _draftText = State(initialValue: mark.type == .note ? (mark.note ?? "") : mark.text)
    }

    var body: some View {
        NavigationStack {
            Form {
                if mark.type == .note {
                    let quote = mark.text.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !quote.isEmpty {
                        Section(bookDockText("原文摘录")) {
                            Text(quote)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                    }

                    Section(bookDockText("想法内容")) {
                        TextEditor(text: $draftText)
                            .frame(minHeight: 140)
                    }
                } else {
                    Section(bookDockText("书签名称")) {
                        TextField(bookDockText("输入书签名称"), text: $draftText)
                    }
                    if let excerpt = mark.contextText, !excerpt.isEmpty {
                        Section(bookDockText("原文摘录")) {
                            Text(excerpt)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(mark.type == .note ? bookDockText("编辑想法") : bookDockText("编辑书签"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        Task { await save() }
                    }
                    .fontWeight(.semibold)
                    .tint(.blue)
                    .disabled(saving)
                }
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(Color(.systemGroupedBackground))
    }

    private func save() async {
        saving = true
        errorMessage = nil
        defer { saving = false }
        let updated = ReaderMark(
            id: mark.id,
            type: mark.type,
            cfiRange: mark.cfiRange,
            cfiAnchor: mark.cfiAnchor,
            text: mark.type == .bookmark ? draftText.trimmingCharacters(in: .whitespacesAndNewlines) : mark.text,
            note: mark.type == .note ? draftText : mark.note,
            chapter: mark.chapter,
            style: mark.style,
            color: mark.color,
            revisionId: mark.revisionID,
            locationAvailable: mark.locationAvailable,
            createdAt: mark.createdAt,
            updatedAt: AutomaticReadingTimer.now,
            images: mark.images,
            contextText: mark.contextText,
            chapterHref: mark.chapterHref
        )
        do {
            try await ArchiveCommands.editNote(updated, content: content, server: model.server)
            dismiss()
            await onSaved()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}

struct ArchiveTimeFormSheet: View {
    private enum Mode {
        case archiveCreate(model: AppModel, content: ReadingContent, onSaved: () async -> Void)
        case archiveEdit(model: AppModel, content: ReadingContent, editing: ReaderTime, onSaved: () async -> Void)
        case manualConfirm(session: ReaderTime, onSave: (ReaderTime) -> Void, onDiscard: () -> Void)
    }

    private struct ManualBaseline {
        let dateStr: String
        let hours: Int
        let minutes: Int
        let recordStartTime: Bool
        let startHourMinute: String
        let startPercentText: String
        let endPercentText: String
    }

    private let mode: Mode
    private let manualBaseline: ManualBaseline?

    @Environment(\.dismiss) private var dismiss
    @State private var dateValue: Date
    @State private var hours: Int
    @State private var minutes: Int
    @State private var recordStartTime: Bool
    @State private var startPercentText: String
    @State private var endPercentText: String
    @State private var markFinished = false
    @State private var conflictingIDs: [String] = []
    @State private var replaceOverlaps = false
    @State private var submission: (fingerprint: String, requestID: String)?
    @State private var saving = false
    @State private var errorMessage: String?

    private let presets = [15, 30, 60, 120]

    init(model: AppModel, content: ReadingContent, editing: ReaderTime?, onSaved: @escaping () async -> Void) {
        if let editing {
            self.mode = .archiveEdit(model: model, content: content, editing: editing, onSaved: onSaved)
        } else {
            self.mode = .archiveCreate(model: model, content: content, onSaved: onSaved)
        }
        self.manualBaseline = nil

        let initialDate: Date = {
            if let ms = editing?.startedAt {
                return Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
            }
            if let editing, let parsed = Self.parseDate(editing.date) {
                return parsed
            }
            return .now
        }()
        let totalMins = editing.map { max(1, Int((Double($0.durationSeconds) / 60.0).rounded())) } ?? 30
        let initialHours = min(24, totalMins / 60)
        let initialMinutes = initialHours == 24 ? 0 : totalMins % 60
        let hasStart = editing?.startedAt != nil

        _dateValue = State(initialValue: initialDate)
        _hours = State(initialValue: initialHours)
        _minutes = State(initialValue: initialMinutes)
        _recordStartTime = State(initialValue: hasStart)
        _startPercentText = State(initialValue: Self.formatPercent(editing?.startFraction))
        _endPercentText = State(initialValue: Self.formatPercent(editing?.endFraction))
    }

    init(manualSession: ReaderTime, onSave: @escaping (ReaderTime) -> Void, onDiscard: @escaping () -> Void) {
        self.mode = .manualConfirm(session: manualSession, onSave: onSave, onDiscard: onDiscard)

        let initialDate: Date = {
            if let ms = manualSession.startedAt {
                return Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
            }
            return Self.parseDate(manualSession.date) ?? .now
        }()
        let totalMins = max(1, Int((Double(manualSession.durationSeconds) / 60.0).rounded()))
        let initialHours = min(24, totalMins / 60)
        let initialMinutes = initialHours == 24 ? 0 : totalMins % 60
        let hasStart = manualSession.startedAt != nil
        let initialStartPct = Self.formatPercent(manualSession.startFraction)
        let initialEndPct = Self.formatPercent(manualSession.endFraction)

        self.manualBaseline = ManualBaseline(
            dateStr: Self.formatDate(initialDate, in: .current),
            hours: initialHours,
            minutes: initialMinutes,
            recordStartTime: hasStart,
            startHourMinute: Self.formatHourMinute(initialDate, in: .current),
            startPercentText: initialStartPct,
            endPercentText: initialEndPct
        )

        _dateValue = State(initialValue: initialDate)
        _hours = State(initialValue: initialHours)
        _minutes = State(initialValue: initialMinutes)
        _recordStartTime = State(initialValue: hasStart)
        _startPercentText = State(initialValue: initialStartPct)
        _endPercentText = State(initialValue: initialEndPct)
    }

    private var totalSeconds: Int {
        hours * 3600 + minutes * 60
    }

    private var isValidDuration: Bool {
        (60...86_400).contains(totalSeconds)
    }

    private var isManualConfirm: Bool {
        if case .manualConfirm = mode { return true }
        return false
    }

    private var isArchiveCreate: Bool {
        if case .archiveCreate = mode { return true }
        return false
    }

    private var isUntouchedManual: Bool {
        guard let manualBaseline else { return false }
        let sameDate = Self.formatDate(dateValue, in: .current) == manualBaseline.dateStr
        let sameDuration = hours == manualBaseline.hours && minutes == manualBaseline.minutes
        let sameStartToggle = recordStartTime == manualBaseline.recordStartTime
        let sameStartTime = !recordStartTime || Self.formatHourMinute(dateValue, in: .current) == manualBaseline.startHourMinute
        let sameProgress = startPercentText.trimmingCharacters(in: .whitespacesAndNewlines) == manualBaseline.startPercentText
            && endPercentText.trimmingCharacters(in: .whitespacesAndNewlines) == manualBaseline.endPercentText
        return sameDate && sameDuration && sameStartToggle && sameStartTime && sameProgress
    }

    private var canSave: Bool {
        isUntouchedManual || isValidDuration
    }

    private var sheetTitle: String {
        switch mode {
        case .archiveCreate: return bookDockText("补录阅读时长")
        case .archiveEdit: return bookDockText("编辑阅读时长")
        case .manualConfirm: return bookDockText("保存本次阅读")
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    VStack(spacing: 4) {
                        HStack(spacing: 8) {
                            ForEach(presets, id: \.self) { preset in
                                let selected = (hours * 60 + minutes) == preset
                                Button {
                                    hours = preset / 60
                                    minutes = preset % 60
                                } label: {
                                    Text(preset < 60 ? bookDockText("\(preset)分") : bookDockText("\(preset / 60)小时"))
                                        .font(.subheadline.weight(.medium))
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .background(
                                            selected
                                                ? Color.primary
                                                : Color(.tertiarySystemFill),
                                            in: Capsule()
                                        )
                                        .foregroundStyle(selected ? Color(.systemBackground) : .primary)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.top, 2)

                        HStack(spacing: 0) {
                            Picker(bookDockText("小时"), selection: $hours) {
                                ForEach(0...24, id: \.self) { value in
                                    Text("\(value) \(bookDockText("小时"))")
                                        .tag(value)
                                }
                            }
                            .pickerStyle(.wheel)
                            .labelsHidden()
                            .frame(maxWidth: .infinity)
                            .clipped()

                            Picker(bookDockText("分钟"), selection: $minutes) {
                                ForEach(0...59, id: \.self) { value in
                                    Text("\(value) \(bookDockText("分钟"))")
                                        .tag(value)
                                }
                            }
                            .pickerStyle(.wheel)
                            .labelsHidden()
                            .frame(maxWidth: .infinity)
                            .clipped()
                        }
                        .frame(height: 150)
                        .mask(
                            LinearGradient(
                                stops: [
                                    .init(color: .clear, location: 0),
                                    .init(color: .black, location: 0.14),
                                    .init(color: .black, location: 0.86),
                                    .init(color: .clear, location: 1)
                                ],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                        .onChange(of: hours) { _, newHours in
                            if newHours == 24 { minutes = 0 }
                        }
                        .onChange(of: minutes) { _, newMinutes in
                            if hours == 24 && newMinutes != 0 { minutes = 0 }
                        }
                    }
                } header: {
                    Text(bookDockText("阅读时长"))
                } footer: {
                    if case let .manualConfirm(session, _, _) = mode, isUntouchedManual, session.durationSeconds < 60 {
                        Text(bookDockText("本次计时 \(session.durationSeconds) 秒，直接保存将保留精确秒数。"))
                    }
                }

                Section {
                    DatePicker(
                        bookDockText("阅读时间"),
                        selection: $dateValue,
                        displayedComponents: recordStartTime ? [.date, .hourAndMinute] : .date
                    )
                    Toggle(bookDockText("记录开始时间"), isOn: $recordStartTime.animation(.easeInOut(duration: 0.2)))
                        .tint(nil as Color?)
                }

                Section(bookDockText("阅读进度")) {
                    HStack(spacing: 12) {
                        HStack(spacing: 8) {
                            Text(bookDockText("起始"))
                                .font(.body)
                                .foregroundStyle(.primary)
                            Spacer(minLength: 4)
                            HStack(spacing: 3) {
                                TextField("—", text: $startPercentText)
                                    .keyboardType(.decimalPad)
                                    .multilineTextAlignment(.trailing)
                                    .monospacedDigit()
                                    .frame(width: 40)
                                Text("%")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                    .fixedSize()
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(Color(.tertiarySystemFill), in: Capsule())
                        }

                        HStack(spacing: 8) {
                            Text(bookDockText("结束"))
                                .font(.body)
                                .foregroundStyle(.primary)
                            Spacer(minLength: 4)
                            HStack(spacing: 3) {
                                TextField("—", text: $endPercentText)
                                    .keyboardType(.decimalPad)
                                    .multilineTextAlignment(.trailing)
                                    .monospacedDigit()
                                    .frame(width: 40)
                                Text("%")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                    .fixedSize()
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(Color(.tertiarySystemFill), in: Capsule())
                        }
                    }

                    if isArchiveCreate {
                        Toggle(bookDockText("同时标记为已读完"), isOn: $markFinished)
                            .tint(nil as Color?)
                    }
                }

                if !conflictingIDs.isEmpty && isArchiveCreate {
                    Section {
                        Toggle(bookDockText("替换重叠记录"), isOn: $replaceOverlaps)
                            .tint(.orange)
                    } footer: {
                        Text(bookDockText("所选时间段与本书已有记录重叠。开启后将替换重叠记录并保存。"))
                    }
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(sheetTitle)
            .navigationBarTitleDisplayMode(.inline)
            .onChange(of: dateValue) { _, _ in clearConflicts() }
            .onChange(of: hours) { _, _ in clearConflicts() }
            .onChange(of: minutes) { _, _ in clearConflicts() }
            .onChange(of: recordStartTime) { _, _ in clearConflicts() }
            .onChange(of: startPercentText) { _, _ in clearConflicts() }
            .onChange(of: endPercentText) { _, _ in clearConflicts() }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(isManualConfirm ? bookDockText("放弃") : bookDockText("取消"), role: isManualConfirm ? .destructive : nil) {
                        if case let .manualConfirm(_, _, onDiscard) = mode {
                            onDiscard()
                        }
                        dismiss()
                    }
                    .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        Task { await save() }
                    }
                    .fontWeight(.semibold)
                    .tint(.blue)
                    .disabled(saving || !canSave)
                }
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(Color(.systemGroupedBackground))
    }

    private func clearConflicts() {
        conflictingIDs = []
        replaceOverlaps = false
    }

    private func save() async {
        saving = true
        errorMessage = nil
        defer { saving = false }

        let zone = TimeZone.current
        let dateStr = Self.formatDate(dateValue, in: zone)
        let startedAtMs: Int? = {
            guard recordStartTime else { return nil }
            var cal = Calendar(identifier: .gregorian)
            cal.timeZone = zone
            let comps = cal.dateComponents([.year, .month, .day, .hour, .minute], from: dateValue)
            var merged = DateComponents()
            merged.year = comps.year
            merged.month = comps.month
            merged.day = comps.day
            merged.hour = comps.hour
            merged.minute = comps.minute
            merged.second = 0
            return cal.date(from: merged).map { Int($0.timeIntervalSince1970 * 1000) }
        }()

        let parsedProgress: (start: Double?, end: Double?)
        do {
            parsedProgress = try parseProgressRange()
        } catch let validationError as ProgressValidationError {
            errorMessage = validationError.message
            return
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
            return
        }

        switch mode {
        case let .manualConfirm(session, onSave, _):
            if isUntouchedManual {
                onSave(session)
            } else {
                let updated = ReaderTime(
                    id: session.id,
                    startedAt: startedAtMs,
                    endedAt: startedAtMs.map { $0 + totalSeconds * 1000 },
                    durationSeconds: totalSeconds,
                    date: dateStr,
                    timezone: zone.identifier,
                    source: session.source ?? "manual",
                    revisionId: session.revisionId,
                    startFraction: parsedProgress.start,
                    endFraction: parsedProgress.end
                )
                onSave(updated)
            }
            dismiss()

        case let .archiveEdit(model, content, editing, onSaved):
            let input = ArchiveTimeInput(
                date: dateStr,
                durationSeconds: totalSeconds,
                startedAt: startedAtMs,
                timezone: zone.identifier,
                replaceSessionIDs: [],
                startFraction: parsedProgress.start,
                endFraction: parsedProgress.end
            )
            do {
                try await ArchiveCommands.editTime(input, original: editing, content: content, server: model.server)
                dismiss()
                await onSaved()
            } catch {
                if ArchiveCommands.conflictDetails(from: error) != nil {
                    errorMessage = bookDockText("该时间段与已有阅读记录重叠，请调整开始时间或时长。")
                } else {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }

        case let .archiveCreate(model, content, onSaved):
            let replaceIDs = replaceOverlaps ? conflictingIDs : []
            let input = ArchiveTimeInput(
                date: dateStr,
                durationSeconds: totalSeconds,
                startedAt: startedAtMs,
                timezone: zone.identifier,
                replaceSessionIDs: replaceIDs,
                startFraction: parsedProgress.start,
                endFraction: parsedProgress.end,
                finished: markFinished
            )
            do {
                let startKey = parsedProgress.start.map { String(format: "%.6f", $0) } ?? "nil"
                let endKey = parsedProgress.end.map { String(format: "%.6f", $0) } ?? "nil"
                let fingerprint = "\(dateStr)|\(totalSeconds)|\(startedAtMs.map(String.init) ?? "nil")|\(startKey)|\(endKey)|\(markFinished)|\(replaceIDs.joined(separator: ","))"
                let requestID: String
                if let existing = submission, existing.fingerprint == fingerprint {
                    requestID = existing.requestID
                } else {
                    requestID = UUID().uuidString
                    submission = (fingerprint, requestID)
                }
                _ = try await ArchiveCommands.addTime(input, requestID: requestID, content: content, server: model.server)
                dismiss()
                await onSaved()
            } catch {
                if let conflict = ArchiveCommands.conflictDetails(from: error) {
                    if conflict.hasUnreplaceableConflicts || conflict.conflictingSessionIds.isEmpty {
                        conflictingIDs = []
                        replaceOverlaps = false
                        errorMessage = bookDockText("该时间段与已有阅读记录重叠，请调整开始时间或时长。")
                    } else {
                        conflictingIDs = conflict.conflictingSessionIds
                        errorMessage = bookDockText("该时间段与已有记录重叠，可勾选下方选项替换后保存。")
                    }
                } else {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private struct ProgressValidationError: Error {
        let message: String
    }

    private func parseProgressRange() throws -> (start: Double?, end: Double?) {
        let rawStart = startPercentText.trimmingCharacters(in: .whitespacesAndNewlines)
        let rawEnd = endPercentText.trimmingCharacters(in: .whitespacesAndNewlines)
        if rawStart.isEmpty && rawEnd.isEmpty { return (nil, nil) }
        guard !rawStart.isEmpty && !rawEnd.isEmpty else {
            throw ProgressValidationError(message: bookDockText("请同时填写起始和结束进度。"))
        }
        guard let startPct = Double(rawStart), let endPct = Double(rawEnd),
              startPct.isFinite, endPct.isFinite,
              (0...100).contains(startPct), (0...100).contains(endPct) else {
            throw ProgressValidationError(message: bookDockText("请输入 0 到 100 之间的进度。"))
        }
        guard endPct >= startPct else {
            throw ProgressValidationError(message: bookDockText("结束进度不能小于起始进度。"))
        }
        return (startPct / 100.0, endPct / 100.0)
    }

    private static func formatPercent(_ fraction: Double?) -> String {
        guard let fraction, fraction.isFinite else { return "" }
        let pct = min(100, max(0, fraction * 100))
        let rounded = (pct * 100).rounded() / 100
        if rounded == rounded.rounded() {
            return String(Int(rounded))
        }
        return String(format: "%.2f", rounded).replacingOccurrences(of: #"0+$"#, with: "", options: .regularExpression)
    }

    private static func parseDate(_ iso: String) -> Date? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = .current
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.date(from: iso)
    }

    private static func formatDate(_ date: Date, in zone: TimeZone) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: date)
    }

    private static func formatHourMinute(_ date: Date, in zone: TimeZone) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = "HH:mm"
        return formatter.string(from: date)
    }
}

private struct ScrollableChartModifier: ViewModifier {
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
                    createdAt: nowMs - 172_800_000,
                    contextText: "夜色落在运河上。船只已经驶出最后一道闸门，岸边的人还在等待信号。"
                )
            ],
            sessions: [
                ReaderTime(id: "s1", startedAt: nowMs - 7_200_000, endedAt: nowMs - 4_500_000, durationSeconds: 2_700, date: "2026-11-26", source: "auto"),
                ReaderTime(id: "s2", startedAt: nowMs - 93_600_000, endedAt: nowMs - 90_000_000, durationSeconds: 3_600, date: "2026-11-25"),
                ReaderTime(id: "s3", startedAt: nowMs - 180_000_000, endedAt: nowMs - 178_200_000, durationSeconds: 1_800, date: "2026-11-24")
            ],
            totalSeconds: 15_900,
            readingDays: 7,
            daily: [
                .init(date: "2026-10-28", durationSeconds: 2_100, totalWordsRead: 4_200, progressDelta: 0.05),
                .init(date: "2026-10-30", durationSeconds: 2_280, totalWordsRead: 4_600, progressDelta: 0.06),
                .init(date: "2026-11-22", durationSeconds: 1_500, totalWordsRead: 3_100, progressDelta: 0.04),
                .init(date: "2026-11-23", durationSeconds: 2_400, totalWordsRead: 4_900, progressDelta: 0.06),
                .init(date: "2026-11-24", durationSeconds: 1_800, totalWordsRead: 3_700, progressDelta: 0.05),
                .init(date: "2026-11-25", durationSeconds: 3_600, totalWordsRead: 7_400, progressDelta: 0.09),
                .init(date: "2026-11-26", durationSeconds: 2_700, totalWordsRead: 5_600, progressDelta: 0.07),
            ],
            completions: [
                ArchiveCompletionItem(id: "c1", completedAt: nowMs - 86_400_000, createdAt: nowMs - 86_400_000)
            ],
            remainingSeconds: 14_400,
            totalWordsRead: 32_500,
            wordState: "partial",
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

#Preview("补录阅读时长") {
    ArchiveTimeFormSheet(
        model: .preview(),
        content: .device(bookID: UUID(), revisionID: "preview"),
        editing: nil
    ) {}
}

#Preview("保存手动计时") {
    let nowMs = Int(Date().timeIntervalSince1970 * 1000)
    return ArchiveTimeFormSheet(
        manualSession: ReaderTime(
            id: "preview-manual",
            startedAt: nowMs - 1_500_000,
            endedAt: nowMs,
            durationSeconds: 1_500,
            date: AppModel.dayString(daysOffset: 0),
            timezone: TimeZone.current.identifier,
            source: "manual"
        ),
        onSave: { _ in },
        onDiscard: {}
    )
}

#Preview("编辑想法") {
    ArchiveNoteEditSheet(
        model: .preview(),
        content: .device(bookID: UUID(), revisionID: "preview"),
        mark: ArchiveBookDetailData.previewSample.marks[0]
    ) {}
}

#Preview("编辑书签") {
    ArchiveNoteEditSheet(
        model: .preview(),
        content: .device(bookID: UUID(), revisionID: "preview"),
        mark: ArchiveBookDetailData.previewSample.marks[2]
    ) {}
}
#endif
