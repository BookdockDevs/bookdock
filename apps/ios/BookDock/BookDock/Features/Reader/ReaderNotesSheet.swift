import SwiftUI
import UIKit

struct ReaderNotesSheet: View {
    let bookTitle: String
    let records: ReaderDeviceRecords
    let revisionID: String
    let busy: Bool
    var chapters: [ReaderControls.Chapter] = []
    var content: ReadingContent? = nil
    var annotationCommands: AnnotationCommands? = nil
    var model: AppModel? = nil
    var server: BookDockServer? = nil
    let onJump: (String) -> Void
    let onEditMark: (ReaderMark) -> Void
    var onRenameBookmark: ((ReaderMark, String) throws -> Void)? = nil
    let onDeleteMark: (ReaderMark) -> Void
    var onShareMark: ((ReaderMark) -> Void)? = nil

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss
    @State private var noteFilter: ArchiveRecordKind?
    @State private var colors: Set<ReaderHighlightColor> = []
    @State private var styles: Set<ReaderHighlightStyle> = []
    @State private var noteSort: BookNoteSort = BookNoteSort.stored
    @State private var selectingNotes = false
    @State private var selectedNoteIDs: Set<String> = []
    @State private var confirmingBatchDelete = false
    @State private var renamingBookmark: ReaderMark?
    @State private var showRenameBookmarkAlert = false
    @State private var bookmarkNameDraft = ""
    @State private var exportedShareFile: BookRecordsShareFile?
    @State private var exportError: String?
    @State private var toastMessage: String?

    private var archiveMarks: [ArchiveMarkItem] {
        records.marks.map(ArchiveMarkItem.init(from:))
    }

    private var archiveChapters: [ArchiveChapter] {
        chapters.map { ArchiveChapter(title: $0.title, href: $0.href) }
    }

    private var isRemote: Bool {
        if case .server = content { return true }
        return false
    }

    private var filteredMarks: [ArchiveMarkItem] {
        archiveMarks.filter { mark in
            guard noteFilter == nil || noteFilter == ArchiveRecordKind(mark.type) else { return false }
            guard noteFilter == .highlight else { return true }
            return (colors.isEmpty || ReaderHighlightColor(rawValue: mark.color).map(colors.contains) == true)
                && (styles.isEmpty || ReaderHighlightStyle(rawValue: mark.style).map(styles.contains) == true)
        }
    }

    private var marksByID: [String: ReaderMark] {
        Dictionary(uniqueKeysWithValues: records.marks.map { ($0.id, $0) })
    }

    var body: some View {
        let background = readerPanelBackground(for: colorScheme)
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    if let summary = activeFilterSummary {
                        HStack(spacing: 6) {
                            Button {
                                withAnimation(.easeInOut(duration: 0.16)) {
                                    noteFilter = nil
                                    colors.removeAll()
                                    styles.removeAll()
                                }
                            } label: {
                                HStack(spacing: 5) {
                                    Text(summary)
                                        .font(.caption.weight(.medium))
                                    Image(systemName: "xmark.circle.fill")
                                        .font(.caption2)
                                }
                                .foregroundStyle(Color.accentColor)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(Color.accentColor.opacity(0.10), in: Capsule())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(bookDockText("清除筛选"))
                            Spacer()
                        }
                    }

                    BookNotesSectionView(
                    marks: archiveMarks,
                    chapters: archiveChapters,
                    noteFilter: $noteFilter,
                    colors: $colors,
                    styles: $styles,
                    noteSort: $noteSort,
                    selectingNotes: $selectingNotes,
                    selectedNoteIDs: $selectedNoteIDs,
                    emptyTitle: bookDockText("还没有笔记"),
                    emptyDescription: bookDockText("长按正文划线或写想法，从阅读工具栏添加书签。"),
                    showFilterBar: false,
                    bodyLineLimit: 5,
                    revisionID: revisionID,
                    isRemote: isRemote,
                    model: model,
                    server: server,
                    annotationCommands: annotationCommands,
                    canJumpMark: { $0.navigation(in: revisionID) != nil },
                    canViewIdeaDetail: true,
                    canEditMark: { _ in true },
                    canDeleteMark: { _ in true },
                    onJumpMark: { item in
                        guard let cfi = item.navigation(in: revisionID) else { return }
                        dismiss()
                        onJump(cfi)
                    },
                    onJumpUnavailable: { _ in
                        showToast(bookDockText("当前版本无法定位到原文位置"))
                    },
                    onEditMark: { item in
                        guard let mark = marksByID[item.id] else { return }
                        if mark.type == .bookmark, onRenameBookmark != nil {
                            bookmarkNameDraft = mark.bookmarkText.title ?? ""
                            renamingBookmark = mark
                            showRenameBookmarkAlert = true
                        } else {
                            onEditMark(mark)
                        }
                    },
                    onShareMark: onShareMark.map { share in
                        { item in
                            guard let mark = marksByID[item.id] else { return }
                            share(mark)
                        }
                    },
                    onDeleteMark: { item in
                        guard let mark = marksByID[item.id] else { return }
                        onDeleteMark(mark)
                    },
                    onIdeaDetailEdit: { item in
                        guard let mark = marksByID[item.id] else { return }
                        dismiss()
                        onEditMark(mark)
                    },
                    onIdeaDetailShare: onShareMark.map { share in
                        { item in
                            guard let mark = marksByID[item.id] else { return }
                            dismiss()
                            share(mark)
                        }
                    },
                    onIdeaDetailDelete: { item in
                        guard let mark = marksByID[item.id] else { return }
                        dismiss()
                        onDeleteMark(mark)
                    }
                )
                }
                .padding(.horizontal, 16)
                .padding(.top, 12)
                .padding(.bottom, 24)
            }
            .background(background)
            .disabled(busy)
            .navigationTitle(bookDockText("笔记"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if selectingNotes {
                    ToolbarItem(placement: .topBarLeading) {
                        let visibleIDs = filteredMarks.map(\.id)
                        let allSelected = !visibleIDs.isEmpty && visibleIDs.allSatisfy { selectedNoteIDs.contains($0) }
                        Button(allSelected ? bookDockText("取消全选") : bookDockText("全选")) {
                            if allSelected {
                                selectedNoteIDs.subtract(visibleIDs)
                            } else {
                                selectedNoteIDs.formUnion(visibleIDs)
                            }
                        }
                        .disabled(visibleIDs.isEmpty)
                    }

                    ToolbarItem(placement: .topBarTrailing) {
                        Button(bookDockText("完成")) {
                            exitSelectionMode()
                        }
                        .fontWeight(.semibold)
                    }
                } else {
                    if !records.marks.isEmpty {
                        ToolbarItem(placement: .topBarLeading) {
                            filterAndSortMenu
                        }
                    }

                    ToolbarItem(placement: .topBarTrailing) {
                        Button {
                            dismiss()
                        } label: {
                            Label(bookDockText("关闭"), systemImage: "xmark")
                        }
                        .tint(.primary)
                    }
                }
            }
            .onChange(of: noteSort) { _, value in
                BookNoteSort.stored = value
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if selectingNotes {
                    BookNotesSelectionBar(
                        selectedCount: selectedNoteIDs.count,
                        canDelete: true,
                        disabled: busy,
                        onExport: { format in
                            performBatchExport(format: format)
                        },
                        onDelete: {
                            confirmingBatchDelete = true
                        }
                    )
                }
            }
            .confirmationDialog(
                String(format: bookDockText("删除选中的 %lld 条笔记？"), selectedNoteIDs.count),
                isPresented: $confirmingBatchDelete,
                titleVisibility: .visible
            ) {
                Button(bookDockText("删除"), role: .destructive) {
                    let targets = records.marks.filter { selectedNoteIDs.contains($0.id) }
                    exitSelectionMode()
                    for mark in targets {
                        onDeleteMark(mark)
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
            .sheet(item: $exportedShareFile) { item in
                BookRecordsActivityShareSheet(url: item.file.url) {
                    try? FileManager.default.removeItem(at: item.file.url)
                }
            }
            .alert(
                bookDockText("重命名书签"),
                isPresented: $showRenameBookmarkAlert,
                presenting: renamingBookmark
            ) { target in
                TextField(bookDockText("输入书签名称"), text: $bookmarkNameDraft)
                Button(bookDockText("保存")) {
                    let name = bookmarkNameDraft.trimmingCharacters(in: .whitespacesAndNewlines)
                    renamingBookmark = nil
                    do {
                        try onRenameBookmark?(target, name)
                    } catch {
                        showToast(BookDockServer.userFacingMessage(for: error))
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    renamingBookmark = nil
                }
            }
            .alert(
                bookDockText("导出失败"),
                isPresented: Binding(
                    get: { exportError != nil },
                    set: { if !$0 { exportError = nil } }
                )
            ) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                if let exportError {
                    Text(exportError)
                }
            }
            .overlay(alignment: .top) {
                if let toastMessage {
                    Text(toastMessage)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(.regularMaterial, in: Capsule())
                        .shadow(color: .black.opacity(0.08), radius: 8, y: 3)
                        .padding(.top, 8)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
            .animation(.easeInOut(duration: 0.2), value: toastMessage)
        }
        .presentationBackground(background)
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    private var activeFilterSummary: String? {
        var parts: [String] = []
        if let noteFilter {
            parts.append(noteFilter.label)
        }
        if noteFilter == .highlight {
            if !colors.isEmpty {
                let labels = ReaderHighlightColor.allCases.filter { colors.contains($0) }.map(\.label)
                parts.append(labels.joined(separator: "/"))
            }
            if !styles.isEmpty {
                let labels = ReaderHighlightStyle.allCases.filter { styles.contains($0) }.map(\.label)
                parts.append(labels.joined(separator: "/"))
            }
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    private var filterAndSortMenu: some View {
        let isFiltered = noteFilter != nil || !colors.isEmpty || !styles.isEmpty
        let total = records.marks.count
        let kinds = ArchiveRecordKind.allCases.filter { $0 != .review }

        return Menu {
            Section(bookDockText("筛选")) {
                Button {
                    noteFilter = nil
                } label: {
                    HStack {
                        Text(total > 0 ? "\(bookDockText("全部")) (\(total))" : bookDockText("全部"))
                        if noteFilter == nil {
                            Image(systemName: "checkmark")
                        }
                    }
                }

                ForEach(kinds) { kind in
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
            }

            if noteFilter == .highlight {
                Section(bookDockText("划线样式")) {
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
                }
            }

            Section(bookDockText("排序")) {
                ForEach(BookNoteSort.allCases) { option in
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

            if isFiltered {
                Divider()
                Button(role: .destructive) {
                    noteFilter = nil
                    colors.removeAll()
                    styles.removeAll()
                } label: {
                    Label(bookDockText("清除筛选"), systemImage: "xmark.circle")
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

    private func kindCount(_ kind: ArchiveRecordKind) -> Int {
        switch kind {
        case .highlight: return records.marks.filter { $0.type == .highlight }.count
        case .idea: return records.marks.filter { $0.type == .note }.count
        case .bookmark: return records.marks.filter { $0.type == .bookmark }.count
        case .review: return 0
        }
    }

    private func performBatchExport(format: ArchiveExportFormat) {
        let selected = records.marks.filter { selectedNoteIDs.contains($0.id) }
        guard !selected.isEmpty else { return }
        do {
            let file = try ArchiveCommands.exportNotes(selected, bookTitle: bookTitle, format: format)
            exportedShareFile = BookRecordsShareFile(file: file)
        } catch {
            exportError = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func showToast(_ message: String) {
        toastMessage = message
        Task {
            try? await Task.sleep(for: .seconds(2))
            if toastMessage == message {
                toastMessage = nil
            }
        }
    }

    private func exitSelectionMode() {
        selectingNotes = false
        selectedNoteIDs.removeAll()
    }
}

#if DEBUG
#Preview("阅读器 · 笔记") {
    let nowMs = Int(Date().timeIntervalSince1970 * 1000)
    Color(red: 0.98, green: 0.96, blue: 0.90)
        .ignoresSafeArea()
        .sheet(isPresented: .constant(true)) {
            ReaderNotesSheet(
                bookTitle: "三体",
                records: ReaderDeviceRecords(
                    marks: [
                        ReaderMark(id: "1", type: .bookmark, cfiRange: "epubcfi(/6/4!/4/2)", cfiAnchor: "epubcfi(/6/4!/4/2)", text: "实验记录", note: nil, chapter: "第一章 科学边界", style: "underline", color: "yellow", revisionId: "rev-1", locationAvailable: true, createdAt: nowMs - 7_200_000, contextText: "窗外的灯熄了。她把今天的实验结果一条条抄进笔记。"),
                        ReaderMark(id: "2", type: .highlight, cfiRange: "epubcfi(/6/4!/4/6)", cfiAnchor: nil, text: "整个宇宙将为你闪烁。", note: nil, chapter: "第一章 科学边界", style: "highlight", color: "yellow", revisionId: "rev-1", locationAvailable: true, createdAt: nowMs - 5_400_000),
                        ReaderMark(id: "3", type: .highlight, cfiRange: "epubcfi(/6/4!/4/10)", cfiAnchor: nil, text: "物理学从来就没有存在过，将来也不会存在。", note: nil, chapter: "第二章 台球", style: "underline", color: "blue", revisionId: "rev-1", locationAvailable: true, createdAt: nowMs - 3_600_000),
                        ReaderMark(id: "4", type: .note, cfiRange: "epubcfi(/6/4!/4/14)", cfiAnchor: nil, text: "物理学还存在吗？", note: "全书的核心悬念起点，这里作者把科学危机具象化了。", chapter: "第二章 台球", style: "underline", color: "purple", revisionId: "rev-1", locationAvailable: true, createdAt: nowMs - 1_800_000),
                    ],
                    sessions: [],
                    status: .reading
                ),
                revisionID: "rev-1",
                busy: false,
                chapters: [
                    ReaderControls.Chapter(title: "第一章 科学边界", href: "ch1.xhtml", depth: 0),
                    ReaderControls.Chapter(title: "第二章 台球", href: "ch2.xhtml", depth: 0),
                ],
                onJump: { _ in },
                onEditMark: { _ in },
                onDeleteMark: { _ in },
                onShareMark: { _ in }
            )
        }
}
#endif
