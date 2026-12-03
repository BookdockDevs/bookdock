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
    let scope: ArchiveDateScope

    @Environment(\.dismiss) private var dismiss
    @Environment(\.undoManager) private var undoManager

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

    enum NoteSort: String, CaseIterable {
        case chapter, chapterDescending, recent, earliest

        var isChapter: Bool { self == .chapter || self == .chapterDescending }

        var label: String {
            switch self {
            case .chapter: return bookDockText("按章节（正序）")
            case .chapterDescending: return bookDockText("按章节（倒序）")
            case .recent: return bookDockText("按时间（新到旧）")
            case .earliest: return bookDockText("按时间（旧到新）")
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
        initialSegment: Segment = .notes,
        scope: ArchiveDateScope = .init()
    ) {
        self.model = model
        self.entry = entry
        self.allowOpenDetail = allowOpenDetail
        self.isPreview = isPreview
        self.previewDetail = previewDetail
        self.initialSegment = initialSegment
        self.scope = scope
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
            session.buckets.first { scope.contains(day: $0.date) }?.date ?? session.date
        }
        var daySecondsMap = Dictionary(uniqueKeysWithValues: effectiveDetail.daily.map { ($0.date, $0.durationSeconds) })
        for (date, sum) in scope.dailyTotals(displayedSessions) {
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
        let grouped = scope.dailyTotals(displayedSessions)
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
            }
    }

    private var archiveScroll: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                compactBookHeader
                if scope.isBounded {
                    Text([scope.from, scope.to == scope.from ? nil : scope.to].compactMap { $0 }.joined(separator: " – "))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }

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
        } else if effectiveContent != nil || (entry.isDevice && entry.isImported) {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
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
                            } catch { model.alertMessage = error.localizedDescription }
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
        } catch { model.alertMessage = error.localizedDescription }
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
        let totalSeconds = effectiveDetail.totalSeconds
        let days = effectiveDetail.readingDays
        let dailyAverage = days > 0 ? totalSeconds / days : 0
        let recentDaily = Array(effectiveDetail.daily.suffix(14))
        let startDateStr = effectiveDetail.earliestDate ?? effectiveDetail.daily.first?.date

        return VStack(alignment: .leading, spacing: 16) {
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)], spacing: 12) {
                bookMetricTile(
                    label: scope.isBounded ? bookDockText("范围内时长") : bookDockText("累计时长"),
                    subtitle: scope.isBounded ? nil : startDateStr.map { bookDockText("\(formatMonthDayText($0))开始阅读") },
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

                if !scope.isBounded {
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
            }

            if effectiveDetail.referenceDurationSeconds > 0 {
                Text(bookDockText("参考时长 \(formatArchiveDuration(effectiveDetail.referenceDurationSeconds))"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }

            if recentDaily.contains(where: { $0.durationSeconds > 0 }) {
                bookDailyTrendCard(recentDaily)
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
            Text(subtitle ?? " ")
                .font(.caption2)
                .foregroundStyle(.tertiary)
                .lineLimit(1)
                .opacity(subtitle == nil ? 0 : 1)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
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
            .chartOverlay { proxy in
                GeometryReader { geometry in
                    Rectangle()
                        .fill(.clear)
                        .contentShape(Rectangle())
                        .onTapGesture { location in
                            guard let plotFrame = proxy.plotFrame else { return }
                            let xInPlot = location.x - geometry[plotFrame].origin.x
                            if let date = proxy.value(atX: xInPlot, as: String.self) {
                                withAnimation(.easeInOut(duration: 0.16)) {
                                    selectedTrendDate = selectedTrendDate == date ? nil : date
                                }
                            }
                        }
                }
            }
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
                    Text(sessionRowLabel(single))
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
                VStack(alignment: .leading, spacing: 4) {
                    ForEach(day.sessions) { session in
                        let row = HStack(spacing: 8) {
                            Text(sessionSourceLabel(session.source))
                                .font(.caption2.weight(.medium))
                                .foregroundStyle(.secondary)
                            Text(sessionRowLabel(session))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.tertiary)
                            Spacer()
                            Text(formatArchiveDuration(session.durationSeconds))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 4)
                        .padding(.horizontal, 8)
                        .contentShape(Rectangle())

                        Group {
                            if effectiveContent != nil, canEditSession(session) {
                                Button {
                                    editingSession = session
                                } label: {
                                    row
                                }
                                .buttonStyle(.plain)
                            } else {
                                row
                            }
                        }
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

    private func sessionRowLabel(_ session: ReaderTime) -> String {
        if session.startedAt != nil, session.endedAt != nil {
            if session.source == "auto" {
                return "\(formatSessionTimeRange(session)) · \(bookDockText("自动计时"))"
            }
            return formatSessionTimeRange(session)
        }
        return sessionSourceLabel(session.source)
    }

    private func sessionSourceLabel(_ source: String?) -> String {
        switch source {
        case "auto": return bookDockText("自动计时")
        case "manual": return bookDockText("手动记录")
        case "retroactive": return bookDockText("补录时长")
        default: return bookDockText("阅读记录")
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
        if let zone = session.timezone.flatMap(TimeZone.init(identifier:)) { formatter.timeZone = zone }
        if let start = session.fragments?.first?.startedAt ?? session.startedAt,
           let end = session.fragments?.last?.endedAt ?? session.endedAt {
            let s = formatter.string(from: Date(timeIntervalSince1970: TimeInterval(start) / 1000))
            let e = formatter.string(from: Date(timeIntervalSince1970: TimeInterval(end) / 1000))
            return "\(s) – \(e)"
        }
        return bookDockText("手动记录")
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
            let loaded = try await model.loadArchiveDetail(for: entry, scope: scope)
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
            errorMessage = error.localizedDescription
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
            let page = try await server.archiveSessions(for: content, cursor: cursor, dateScope: scope)
            let existingIDs = Set(loadedSessions.map(\.id))
            let appended = page.items.filter { !existingIDs.contains($0.id) }
            loadedSessions.append(contentsOf: appended)
            nextSessionCursor = page.nextCursor
        } catch {
            loadMoreError = error.localizedDescription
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
                                targetModel.alertMessage = error.localizedDescription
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
                            targetModel.alertMessage = error.localizedDescription
                        }
                    }
                }
                undoManager?.setActionName(bookDockText("删除"))
            }
            await reloadAfterMutation()
        } catch {
            model.alertMessage = error.localizedDescription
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
            model.alertMessage = error.localizedDescription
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
            model.alertMessage = error.localizedDescription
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
                            targetModel.alertMessage = error.localizedDescription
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
                            targetModel.alertMessage = error.localizedDescription
                        }
                    }
                }
                undoManager?.setActionName(bookDockText("删除"))
            }

            if let failed = receipt.instance?.failed, failed > 0 {
                model.alertMessage = bookDockText("部分笔记删除失败")
            } else {
                selectedNoteIDs.removeAll()
                selectingNotes = false
            }
            await reloadAfterMutation()
        } catch {
            model.alertMessage = error.localizedDescription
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
            model.alertMessage = error.localizedDescription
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
                    .disabled(saving)
                }
            }
        }
        .presentationDetents([.medium, .large])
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
            errorMessage = error.localizedDescription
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
                        Toggle(bookDockText("替换当前轮次的重叠记录"), isOn: $replaceOverlaps)
                            .tint(.orange)
                    } footer: {
                        Text(bookDockText("所选时间段与本书当前轮次已有记录重叠。开启后将替换重叠记录并保存。"))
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
                    .disabled(saving || !canSave)
                }
            }
        }
        .presentationDetents([.medium, .large])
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
            errorMessage = error.localizedDescription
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
                    errorMessage = error.localizedDescription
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
                        errorMessage = bookDockText("该时间段与当前轮次已有记录重叠，可勾选下方选项替换后保存。")
                    }
                } else {
                    errorMessage = error.localizedDescription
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
