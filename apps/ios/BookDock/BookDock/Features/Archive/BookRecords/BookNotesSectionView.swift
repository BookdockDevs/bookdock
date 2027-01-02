import SwiftUI

enum BookNoteSort: String, CaseIterable, Identifiable {
    case chapter, chapterDescending, recent, earliest

    private static let storageKey = "bookdock.notes.sort"

    static var stored: Self {
        get {
            guard let raw = UserDefaults.standard.string(forKey: storageKey),
                  let value = Self(rawValue: raw) else {
                return .chapter
            }
            return value
        }
        set {
            UserDefaults.standard.set(newValue.rawValue, forKey: storageKey)
        }
    }

    var id: String { rawValue }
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

enum BookNoteRowItem: Identifiable {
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

struct BookNotesSectionView<ReviewContent: View>: View {
    let marks: [ArchiveMarkItem]
    let chapters: [ArchiveChapter]
    var includeReviews: Bool = false
    var deviceReview: DeviceBookReview? = nil
    var instanceReviews: [InstanceReview] = []
    @Binding var noteFilter: ArchiveRecordKind?
    @Binding var colors: Set<ReaderHighlightColor>
    @Binding var styles: Set<ReaderHighlightStyle>
    @Binding var noteSort: BookNoteSort
    @Binding var selectingNotes: Bool
    @Binding var selectedNoteIDs: Set<String>

    var emptyTitle: String = bookDockText("还没有笔记")
    var emptyDescription: String? = nil
    var showFilterBar: Bool = true
    var bodyLineLimit: Int? = nil
    var revisionID: String? = nil
    var isRemote: Bool = false
    var model: AppModel? = nil
    var server: BookDockServer? = nil
    var annotationCommands: AnnotationCommands? = nil
    var canJumpMark: (ArchiveMarkItem) -> Bool = { _ in false }
    var canViewIdeaDetail: Bool = true
    var canEditMark: (ArchiveMarkItem) -> Bool = { _ in false }
    var canDeleteMark: (ArchiveMarkItem) -> Bool = { _ in false }
    var onJumpMark: (ArchiveMarkItem) -> Void = { _ in }
    var onJumpUnavailable: ((ArchiveMarkItem) -> Void)? = nil
    var onOpenIdeaDetail: ((ArchiveMarkItem) -> Void)? = nil
    var onEditMark: (ArchiveMarkItem) -> Void = { _ in }
    var onShareMark: ((ArchiveMarkItem) -> Void)? = nil
    var onCopyText: ((String) -> Void)? = nil
    var onDeleteMark: (ArchiveMarkItem) -> Void = { _ in }
    var onIdeaDetailEdit: ((ArchiveMarkItem) -> Void)? = nil
    var onIdeaDetailShare: ((ArchiveMarkItem) -> Void)? = nil
    var onIdeaDetailDelete: ((ArchiveMarkItem) -> Void)? = nil
    @ViewBuilder var reviewRowView: (BookNoteRowItem) -> ReviewContent

    private var availableKinds: [ArchiveRecordKind] {
        includeReviews ? ArchiveRecordKind.allCases : ArchiveRecordKind.allCases.filter { $0 != .review }
    }

    private var totalReviewCount: Int {
        guard includeReviews else { return 0 }
        return instanceReviews.count + (deviceReview != nil ? 1 : 0)
    }

    private var totalItemCount: Int {
        marks.count + totalReviewCount
    }

    private var filteredMarks: [ArchiveMarkItem] {
        marks.filter { mark in
            guard noteFilter == nil || noteFilter == ArchiveRecordKind(mark.type) else { return false }
            guard noteFilter == .highlight else { return true }
            return (colors.isEmpty || ReaderHighlightColor(rawValue: mark.color).map(colors.contains) == true)
                && (styles.isEmpty || ReaderHighlightStyle(rawValue: mark.style).map(styles.contains) == true)
        }
    }

    private var reviewRows: [BookNoteRowItem] {
        guard includeReviews, !selectingNotes, noteFilter == nil || noteFilter == .review else { return [] }
        return instanceReviews.map(BookNoteRowItem.instanceReview)
            + (deviceReview.map { [.deviceReview($0)] } ?? [])
    }

    private var chapterGroups: [ArchiveNoteChapter] {
        ArchiveNoteChapter.groups(filteredMarks, chapters: chapters, reversed: noteSort == .chapterDescending)
    }

    private var timeRows: [BookNoteRowItem] {
        (filteredMarks.map(BookNoteRowItem.mark) + reviewRows).sorted {
            if $0.createdAt != $1.createdAt {
                return noteSort == .earliest ? $0.createdAt < $1.createdAt : $0.createdAt > $1.createdAt
            }
            return $0.id < $1.id
        }
    }

    private var hasActiveFilter: Bool {
        noteFilter != nil || !colors.isEmpty || !styles.isEmpty
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if showFilterBar && totalItemCount > 0 {
                filterAndSortBar
            }

            if totalItemCount == 0 {
                ContentUnavailableView {
                    Label(emptyTitle, systemImage: "highlighter")
                } description: {
                    if let emptyDescription {
                        Text(emptyDescription)
                    }
                }
                .padding(.vertical, 32)
            } else if filteredMarks.isEmpty && reviewRows.isEmpty {
                ContentUnavailableView {
                    Label(bookDockText(noteFilter == .review ? "当前筛选下暂无书评" : "当前筛选下没有笔记"), systemImage: "line.3.horizontal.decrease.circle")
                } actions: {
                    Button(bookDockText("清除筛选")) {
                        noteFilter = nil
                        colors.removeAll()
                        styles.removeAll()
                    }
                    .buttonStyle(.bordered)
                }
                .padding(.vertical, 32)
            } else if noteSort.isChapter {
                LazyVStack(alignment: .leading, spacing: 12, pinnedViews: .sectionHeaders) {
                    if noteSort == .chapter {
                        ForEach(reviewRows) { reviewRowView($0) }
                    }
                    ForEach(chapterGroups) { group in
                        Section {
                            ForEach(group.items) { mark in
                                markCard(mark, showTimeMetadata: false)
                            }
                        } header: {
                            HStack(spacing: 8) {
                                Text(group.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                Spacer()
                                Text("\(group.items.count)")
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.horizontal, 4)
                            .padding(.top, 4)
                            .padding(.bottom, 2)
                            .background(Color(.systemGroupedBackground))
                        }
                    }
                    if noteSort == .chapterDescending {
                        ForEach(reviewRows) { reviewRowView($0) }
                    }
                }
            } else {
                LazyVStack(alignment: .leading, spacing: 12) {
                    ForEach(timeRows) { row in
                        switch row {
                        case .mark(let mark):
                            markCard(mark, showTimeMetadata: true)
                        case .deviceReview, .instanceReview:
                            reviewRowView(row)
                        }
                    }
                }
            }
        }
    }

    private var filterAndSortBar: some View {
        HStack(spacing: 8) {
            Menu {
                Button {
                    noteFilter = nil
                } label: {
                    HStack {
                        Text(totalItemCount > 0 ? "\(bookDockText("全部")) (\(totalItemCount))" : bookDockText("全部"))
                        if noteFilter == nil {
                            Image(systemName: "checkmark")
                        }
                    }
                }

                Divider()

                ForEach(availableKinds) { kind in
                    let count = kindCount(kind)
                    Button {
                        noteFilter = kind
                    } label: {
                        HStack {
                            Text(count > 0 ? "\(kind.label) (\(count))" : kind.label)
                            if noteFilter == kind {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            } label: {
                HStack(spacing: 5) {
                    Image(systemName: noteFilter == nil
                          ? "line.3.horizontal.decrease"
                          : "line.3.horizontal.decrease.circle.fill")
                        .font(.caption.weight(.semibold))
                    Text(noteFilter?.label ?? bookDockText("全部"))
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                    Image(systemName: "chevron.down")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(.tertiary)
                }
                .foregroundStyle(noteFilter == nil ? Color.secondary : Color.accentColor)
                .padding(.horizontal, noteFilter == nil ? 4 : 10)
                .frame(height: 30)
                .background(
                    noteFilter == nil ? Color.clear : Color.accentColor.opacity(0.10),
                    in: Capsule()
                )
            }
            .accessibilityLabel(bookDockText("筛选类型"))
            .accessibilityValue(noteFilter?.label ?? bookDockText("全部"))

            if noteFilter == .highlight {
                let hasSubFilter = !colors.isEmpty || !styles.isEmpty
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
                    if hasSubFilter {
                        Divider()
                        Button(role: .destructive) {
                            colors.removeAll()
                            styles.removeAll()
                        } label: {
                            Label(bookDockText("清除筛选"), systemImage: "xmark.circle")
                        }
                    }
                } label: {
                    Image(systemName: hasSubFilter
                          ? "paintpalette.fill"
                          : "paintpalette")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(hasSubFilter ? Color.accentColor : .secondary)
                        .frame(width: 30, height: 30)
                        .background(
                            hasSubFilter ? Color.accentColor.opacity(0.10) : Color(.tertiarySystemFill),
                            in: Circle()
                        )
                }
                .accessibilityLabel(bookDockText("筛选划线样式"))
            }

            Spacer(minLength: 4)

            Menu {
                Picker(bookDockText("排序"), selection: $noteSort) {
                    ForEach(BookNoteSort.allCases) { sort in
                        Text(sort.label).tag(sort)
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "arrow.up.arrow.down")
                        .font(.caption.weight(.semibold))
                    Text(noteSort.label)
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                }
                .foregroundStyle(.secondary)
                .padding(.horizontal, 4)
                .frame(height: 30)
            }
            .accessibilityLabel(bookDockText("排序"))
            .accessibilityValue(noteSort.label)
        }
        .disabled(selectingNotes)
    }

    private func markCard(_ mark: ArchiveMarkItem, showTimeMetadata: Bool) -> some View {
        let isSelected = selectedNoteIDs.contains(mark.id)
        return BookNoteCardView(
            mark: mark,
            showTimeMetadata: showTimeMetadata,
            bodyLineLimit: bodyLineLimit,
            revisionID: revisionID,
            isRemote: isRemote,
            model: model,
            server: server,
            annotationCommands: annotationCommands,
            selecting: selectingNotes,
            isSelected: isSelected,
            canJump: canJumpMark(mark),
            canViewIdeaDetail: canViewIdeaDetail,
            canEdit: canEditMark(mark),
            canDelete: canDeleteMark(mark),
            canShare: onShareMark != nil && mark.type != .bookmark,
            onToggleSelect: {
                if isSelected {
                    selectedNoteIDs.remove(mark.id)
                } else {
                    selectedNoteIDs.insert(mark.id)
                }
            },
            onJump: { onJumpMark(mark) },
            onJumpUnavailable: onJumpUnavailable.map { handler in { handler(mark) } },
            onOpenIdeaDetail: onOpenIdeaDetail.map { handler in { handler(mark) } },
            onEdit: { onEditMark(mark) },
            onShare: onShareMark.map { handler in { handler(mark) } },
            onCopy: onCopyText,
            onStartMultiSelect: {
                selectingNotes = true
                selectedNoteIDs = [mark.id]
            },
            onDelete: { onDeleteMark(mark) },
            onIdeaDetailEdit: onIdeaDetailEdit.map { handler in { handler(mark) } },
            onIdeaDetailShare: onIdeaDetailShare.map { handler in { handler(mark) } },
            onIdeaDetailDelete: onIdeaDetailDelete.map { handler in { handler(mark) } }
        )
    }

    private func kindCount(_ kind: ArchiveRecordKind) -> Int {
        switch kind {
        case .highlight: return marks.filter { $0.type == .highlight }.count
        case .idea: return marks.filter { $0.type == .note }.count
        case .bookmark: return marks.filter { $0.type == .bookmark }.count
        case .review: return totalReviewCount
        }
    }
}

extension BookNotesSectionView where ReviewContent == EmptyView {
    init(
        marks: [ArchiveMarkItem],
        chapters: [ArchiveChapter],
        noteFilter: Binding<ArchiveRecordKind?>,
        colors: Binding<Set<ReaderHighlightColor>>,
        styles: Binding<Set<ReaderHighlightStyle>>,
        noteSort: Binding<BookNoteSort>,
        selectingNotes: Binding<Bool>,
        selectedNoteIDs: Binding<Set<String>>,
        emptyTitle: String = bookDockText("还没有笔记"),
        emptyDescription: String? = nil,
        showFilterBar: Bool = true,
        bodyLineLimit: Int? = nil,
        revisionID: String? = nil,
        isRemote: Bool = false,
        model: AppModel? = nil,
        server: BookDockServer? = nil,
        annotationCommands: AnnotationCommands? = nil,
        canJumpMark: @escaping (ArchiveMarkItem) -> Bool = { _ in false },
        canViewIdeaDetail: Bool = true,
        canEditMark: @escaping (ArchiveMarkItem) -> Bool = { _ in false },
        canDeleteMark: @escaping (ArchiveMarkItem) -> Bool = { _ in false },
        onJumpMark: @escaping (ArchiveMarkItem) -> Void = { _ in },
        onJumpUnavailable: ((ArchiveMarkItem) -> Void)? = nil,
        onOpenIdeaDetail: ((ArchiveMarkItem) -> Void)? = nil,
        onEditMark: @escaping (ArchiveMarkItem) -> Void = { _ in },
        onShareMark: ((ArchiveMarkItem) -> Void)? = nil,
        onCopyText: ((String) -> Void)? = nil,
        onDeleteMark: @escaping (ArchiveMarkItem) -> Void = { _ in },
        onIdeaDetailEdit: ((ArchiveMarkItem) -> Void)? = nil,
        onIdeaDetailShare: ((ArchiveMarkItem) -> Void)? = nil,
        onIdeaDetailDelete: ((ArchiveMarkItem) -> Void)? = nil
    ) {
        self.init(
            marks: marks,
            chapters: chapters,
            includeReviews: false,
            deviceReview: nil,
            instanceReviews: [],
            noteFilter: noteFilter,
            colors: colors,
            styles: styles,
            noteSort: noteSort,
            selectingNotes: selectingNotes,
            selectedNoteIDs: selectedNoteIDs,
            emptyTitle: emptyTitle,
            emptyDescription: emptyDescription,
            showFilterBar: showFilterBar,
            bodyLineLimit: bodyLineLimit,
            revisionID: revisionID,
            isRemote: isRemote,
            model: model,
            server: server,
            annotationCommands: annotationCommands,
            canJumpMark: canJumpMark,
            canViewIdeaDetail: canViewIdeaDetail,
            canEditMark: canEditMark,
            canDeleteMark: canDeleteMark,
            onJumpMark: onJumpMark,
            onJumpUnavailable: onJumpUnavailable,
            onOpenIdeaDetail: onOpenIdeaDetail,
            onEditMark: onEditMark,
            onShareMark: onShareMark,
            onCopyText: onCopyText,
            onDeleteMark: onDeleteMark,
            onIdeaDetailEdit: onIdeaDetailEdit,
            onIdeaDetailShare: onIdeaDetailShare,
            onIdeaDetailDelete: onIdeaDetailDelete,
            reviewRowView: { _ in EmptyView() }
        )
    }
}

struct BookNotesSelectionBar: View {
    let selectedCount: Int
    var canDelete: Bool = true
    var disabled: Bool = false
    let onExport: (ArchiveExportFormat) -> Void
    let onDelete: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            Divider()
            HStack(spacing: 14) {
                Text(bookDockText("已选 \(selectedCount) 条"))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)
                    .monospacedDigit()
                Spacer()
                Menu {
                    Button("Markdown") { onExport(.markdown) }
                    Button(bookDockText("纯文本")) { onExport(.text) }
                    Button("JSON") { onExport(.json) }
                    Button("CSV") { onExport(.csv) }
                } label: {
                    Label(bookDockText("导出"), systemImage: "square.and.arrow.up")
                        .font(.subheadline.weight(.medium))
                }
                .disabled(selectedCount == 0 || disabled)

                if canDelete {
                    Button(role: .destructive, action: onDelete) {
                        Label(bookDockText("删除"), systemImage: "trash")
                            .font(.subheadline.weight(.medium))
                    }
                    .disabled(selectedCount == 0 || disabled)
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .background(.ultraThinMaterial)
        }
    }
}

struct BookRecordsShareFile: Identifiable {
    let file: CatalogFile
    var id: URL { file.url }
}

struct BookRecordsActivityShareSheet: UIViewControllerRepresentable {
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

