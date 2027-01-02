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

    private struct ReviewEdit: Identifiable {
        let id = UUID()
        let mode: BookReviewEditorSheet.Mode
    }

    private struct ShareArchiveDraft: Identifiable {
        let id = UUID()
        let source: ReaderShareSource
    }

    @State private var archiveAccount: ServerAccount?
    @State private var segment: Segment
    @State private var noteFilter: ArchiveRecordKind?
    @State private var colors: Set<ReaderHighlightColor> = []
    @State private var styles: Set<ReaderHighlightStyle> = []
    @State private var chapters: [ArchiveChapter] = []
    @State private var showLocator = false
    @State private var showLocalLocator = false
    @State private var editingReview: ReviewEdit?
    @State private var deletingReview: BookNoteRowItem?
    @State private var noteSort: BookNoteSort = BookNoteSort.stored
    @State private var detail: ArchiveBookDetailData?
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var selectedCalendarDate: String?
    @State private var selectedTrendDate: String?
    @State private var selectedHourlyBar: Int?
    @State private var editingCards = false
    @State private var loadedSessions: [ReaderTime] = []
    @State private var nextSessionCursor: String?
    @State private var loadingMoreSessions = false
    @State private var loadMoreError: String?
    @State private var showAddTimeSheet = false
    @State private var editingSession: ReaderTime?
    @State private var deletingSession: ReaderTime?
    @State private var editingCompletion: ArchiveCompletionItem?
    @State private var deletingCompletion: ArchiveCompletionItem?
    @State private var editingMark: ArchiveMarkItem?
    @State private var renamingBookmark: ArchiveMarkItem?
    @State private var showRenameBookmarkAlert = false
    @State private var bookmarkNameDraft = ""
    @State private var deletingMark: ArchiveMarkItem?
    @State private var viewingIdeaMarkID: String?
    @State private var ideaDetailReloadToken = 0
    @State private var pendingClearScope: ArchiveScope?
    @State private var selectingNotes = false
    @State private var selectedNoteIDs: Set<String> = []
    @State private var confirmingBatchDeleteNotes = false
    @State private var exportedShareFile: BookRecordsShareFile?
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
        let cachedDetail = isPreview ? nil : model.cachedArchiveDetail(for: entry)
        _detail = State(initialValue: cachedDetail)
        _loadedSessions = State(initialValue: cachedDetail?.sessions ?? [])
        _nextSessionCursor = State(initialValue: cachedDetail?.nextSessionCursor)
        _chapters = State(initialValue: isPreview ? [] : (model.cachedArchiveChapters(for: entry) ?? []))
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

    private var resolvedDetail: ArchiveBookDetailData? {
        previewDetail ?? detail ?? (isPreview ? nil : model.cachedArchiveDetail(for: entry))
    }

    private var resolvedChapters: [ArchiveChapter] {
        if !chapters.isEmpty { return chapters }
        return isPreview ? [] : (model.cachedArchiveChapters(for: entry) ?? [])
    }

    private var displayedSessions: [ReaderTime] {
        if isPreview { return effectiveDetail.sessions }
        if !loadedSessions.isEmpty { return loadedSessions }
        return resolvedDetail?.sessions ?? []
    }

    private var effectiveDetail: ArchiveBookDetailData {
        resolvedDetail ?? ArchiveBookDetailData(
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

    private var peakDay: BookDockServer.ReadingDailyItem? {
        if let maxDaily = effectiveDetail.daily.filter({ $0.durationSeconds > 0 }).max(by: { $0.durationSeconds < $1.durationSeconds }) {
            return maxDaily
        }
        let grouped = ReaderTime.dailyTotals(displayedSessions)
        guard let best = grouped.max(by: { $0.value < $1.value }), best.value > 0 else { return nil }
        return BookDockServer.ReadingDailyItem(date: best.key, durationSeconds: best.value)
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
                bookDockText("删除这条读完记录？"),
                isPresented: Binding(
                    get: { deletingCompletion != nil },
                    set: { if !$0 { deletingCompletion = nil } }
                )
            ) {
                Button(bookDockText("删除"), role: .destructive) {
                    if let completion = deletingCompletion {
                        deletingCompletion = nil
                        Task { await performDeleteCompletion(completion) }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    deletingCompletion = nil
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
            .navigationDestination(item: $viewingIdeaMarkID) { markID in
                if let latestMark = effectiveDetail.marks.first(where: { $0.id == markID }) {
                    let commands = effectiveContent.map { AnnotationCommands(content: $0, remote: model.remoteStore) }
                    let jumpable: Bool = {
                        guard !isPreview, libraryItem != nil, let content = archiveContent else { return false }
                        if latestMark.navigation(in: content.revisionID) != nil { return true }
                        return entry.isDevice && latestMark.chapterAnchor(in: resolvedChapters) != nil
                    }()
                    DiscussionDetailView(
                        target: (!entry.isDevice && model.server != nil)
                            ? .idea(id: latestMark.id, revisionID: archiveContent?.revisionID)
                            : .localIdea(latestMark.asReaderMark),
                        model: model,
                        server: !entry.isDevice ? model.server : nil,
                        annotationCommands: commands,
                        reloadToken: ideaDetailReloadToken,
                        canJumpToSource: jumpable,
                        onJumpToSource: {
                            if let book = libraryItem {
                                model.openBook(book, archiveMark: latestMark)
                            }
                        },
                        onEditIdea: effectiveContent != nil ? {
                            editingMark = latestMark
                        } : nil,
                        onShareIdea: {
                            shareDraft = ShareArchiveDraft(source: ReaderShareSource(
                                title: entry.title,
                                author: entry.author,
                                chapter: latestMark.chapter,
                                excerpt: latestMark.text,
                                note: latestMark.note,
                                identity: model.shareAuthorIdentity,
                                createdAt: latestMark.createdAt
                            ))
                        },
                        onDeleteIdea: effectiveContent != nil ? {
                            deletingMark = latestMark
                        } : nil
                    )
                }
            }
            .sheet(isPresented: $showAddTimeSheet) {
                if let content = effectiveContent {
                    ArchiveTimeFormSheet(model: model, content: content, editing: nil, initialChapters: resolvedChapters.isEmpty ? nil : resolvedChapters) {
                        await reloadAfterMutation()
                    }
                }
            }
            .sheet(item: $editingSession) { session in
                if let content = effectiveContent {
                    ArchiveTimeFormSheet(model: model, content: content, editing: session, initialChapters: resolvedChapters.isEmpty ? nil : resolvedChapters) {
                        await reloadAfterMutation()
                    }
                }
            }
            .sheet(item: $editingCompletion) { completion in
                if let content = effectiveContent {
                    BookCompletionEditSheet(completion: completion, content: content, server: model.server) {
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
            .alert(
                bookDockText("重命名书签"),
                isPresented: $showRenameBookmarkAlert,
                presenting: renamingBookmark
            ) { target in
                TextField(bookDockText("输入书签名称"), text: $bookmarkNameDraft)
                Button(bookDockText("保存")) {
                    let name = bookmarkNameDraft
                    renamingBookmark = nil
                    Task { await performRenameBookmark(target, name: name) }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    renamingBookmark = nil
                }
            }
            .sheet(item: $exportedShareFile) { item in
                BookRecordsActivityShareSheet(url: item.file.url) {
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
            .sheet(isPresented: $showLocalLocator) {
                if entry.isDevice && entry.isImported {
                    ArchiveLocatorSheet(model: model, entry: entry, title: entry.title) {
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
            .onChange(of: noteSort) { _, value in
                BookNoteSort.stored = value
            }
            .onChange(of: segment) { _, newSegment in
                if newSegment != .notes {
                    selectingNotes = false
                    selectedNoteIDs.removeAll()
                }
                if newSegment != .sessions {
                    selectedTrendDate = nil
                    selectedHourlyBar = nil
                }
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
                    await loadDetail(force: true)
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

                if let errorMessage, resolvedDetail == nil {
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
                } else if resolvedDetail == nil && !isPreview {
                    DelayedLoadingView(active: true) {
                        if segment == .notes {
                            VStack(spacing: 12) {
                                ForEach(0..<3, id: \.self) { _ in
                                    VStack(alignment: .leading, spacing: 8) {
                                        Text("第一章 章节标题占位")
                                            .font(.caption.weight(.medium))
                                            .foregroundStyle(.secondary)
                                        Text("这里是一段阅读划线或想法占位文本，用于保持加载期间稳定的卡片高度。")
                                            .font(.subheadline)
                                            .lineLimit(2)
                                        Text("2026-01-01 · 进度 42%")
                                            .font(.caption2)
                                            .foregroundStyle(.tertiary)
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(14)
                                    .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                                }
                            }
                            .skeletonPlaceholder()
                        } else {
                            let preferences = model.appPreferences
                            let cards = preferences.bookSummaryCardOrder.filter { preferences.enabledBookSummaryCards.contains($0) }
                            ArchiveMetricGrid(items: cards) { _ in
                                SkeletonBlock(height: 92, cornerRadius: 16)
                            }
                            .skeletonPlaceholder()
                        }
                    }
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
        .background {
            Color(.systemGroupedBackground)
                .ignoresSafeArea()
                .onTapGesture {
                    if selectedTrendDate != nil || selectedHourlyBar != nil {
                        withAnimation(.easeInOut(duration: 0.16)) {
                            selectedTrendDate = nil
                            selectedHourlyBar = nil
                        }
                    }
                }
        }
        .navigationTitle(bookDockText("阅读档案"))
        .navigationBarTitleDisplayMode(.inline)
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

                    if entry.isDevice && entry.isImported && entry.deviceBookID == nil {
                        Button {
                            showLocalLocator = true
                        } label: {
                            Label(bookDockText("关联到已有本机书籍"), systemImage: "link")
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
            BookNotesSelectionBar(
                selectedCount: selectedNoteIDs.count,
                canDelete: effectiveContent != nil,
                disabled: mutating,
                onExport: { format in
                    performBatchExportNotes(format: format)
                },
                onDelete: {
                    confirmingBatchDeleteNotes = true
                }
            )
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
                .minimalBackButton()
            } else {
                bookIdentity
            }

            if let book = libraryItem {
                Button {
                    model.openBook(book)
                } label: {
                    Text(bookDockText("阅读"))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(Color.accentColor.opacity(0.12), in: Capsule())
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
        let commands = effectiveContent.map { AnnotationCommands(content: $0, remote: model.remoteStore) }
        return BookNotesSectionView(
            marks: effectiveDetail.marks,
            chapters: resolvedChapters,
            includeReviews: true,
            deviceReview: effectiveDetail.deviceReview,
            instanceReviews: effectiveDetail.instanceReviews,
            noteFilter: $noteFilter,
            colors: $colors,
            styles: $styles,
            noteSort: $noteSort,
            selectingNotes: $selectingNotes,
            selectedNoteIDs: $selectedNoteIDs,
            emptyTitle: bookDockText("暂无笔记与书评"),
            revisionID: archiveContent?.revisionID,
            isRemote: !entry.isDevice,
            model: model,
            server: model.server,
            annotationCommands: commands,
            canJumpMark: { mark in
                guard !isPreview, libraryItem != nil, let content = archiveContent else { return false }
                if mark.navigation(in: content.revisionID) != nil { return true }
                return entry.isDevice && mark.chapterAnchor(in: resolvedChapters) != nil
            },
            canViewIdeaDetail: !isPreview,
            canEditMark: { mark in
                effectiveContent != nil && (mark.type == .note || mark.type == .bookmark)
            },
            canDeleteMark: { _ in
                effectiveContent != nil
            },
            onJumpMark: { mark in
                if let book = libraryItem {
                    model.openBook(book, archiveMark: mark)
                }
            },
            onJumpUnavailable: { _ in
                if libraryItem == nil {
                    model.showToast(.info, bookDockText("未关联书库书籍，无法跳转原文"))
                } else {
                    model.showToast(.info, bookDockText("当前版本无法定位到原文位置"))
                }
            },
            onOpenIdeaDetail: !isPreview ? { mark in
                viewingIdeaMarkID = mark.id
            } : nil,
            onEditMark: { mark in
                if mark.type == .bookmark {
                    bookmarkNameDraft = mark.bookmarkText.title ?? ""
                    renamingBookmark = mark
                    showRenameBookmarkAlert = true
                } else {
                    editingMark = mark
                }
            },
            onShareMark: { mark in
                guard mark.type != .bookmark else { return }
                shareDraft = ShareArchiveDraft(source: ReaderShareSource(
                    title: entry.title,
                    author: entry.author,
                    chapter: mark.chapter,
                    excerpt: mark.text,
                    note: mark.type == .note ? mark.note : nil,
                    identity: model.shareAuthorIdentity,
                    createdAt: mark.createdAt
                ))
            },
            onCopyText: { payload in
                UIPasteboard.general.string = payload
                model.showToast(.info, bookDockText("已复制"))
            },
            onDeleteMark: { mark in
                if mark.type == .note {
                    deletingMark = mark
                } else {
                    Task { await performDeleteMark(mark) }
                }
            },
            reviewRowView: { row in
                reviewRow(row)
            }
        )
    }

    @ViewBuilder
    private func reviewRow(_ row: BookNoteRowItem) -> some View {
        switch row {
        case .mark:
            EmptyView()
        case .deviceReview(let review):
            BookReviewCardView(title: review.title, bodyText: review.body, format: review.bodyFormat, rating: review.rating)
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
                DiscussionDetailView(target: .review(id: review.id), model: model, server: model.server)
            } label: {
                BookReviewCardView(title: review.title, bodyText: review.body, format: review.bodyFormat, rating: review.rating)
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

    private var sessionsContent: some View {
        let preferences = model.appPreferences
        let cards = preferences.bookSummaryCardOrder.filter { preferences.enabledBookSummaryCards.contains($0) }
        let canAddTime = !isPreview && effectiveDetail.sourceAvailable && !entry.isImported && archiveContent != nil
        let canMutate = !isPreview && effectiveContent != nil

        return VStack(alignment: .leading, spacing: 18) {
            ArchiveMetricGrid(items: cards) { card in
                bookSummaryCard(card)
            }

            if effectiveDetail.referenceDurationSeconds > 0 {
                Text(bookDockText("参考时长 \(formatArchiveDuration(effectiveDetail.referenceDurationSeconds))"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 4)
            }

            if !effectiveDetail.daily.isEmpty || !effectiveDetail.completions.isEmpty {
                BookReadingCalendarCard(
                    daily: effectiveDetail.daily,
                    earliestDate: effectiveDetail.earliestDate,
                    completions: effectiveDetail.completions,
                    selectedDate: $selectedCalendarDate
                )
            }

            if !effectiveDetail.daily.isEmpty {
                BookDailyTrendCard(items: effectiveDetail.daily, selectedDate: $selectedTrendDate)
            }

            if !effectiveDetail.hourly.isEmpty {
                BookHourlyDistributionCard(hourly: effectiveDetail.hourly, selectedHour: $selectedHourlyBar)
            }

            BookReadingTimelineView(
                sessions: displayedSessions,
                daily: effectiveDetail.daily,
                completions: effectiveDetail.completions,
                selectedDateFilter: selectedCalendarDate,
                onClearDateFilter: {
                    withAnimation(.easeInOut(duration: 0.16)) {
                        selectedCalendarDate = nil
                    }
                },
                canAddTime: canAddTime,
                canMutateSessions: canMutate,
                canMutateCompletions: canMutate,
                hasMoreSessions: !isPreview && nextSessionCursor != nil,
                loadMoreError: loadMoreError,
                onAddTime: { showAddTimeSheet = true },
                onEditSession: { editingSession = $0 },
                onDeleteSession: { deletingSession = $0 },
                onEditCompletion: { editingCompletion = $0 },
                onDeleteCompletion: { deletingCompletion = $0 },
                onLoadMore: { Task { await loadMoreSessions() } }
            )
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
            case .remaining: return ("hourglass", ArchiveTheme.amberAccent)
            case .started: return ("calendar.badge.clock", ArchiveTheme.chartAccent)
            case .pace: return ("speedometer", ArchiveTheme.plumAccent)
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
                case .remaining:
                    if let remaining = effectiveDetail.remainingSeconds, remaining > 0 {
                        ArchiveDurationHeroText(seconds: remaining, numberSize: 22, unitSize: 12)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    } else {
                        Text("—")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .foregroundStyle(.secondary)
                    }
                case .started:
                    if let dateText = startedDateText {
                        Text(dateText)
                            .font(.system(size: 18, weight: .bold, design: .rounded).monospacedDigit())
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                    } else {
                        Text("—")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .foregroundStyle(.secondary)
                    }
                case .pace:
                    if let words = effectiveDetail.totalWordsRead, words > 0, totalSeconds > 0 {
                        let secondsPerThousand = Int((Double(totalSeconds) / Double(words) * 1000).rounded())
                        if secondsPerThousand > 0 && secondsPerThousand < 60 {
                            ArchiveMetricNumberUnit(number: "\(secondsPerThousand)", unit: bookDockText("秒"))
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        } else if secondsPerThousand >= 60 && secondsPerThousand < 3600 {
                            ArchiveMetricNumberUnit(
                                number: String(format: "%.1f", Double(secondsPerThousand) / 60),
                                unit: bookDockText("分钟")
                            )
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                        } else if secondsPerThousand >= 3600 {
                            ArchiveDurationHeroText(seconds: secondsPerThousand, numberSize: 22, unitSize: 12)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        } else {
                            Text("—")
                                .font(.system(size: 22, weight: .bold, design: .rounded))
                                .foregroundStyle(.secondary)
                        }
                    } else {
                        Text("—")
                            .font(.system(size: 22, weight: .bold, design: .rounded))
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
    }

    private var startedDateText: String? {
        if let earliest = effectiveDetail.earliestDate, !earliest.isEmpty {
            return earliest
        }
        guard let firstMs = entry.firstRecordAt else { return nil }
        let date = Date(timeIntervalSince1970: Double(firstMs) / 1000)
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd"
        formatter.locale = Locale(identifier: "en_US_POSIX")
        return formatter.string(from: date)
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
                        .tint(nil as Color?)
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

    private func loadDetail(force: Bool = false, retryOnCancel: Bool = true) async {
        guard entry.isDevice || model.server?.account == archiveAccount else { return }
        loading = true
        errorMessage = nil
        defer { loading = false }
        do {
            async let detailTask = model.loadArchiveDetail(for: entry, force: force)
            async let chaptersTask: [ArchiveChapter]? = {
                guard entry.isDevice ? entry.deviceBookID != nil : entry.serverBookID != nil else { return nil }
                return try? await model.loadArchiveChapters(for: entry, force: force)
            }()
            let loaded = try await detailTask
            let fetchedChapters = await chaptersTask
            guard !Task.isCancelled, entry.isDevice || model.server?.account == archiveAccount else { return }
            detail = loaded
            loadedSessions = loaded.sessions
            nextSessionCursor = loaded.nextSessionCursor
            loadMoreError = nil
            if let fetchedChapters, !fetchedChapters.isEmpty {
                chapters = fetchedChapters
            }
        } catch {
            guard !Task.isCancelled, entry.isDevice || model.server?.account == archiveAccount else { return }
            if error is CancellationError || (error as? URLError)?.code == .cancelled {
                if retryOnCancel {
                    await loadDetail(force: true, retryOnCancel: false)
                }
                return
            }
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
        await loadDetail(force: true)
        if let currentID = viewingIdeaMarkID {
            if effectiveDetail.marks.contains(where: { $0.id == currentID }) {
                ideaDetailReloadToken &+= 1
            } else {
                viewingIdeaMarkID = nil
            }
        }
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

    private func deleteReview(_ row: BookNoteRowItem) async {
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

    private func performDeleteCompletion(_ completion: ArchiveCompletionItem) async {
        guard let content = archiveContent, !mutating else { return }
        mutating = true
        defer { mutating = false }
        do {
            try await ArchiveCommands.deleteCompletion(id: completion.id, content: content, server: model.server)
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

    private func performRenameBookmark(_ mark: ArchiveMarkItem, name: String) async {
        guard let content = archiveContent, !mutating else { return }
        mutating = true
        defer { mutating = false }
        let updated = ReaderMark(
            id: mark.id,
            type: mark.type,
            cfiRange: mark.cfiRange,
            cfiAnchor: mark.cfiAnchor,
            text: name.trimmingCharacters(in: .whitespacesAndNewlines),
            note: mark.note,
            chapter: mark.chapter,
            style: mark.style,
            color: mark.color,
            revisionId: mark.revisionID,
            locationAvailable: mark.locationAvailable,
            createdAt: mark.createdAt,
            updatedAt: AutomaticReadingTimer.now,
            visibility: mark.visibility,
            images: mark.images,
            contextText: mark.contextText,
            chapterHref: mark.chapterHref,
            importChapterIndex: mark.importChapterIndex
        )
        do {
            try await ArchiveCommands.editNote(updated, content: content, server: model.server)
            await reloadAfterMutation()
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
        let selected = filteredMarks.filter { selectedNoteIDs.contains($0.id) }.map(\.asReaderMark)
        guard !selected.isEmpty else { return }
        do {
            let file = try ArchiveCommands.exportNotes(selected, bookTitle: entry.title, format: format)
            exportedShareFile = BookRecordsShareFile(file: file)
        } catch {
            model.showError(error)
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
                ReaderTime(id: "s1", startedAt: nowMs - 7_200_000, endedAt: nowMs - 4_500_000, durationSeconds: 2_700, date: "2026-11-26", source: "auto", startFraction: 0.35, endFraction: 0.42),
                ReaderTime(id: "s2", startedAt: nowMs - 93_600_000, endedAt: nowMs - 90_000_000, durationSeconds: 3_600, date: "2026-11-25", startFraction: 0.26, endFraction: 0.35),
                ReaderTime(id: "s3", startedAt: nowMs - 180_000_000, endedAt: nowMs - 178_200_000, durationSeconds: 1_800, date: "2026-11-24", startFraction: 0.21, endFraction: 0.26)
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
            hourly: [
                .init(hour: 8, durationSeconds: 1_800, days: 2),
                .init(hour: 12, durationSeconds: 2_400, days: 3),
                .init(hour: 21, durationSeconds: 5_400, days: 5),
                .init(hour: 22, durationSeconds: 4_200, days: 4),
                .init(hour: 23, durationSeconds: 2_100, days: 2),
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
