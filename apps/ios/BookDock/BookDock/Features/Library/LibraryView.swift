import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct LibraryView: View {
    @Bindable var model: AppModel
    var preparingDeviceLibrary = false
    var preparingServerCatalog = false
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.undoManager) private var undoManager

    @Environment(\.tabReselection) private var tabReselection
    @State private var refreshingFromTab = false
    @State private var showDirectory = false
    @State private var lastGridMode: LibraryViewMode = .gridAuto
    @State private var importing = false
    @State private var uploadToServer = false
    @State private var searchDebounceTask: Task<Void, Never>?
    @State private var selectedTrashBook: LibraryBookItem?
    @State private var confirmingPurgeBook: LibraryBookItem?
    @State private var detailBook: LibraryBookItem?
    @State private var createShelfForBook: LibraryBookItem?
    @State private var newShelfName = ""
    @State private var selectingBooks = false
    @State private var bookSelection: [String: LibraryBookItem] = [:]
    @State private var showBatchOrganizeSheet = false
    @State private var showBatchExportSheet = false
    @State private var confirmingBatchDelete = false
    @State private var confirmingBatchPurge = false
    @State private var emptyTrashTargets: [LibraryBookItem]?
    @State private var confirmingDeleteBook: LibraryBookItem?
    @State private var batchMutating = false
    @State private var uploadToServerBook: LibraryBookItem?
    @State private var duplicateCleanupBook: LibraryBookItem?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var selectedBooks: [LibraryBookItem] {
        guard !bookSelection.isEmpty else { return [] }
        return model.visibleBooks.filter { bookSelection[$0.id] != nil }
    }

    private struct SelectionScope: Equatable {
        let activeLibraryID: String?
        let viewingRecentlyDeleted: Bool
        let accountKey: String?
        let showsHiddenBooks: Bool
        let searchText: String
        let searchScope: LibrarySearchScope
        let shelfID: String?
        let categoryPath: [String]?
        let categoryDirectOnly: Bool
        let tagName: String?
        let sourceFilter: LibrarySourceFilter
        let formatFilter: String?
        let authorFilter: String?
        let seriesFilter: String?
        let readStatusFilter: ReaderReadStatus?
    }

    private var selectionScopeKey: SelectionScope {
        let accountKey = model.server?.account.map { "\($0.instance.absoluteString)|\($0.id)" }
        let trimmedSearch = model.searchText.trimmingCharacters(in: .whitespacesAndNewlines)
        return SelectionScope(
            activeLibraryID: model.activeLibrary?.id,
            viewingRecentlyDeleted: model.viewingRecentlyDeleted,
            accountKey: accountKey,
            showsHiddenBooks: model.showsHiddenBooks,
            searchText: trimmedSearch,
            searchScope: model.searchScope,
            shelfID: model.selectedShelf?.id,
            categoryPath: model.selectedCategory?.path,
            categoryDirectOnly: model.categoryDirectOnly,
            tagName: model.selectedTag?.name,
            sourceFilter: model.sourceFilter,
            formatFilter: model.formatFilter,
            authorFilter: model.authorFilter,
            seriesFilter: model.seriesFilter,
            readStatusFilter: model.readStatusFilter
        )
    }

    private var effectiveViewMode: LibraryViewMode {
        if model.viewMode == .gallery && (model.viewingRecentlyDeleted || selectingBooks) {
            return lastGridMode
        }
        return model.viewMode
    }

    private var waitingForInitialUnifiedCatalog: Bool {
        guard model.activeLibrary == nil, !model.viewingRecentlyDeleted, model.sourceFilter == .all,
              model.selectedShelf?.id.hasPrefix("device:") != true else { return false }
        return preparingDeviceLibrary || (preparingServerCatalog && model.serverBookListing == .none)
    }

    private var loadingCatalog: Bool {
        if preparingDeviceLibrary && model.activeLibrary == nil
            && (model.sourceFilter == .all || model.sourceFilter == .device) {
            return true
        }
        if model.viewingRecentlyDeleted { return model.trashRequest != nil }
        return model.isRestoringSession || (model.libraryIncludesServer && (model.refreshing || model.catalogHomeRequest != nil))
    }

    private var exportableSelectedTargets: [BookExportTarget] {
        selectedBooks.compactMap { book in
            guard book.isDevice || (book.serverBook?.readable == true && model.isConnected) else { return nil }
            return BookExportTarget(item: book)
        }
    }

    private var canSelectBooks: Bool {
        model.activeLibrary == nil && !model.visibleBooks.isEmpty
    }

    private var hasNonTrashFilterChips: Bool {
        model.activeLibrary != nil
            || model.selectedShelf != nil
            || model.selectedCategory != nil
            || model.selectedTag != nil
            || model.authorFilter != nil
            || model.seriesFilter != nil
            || model.sourceFilter != .all
            || model.formatFilter != nil
            || model.readStatusFilter != nil
    }

    private var hasVisibleFilterChips: Bool {
        model.viewingRecentlyDeleted || hasNonTrashFilterChips
    }

    private var gridColumns: [GridItem] {
        switch effectiveViewMode {
        case .gridAuto:
            return [GridItem(.adaptive(minimum: 132, maximum: 185), spacing: 16, alignment: .top)]
        case .grid3:
            if horizontalSizeClass == .regular {
                return [GridItem(.adaptive(minimum: 110, maximum: 190), spacing: 16, alignment: .top)]
            }
            return Array(repeating: GridItem(.flexible(), spacing: 12, alignment: .top), count: 3)
        case .grid2, .list, .gallery:
            if horizontalSizeClass == .regular {
                return [GridItem(.adaptive(minimum: 150, maximum: 190), spacing: 16, alignment: .top)]
            }
            return Array(repeating: GridItem(.flexible(), spacing: 16, alignment: .top), count: 2)
        }
    }

    var body: some View {
        NavigationStack {
            withDialogs(withSheets(libraryContent))
        }
        .tint(.primary)
    }

    private func withSheets<Content: View>(_ content: Content) -> some View {
        let deleteBook = confirmingDeleteBook
        let deletesCollectedBook = deleteBook?.serverBook?.kind == "shared"
        return content
            .removeBooksConfirmationDialog(
                title: deletesCollectedBook
                    ? bookDockText("彻底删除《\(deleteBook?.title ?? "")》？")
                    : bookDockText("将《\(deleteBook?.title ?? "")》移至回收站？"),
                isPresented: Binding(
                    get: { confirmingDeleteBook != nil },
                    set: { if !$0 { confirmingDeleteBook = nil } }
                ),
                includesPermanentDeletion: deletesCollectedBook
            ) { deleteReadingData in
                guard let book = deleteBook else { return }
                let connection = model.server
                let account = connection?.account
                confirmingDeleteBook = nil
                Task {
                    guard book.isDevice || (model.server === connection && connection?.account == account) else { return }
                    do {
                        try await model.moveToTrash(book, deleteReadingData: deleteReadingData, undoManager: undoManager)
                    } catch {
                        model.showError(error)
                    }
                }
            }
            .onChange(of: selectionScopeKey) {
                selectingBooks = false
                bookSelection.removeAll()
                confirmingDeleteBook = nil
                confirmingBatchDelete = false
            }
            .onChange(of: model.viewingRecentlyDeleted) {
                selectingBooks = false
                bookSelection.removeAll()
                selectedTrashBook = nil
                confirmingPurgeBook = nil
                confirmingBatchPurge = false
                emptyTrashTargets = nil
            }
            .onChange(of: model.server?.account) {
                selectingBooks = false
                bookSelection.removeAll()
                selectedTrashBook = nil
                confirmingPurgeBook = nil
                confirmingBatchPurge = false
                emptyTrashTargets = nil
            }
            .sheet(isPresented: $showBatchOrganizeSheet) {
                BatchOrganizeBooksSheet(model: model, books: selectedBooks) {
                    selectingBooks = false
                    bookSelection.removeAll()
                }
            }
            .sheet(isPresented: $showBatchExportSheet) {
                BookDownloadSheet(model: model, books: exportableSelectedTargets) {
                    selectingBooks = false
                    bookSelection.removeAll()
                }
            }
            .sheet(isPresented: $showDirectory) {
                LibraryDirectorySheet(model: model, preparingDeviceLibrary: preparingDeviceLibrary)
            }
            .minimalBackButton()
            .navigationDestination(item: $detailBook) { book in
                BookDetailView(model: model, initialBook: book)
            }
            .sheet(isPresented: $importing) {
                BookDocumentPicker { file in
                    let shouldUpload = uploadToServer
                    uploadToServer = false
                    importing = false
                    guard let file else { return }
                    guard ["epub", "txt"].contains(file.pathExtension.lowercased()) else {
                        model.showToast(.warning, bookDockText("仅支持导入 EPUB 或 TXT 文件。"))
                        return
                    }
                    model.importBook(file, to: shouldUpload ? .server : .device)
                }
                .ignoresSafeArea()
            }
            .overlay {
                if model.importingDeviceBook {
                    DelayedLoadingView(active: true, delay: .milliseconds(250)) {
                        HStack(spacing: 10) {
                            ProgressView()
                            Text(bookDockText("正在导入…"))
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.primary)
                        }
                        .padding(.horizontal, 18)
                        .padding(.vertical, 12)
                        .background(.regularMaterial, in: Capsule())
                        .overlay(Capsule().strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5))
                        .shadow(color: .black.opacity(0.1), radius: 10, y: 4)
                    }
                } else if model.busy {
                    ProgressView()
                        .padding(20)
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
            }
    }

    private func withDialogs<Content: View>(_ content: Content) -> some View {
        content
            .alert(
                bookDockText("新建书架"),
                isPresented: Binding(get: { createShelfForBook != nil }, set: { if !$0 { createShelfForBook = nil } }),
                presenting: createShelfForBook
            ) { book in
                TextField(bookDockText("书架名称"), text: $newShelfName)
                Button(bookDockText("创建")) {
                    let name = newShelfName.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !name.isEmpty else { return }
                    Task {
                        do {
                            let created = try await model.createShelf(name: name, forceDevice: !model.isConnected)
                            try await model.updateBookOrganization(for: book, shelfID: .set(created.id))
                        } catch {
                            model.showError(error)
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
            .confirmationDialog(
                selectedTrashBook?.title ?? "",
                isPresented: Binding(
                    get: { selectedTrashBook != nil },
                    set: { if !$0 { selectedTrashBook = nil } }
                ),
                titleVisibility: .visible,
                presenting: selectedTrashBook
            ) { book in
                Button(bookDockText("恢复")) {
                    Task {
                        do {
                            try await model.restoreFromTrash(book)
                        } catch {
                            model.showError(error)
                        }
                    }
                }
                Button(bookDockText("彻底删除"), role: .destructive) {
                    confirmingPurgeBook = book
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { book in
                if let deletedAt = book.deletedAt {
                    let timing = TrashBookTiming(deletedAt: deletedAt, deadline: model.trashDeadline(for: book))
                    let date = timing.deletedAt.formatted(date: .abbreviated, time: .omitted)
                    let status = timing.deadline == nil ? bookDockText("不自动清理") : timing.label(at: .now)
                    Text(bookDockText("删除于 \(date)") + " · " + status)
                }
            }
            .alert(
                bookDockText("彻底删除《\(confirmingPurgeBook?.title ?? "")》？"),
                isPresented: Binding(
                    get: { confirmingPurgeBook != nil },
                    set: { if !$0 { confirmingPurgeBook = nil } }
                ),
                presenting: confirmingPurgeBook
            ) { book in
                Button(bookDockText("彻底删除"), role: .destructive) {
                    Task {
                        do {
                            try await model.permanentlyDeleteFromTrash(book)
                        } catch {
                            model.showError(error)
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { _ in
                Text(bookDockText("此操作无法撤销。"))
            }
            .confirmationDialog(bookDockText("彻底删除选中的 \(selectedBooks.count) 本书？"),
                                isPresented: $confirmingBatchPurge, titleVisibility: .visible) {
                Button(bookDockText("彻底删除"), role: .destructive) {
                    Task { await performBatchUpdate(.purge) }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: {
                Text(bookDockText("此操作无法撤销。"))
            }
            .alert(
                bookDockText("清空回收站"),
                isPresented: Binding(get: { emptyTrashTargets != nil }, set: { if !$0 { emptyTrashTargets = nil } }),
                presenting: emptyTrashTargets
            ) { targets in
                Button(bookDockText("清空回收站"), role: .destructive) {
                    let connection = model.server
                    let account = connection?.account
                    Task {
                        guard model.server === connection, connection?.account == account else { return }
                        await performEmptyTrash(targets)
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { targets in
                let bytes = targets.compactMap(\.size).reduce(0, +)
                if bytes > 0 {
                    let size = ByteCountFormatter.string(fromByteCount: Int64(bytes), countStyle: .file)
                    Text(bookDockText("将永久删除回收站中的所有书籍，无法恢复。确定清空吗？") + "\n" + bookDockText("书籍文件总大小：\(size)"))
                } else {
                    Text(bookDockText("将永久删除回收站中的所有书籍，无法恢复。确定清空吗？"))
                }
            }
            .alert(
                bookDockText("上传《\(uploadToServerBook?.title ?? "")》到服务器？"),
                isPresented: Binding(get: { uploadToServerBook != nil }, set: { if !$0 { uploadToServerBook = nil } }),
                presenting: uploadToServerBook
            ) { book in
                Button(bookDockText("上传")) {
                    Task { await performUploadToServer(book) }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { _ in
                Text(bookDockText("将文件、元数据、阅读进度、笔记、书评和阅读记录上传到服务器私人书库，成功后删除本机副本。"))
            }
            .alert(
                bookDockText("服务器已有《\(duplicateCleanupBook?.title ?? "")》"),
                isPresented: Binding(get: { duplicateCleanupBook != nil }, set: { if !$0 { duplicateCleanupBook = nil } }),
                presenting: duplicateCleanupBook
            ) { book in
                Button(bookDockText("删除本机副本"), role: .destructive) {
                    Task { await performPurgeDuplicateBook(book) }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { _ in
                Text(bookDockText("删除本机重复文件，保留本机阅读档案。"))
            }
    }

    private var libraryContent: some View {
        let isEmpty = model.visibleBooks.isEmpty
        return Group {
            if waitingForInitialUnifiedCatalog || (isEmpty && loadingCatalog) {
                DelayedLoadingView(active: true) {
                    libraryLoadingPlaceholder
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if isEmpty {
                if let error = model.libraryLoadError {
                    ContentUnavailableView {
                        Label(bookDockText("加载失败"), systemImage: "exclamationmark.triangle")
                    } description: {
                        Text(error)
                    } actions: {
                        retryCatalogButton
                    }
                } else {
                    emptyView
                }
            } else if effectiveViewMode == .gallery {
                LibraryGalleryView(
                    model: model,
                    books: model.visibleBooks,
                    hasFilterChips: hasVisibleFilterChips,
                    filterChips: { AnyView(activeFilterChips) },
                    onShowDetail: { detailBook = $0 },
                    onMoveToShelf: {
                        newShelfName = ""
                        createShelfForBook = $0
                    },
                    onUploadToServer: { uploadToServerBook = $0 },
                    onDelete: { confirmingDeleteBook = $0 },
                    onPurgeFromTrash: { confirmingPurgeBook = $0 },
                    onRefresh: { await refreshLibraryCatalog(userInitiated: true) }
                )
            } else if effectiveViewMode.isGrid {
                gridContent
            } else {
                listContent
            }
        }
        .onChange(of: tabReselection) {
            // Empty states and the horizontal gallery have no vertical scroll target.
            if isEmpty || effectiveViewMode == .gallery { requestTabRefresh() }
        }
        .overlay(alignment: .top) {
            if refreshingFromTab {
                ProgressView().padding(8).background(.regularMaterial, in: Circle())
                    .allowsHitTesting(false)
            }
        }
        .task(id: refreshingFromTab) {
            guard refreshingFromTab else { return }
            defer { refreshingFromTab = false }
            await refreshLibraryCatalog(userInitiated: true)
        }
        .background(Color("LaunchBackground").ignoresSafeArea())
        .navigationTitle(effectiveViewMode == .gallery ? "" : model.activeLibraryTitle)
        .navigationBarTitleDisplayMode(effectiveViewMode == .gallery ? .inline : .large)
        .modifier(LibrarySearchModifier(
            enabled: !model.viewingRecentlyDeleted && effectiveViewMode != .gallery,
            model: model,
            onSearchChange: scheduleServerSearch,
            onSearchScopeChange: {
                searchDebounceTask?.cancel()
                if !model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    model.applyFilters()
                }
            }
        ) {
            searchSuggestionsContent
        })
        .toolbar {
            libraryToolbar
        }
        .safeAreaInset(edge: .bottom) {
            selectionBottomBar
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            if !model.visibleFileUploads.isEmpty {
                UploadActivityBanner(
                    uploads: model.visibleFileUploads,
                    onCancel: { model.cancelUpload(id: $0) }
                )
                .animation(reduceMotion ? nil : .snappy(duration: 0.28), value: model.visibleFileUploads.map(\.id))
            }
        }
    }

    @ToolbarContentBuilder
    private var libraryToolbar: some ToolbarContent {
        if selectingBooks {
            let visible = model.visibleBooks
            let allSelected = !visible.isEmpty && visible.allSatisfy { bookSelection[$0.id] != nil }
            ToolbarItem(placement: .topBarLeading) {
                Button {
                    for book in visible {
                        bookSelection[book.id] = allSelected ? nil : book
                    }
                } label: {
                    Text(bookDockText(allSelected ? "取消全选" : "全选"))
                }
                .disabled(batchMutating || visible.isEmpty)
            }

            ToolbarItem(placement: .topBarTrailing) {
                Button(bookDockText("完成")) {
                    selectingBooks = false
                    bookSelection.removeAll()
                }
                .fontWeight(.semibold)
                .disabled(batchMutating)
            }
        } else {
            ToolbarItem(placement: .topBarLeading) {
                Button {
                    showDirectory = true
                } label: {
                    Label(bookDockText("藏书"), systemImage: "books.vertical")
                }
            }

            ToolbarItemGroup(placement: .topBarTrailing) {
                if let activeLibrary = model.activeLibrary, !model.viewingRecentlyDeleted {
                    NavigationLink {
                        LibraryActivityView(model: model, library: activeLibrary)
                    } label: {
                        Label(bookDockText("书库动态"), systemImage: "newspaper")
                    }
                }
                filterMenu
                    .disabled(model.visibleBooks.isEmpty && !hasVisibleFilterChips && !model.hasActiveFilters)
                if !model.viewingRecentlyDeleted, canImportInCurrentView {
                    importMenu
                } else if model.viewingRecentlyDeleted, !model.recentlyDeleted.isEmpty {
                    Button(role: .destructive) {
                        emptyTrashTargets = model.recentlyDeleted
                    } label: {
                        Image(systemName: "trash")
                    }
                    .accessibilityLabel(bookDockText("清空回收站"))
                    .disabled(batchMutating)
                }
            }
        }
    }

    @ViewBuilder
    private var selectionBottomBar: some View {
        if selectingBooks {
            VStack(spacing: 0) {
                Divider()
                HStack(spacing: 14) {
                    Text(bookDockText("已选 \(selectedBooks.count) 本"))
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                    Spacer()
                    if batchMutating {
                        ProgressView()
                    } else if model.viewingRecentlyDeleted {
                        Button {
                            Task { await performBatchUpdate(.restore) }
                        } label: {
                            Label(bookDockText("恢复"), systemImage: "arrow.uturn.backward")
                        }
                        .disabled(selectedBooks.isEmpty)
                        Button(role: .destructive) {
                            confirmingBatchPurge = true
                        } label: {
                            Label(bookDockText("彻底删除"), systemImage: "trash")
                        }
                        .disabled(selectedBooks.isEmpty)
                    } else {
                        Button {
                            showBatchOrganizeSheet = true
                        } label: {
                            Label(bookDockText("整理"), systemImage: "folder.badge.gearshape")
                        }
                        .disabled(selectedBooks.isEmpty)
                        Button {
                            showBatchExportSheet = true
                        } label: {
                            Label(bookDockText("下载"), systemImage: "arrow.down.to.line")
                        }
                        .disabled(exportableSelectedTargets.isEmpty)
                        batchActionsMenu
                        Button(role: .destructive) {
                            confirmingBatchDelete = true
                        } label: {
                            Label(bookDockText("删除"), systemImage: "trash")
                        }
                        .disabled(selectedBooks.isEmpty)
                        .removeBooksConfirmationDialog(
                            title: bookDockText("删除选中的 \(selectedBooks.count) 本书？"),
                            isPresented: $confirmingBatchDelete,
                            includesPermanentDeletion: selectedBooks.contains { $0.serverBook?.kind == "shared" }
                        ) { deleteReadingData in
                            Task { await performBatchUpdate(.trash(deleteReadingData: deleteReadingData)) }
                        }
                    }
                }
                .font(.subheadline.weight(.medium))
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .background(.ultraThinMaterial)
            }
        }
    }

    private var batchActionsMenu: some View {
        let allPinned = selectedBooks.allSatisfy(\.isPinned)
        let allHidden = selectedBooks.allSatisfy(\.isHidden)
        return Menu {
            Button {
                Task { await performBatchUpdate(.pin(!allPinned)) }
            } label: {
                Label(bookDockText(allPinned ? "取消置顶" : "置顶"), systemImage: allPinned ? "pin.slash" : "pin")
            }
            Button {
                Task { await performBatchUpdate(.hide(!allHidden)) }
            } label: {
                Label(bookDockText(allHidden ? "取消隐藏" : "隐藏"), systemImage: allHidden ? "eye" : "eye.slash")
            }
            Menu {
                ForEach(ReaderReadStatus.allCases, id: \.self) { status in
                    Button(status.label) { Task { await performBatchUpdate(.readStatus(status)) } }
                }
            } label: {
                Label(bookDockText("阅读状态"), systemImage: "bookmark")
            }
        } label: {
            Image(systemName: "ellipsis.circle")
                .accessibilityLabel(bookDockText("更多操作"))
        }
        .disabled(selectedBooks.isEmpty)
    }

    private var gridContent: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if hasVisibleFilterChips {
                        activeFilterChips
                    }
                    let isThreeFour = model.appPreferences.coverDisplayMode == .crop3x4
                    LazyVGrid(columns: gridColumns, spacing: effectiveViewMode == .grid3 ? (isThreeFour ? 14 : 16) : (isThreeFour ? 18 : 20)) {
                        ForEach(model.visibleBooks) { book in
                            BookGridCard(
                                book: book,
                                model: model,
                                dense: effectiveViewMode == .grid3,
                                isSelecting: selectingBooks,
                                isSelected: bookSelection[book.id] != nil,
                                onShowDetail: { detailBook = $0 },
                                onMoveToShelf: {
                                    newShelfName = ""
                                    createShelfForBook = $0
                                },
                                onUploadToServer: { uploadToServerBook = $0 },
                                onDelete: { confirmingDeleteBook = $0 },
                                onPurgeFromTrash: { confirmingPurgeBook = $0 },
                                onTap: {
                                    if selectingBooks {
                                        toggleBookSelection(book)
                                    } else {
                                        if !model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                            model.recordSearch(model.searchText)
                                        }
                                        if model.viewingRecentlyDeleted {
                                            selectedTrashBook = book
                                        } else {
                                            model.openBook(book, transitionSourceID: "grid-\(book.id)")
                                        }
                                    }
                                }
                            )
                            .transition(reduceMotion ? .opacity : .scale(scale: 0.94).combined(with: .opacity))
                        }
                    }
                    .animation(reduceMotion ? nil : .snappy(duration: 0.32), value: model.visibleBooks.map(\.id))
                    .padding(.horizontal, 16)

                    Spacer(minLength: 16)

                    bookCountFooter
                }
                .padding(.top, 8)
                .frame(minHeight: geo.size.height, alignment: .top)
                .libraryScrollAnchor()
            }
            .modifier(LibraryScrollModifier(refresh: requestTabRefresh))
            .refreshable {
                await refreshLibraryCatalog(userInitiated: true)
            }
        }
    }

    private var listContent: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    let isEditorialList = model.appPreferences.libraryListDensity.showsAmbientBackground && !model.viewingRecentlyDeleted
                    let dividerLeading = 16 + model.appPreferences.libraryListDensity.coverWidth + 14
                    LazyVStack(spacing: isEditorialList ? 12 : 0) {
                        if hasVisibleFilterChips {
                            activeFilterChips
                                .padding(.bottom, isEditorialList ? 0 : 8)
                        }

                        ForEach(model.visibleBooks) { book in
                            BookListRow(
                                book: book,
                                model: model,
                                isSelecting: selectingBooks,
                                isSelected: bookSelection[book.id] != nil,
                                onShowDetail: { detailBook = $0 },
                                onMoveToShelf: {
                                    newShelfName = ""
                                    createShelfForBook = $0
                                },
                                onUploadToServer: { uploadToServerBook = $0 },
                                onDelete: { confirmingDeleteBook = $0 },
                                onPurgeFromTrash: { confirmingPurgeBook = $0 },
                                onTap: {
                                    if selectingBooks {
                                        toggleBookSelection(book)
                                    } else {
                                        if !model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                            model.recordSearch(model.searchText)
                                        }
                                        if model.viewingRecentlyDeleted {
                                            selectedTrashBook = book
                                        } else {
                                            model.openBook(book, transitionSourceID: "list-\(book.id)")
                                        }
                                    }
                                }
                            )
                            .padding(.horizontal, isEditorialList ? 16 : 4)
                            .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))

                            if !isEditorialList {
                                Rectangle()
                                    .fill(Color.primary.opacity(0.07))
                                    .frame(height: 0.5)
                                    .padding(.leading, dividerLeading)
                            }
                        }
                    }
                    .animation(reduceMotion ? nil : .snappy(duration: 0.32), value: model.visibleBooks.map(\.id))

                    Spacer(minLength: 16)

                    bookCountFooter
                }
                .padding(.top, 4)
                .frame(maxWidth: 780, alignment: .leading)
                .frame(maxWidth: .infinity, minHeight: geo.size.height, alignment: .top)
                .libraryScrollAnchor()
            }
            .modifier(LibraryScrollModifier(refresh: requestTabRefresh))
            .refreshable {
                await refreshLibraryCatalog(userInitiated: true)
            }
        }
    }

    @ViewBuilder
    private var bookCountFooter: some View {
        if !model.viewingRecentlyDeleted {
            Text(bookDockText("\(model.visibleBooks.count) 本书"))
                .font(.footnote)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity)
                .padding(.bottom, 16)
        }
    }

    private var libraryLoadingPlaceholder: some View {
        ScrollView {
            if effectiveViewMode == .gallery {
                VStack(spacing: 16) {
                    SkeletonBlock(width: 220, height: 306, cornerRadius: 10)
                    SkeletonBlock(width: 174, height: 18, cornerRadius: 5)
                    SkeletonBlock(width: 94, height: 12, cornerRadius: 4)
                }
                .padding(.top, 44)
                .frame(maxWidth: .infinity)
            } else if effectiveViewMode.isGrid {
                let isThreeFour = model.appPreferences.coverDisplayMode == .crop3x4
                LazyVGrid(columns: gridColumns, spacing: effectiveViewMode == .grid3 ? (isThreeFour ? 14 : 16) : (isThreeFour ? 18 : 20)) {
                    ForEach(0..<(effectiveViewMode == .grid3 ? 9 : 6), id: \.self) { _ in
                        VStack(alignment: .leading, spacing: 8) {
                            SkeletonBlock(height: effectiveViewMode == .grid3 ? 148 : 186, cornerRadius: 10)
                            Text("书籍标题占位文本")
                                .font(.subheadline.weight(.medium))
                                .lineLimit(1)
                            Text("作者名称")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
            } else {
                VStack(spacing: 12) {
                    ForEach(0..<6, id: \.self) { _ in
                        HStack(spacing: 12) {
                            SkeletonBlock(width: 52, height: 74, cornerRadius: 8)
                            VStack(alignment: .leading, spacing: 6) {
                                Text("书籍标题占位文本名称")
                                    .font(.subheadline.weight(.semibold))
                                    .lineLimit(1)
                                Text("作者名称占位")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                                Text("EPUB · 42%")
                                    .font(.caption2)
                                    .foregroundStyle(.tertiary)
                            }
                            Spacer()
                        }
                        .padding(12)
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
            }
        }
        .skeletonPlaceholder()
    }

    @ViewBuilder
    private var emptyView: some View {
        if model.hasActiveFilters || model.activeLibrary != nil || model.selectedShelf != nil
            || model.selectedCategory != nil || model.selectedTag != nil {
            VStack(spacing: 0) {
                if hasVisibleFilterChips {
                    activeFilterChips
                        .padding(.top, 8)
                }
                ContentUnavailableView {
                    Label(bookDockText("未找到匹配的书籍"), systemImage: "magnifyingglass")
                } description: {
                    if model.hasActiveFilters {
                        Text(bookDockText(model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                            ? "可以尝试清除当前筛选条件" : "可以尝试调整搜索词或清除当前筛选条件。"))
                    }
                } actions: {
                    if model.hasActiveFilters {
                        Button(bookDockText("清除筛选")) {
                            model.clearAllFilters()
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(.blue)
                    }
                }
                .frame(maxHeight: .infinity)
            }
        } else if model.viewingRecentlyDeleted {
            ContentUnavailableView {
                Label(bookDockText("暂无最近删除的书籍"), systemImage: "trash")
            } description: {
                Text(bookDockText("删除的书籍会暂时保留在这里，可随时恢复或彻底删除。"))
            } actions: {
                Button(bookDockText("返回个人书库")) {
                        model.switchLibrary(nil)
                }
                .buttonStyle(.borderedProminent)
                .tint(.blue)
            }
        } else {
            ContentUnavailableView {
                Label(bookDockText("暂无书籍"), systemImage: "books.vertical")
            } description: {
                Text(bookDockText("导入 EPUB 或 TXT 即可开始阅读。"))
            } actions: {
                if canImportInCurrentView {
                    Button(bookDockText("添加书籍")) {
                        uploadToServer = (model.libraryImportDestination ?? model.defaultImportDestination) == .server
                        importing = true
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(.blue)
                }
            }
        }
    }

    private var activeFilterChips: some View {
        VStack(alignment: .leading, spacing: 6) {
            if hasNonTrashFilterChips {
                filterChips
            }
            let trash = model.viewingRecentlyDeleted ? model.visibleBooks : []
            if !trash.isEmpty {
                let bytes = trash.compactMap(\.size).reduce(0, +)
                let count = trash.count
                let cap = model.sourceFilter == .device ? nil : model.instanceTrashCapacity
                let capacity = cap.map { ByteCountFormatter.string(fromByteCount: Int64($0), countStyle: .file) }
                let details = [
                    bookDockText("\(count) 本书"),
                    bytes > 0 ? ByteCountFormatter.string(fromByteCount: Int64(bytes), countStyle: .file) : nil,
                    capacity.map { bookDockText("服务器容量上限 \($0)") }
                ].compactMap { $0 }
                Text(details.joined(separator: " · "))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 16)
            }
        }
    }

    private var filterChips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                if let library = model.activeLibrary {
                    filterChip(title: library.name, systemImage: "person.2") {
                        model.switchLibrary(nil)
                    }
                }
                if let shelf = model.selectedShelf {
                    filterChip(title: shelf.name, systemImage: "tray") {
                        model.selectedShelf = nil
                        model.applyFilters()
                    }
                }
                if let category = model.selectedCategory {
                    let title = category.path.isEmpty
                        ? bookDockText("未分类")
                        : category.path.joined(separator: " / ")
                    filterChip(title: title, systemImage: "folder") {
                        model.selectedCategory = nil
                        model.applyFilters()
                    }
                }
                if model.canSwitchCategoryScope {
                    Menu {
                        Picker(bookDockText("分类范围"), selection: $model.categoryDirectOnly) {
                            Text(bookDockText("仅本分类")).tag(true)
                            Text(bookDockText("含子分类")).tag(false)
                        }
                    } label: {
                        Label(bookDockText(model.categoryDirectOnly ? "仅本分类" : "含子分类"), systemImage: "line.3.horizontal.decrease")
                            .font(.subheadline)
                    }
                    .onChange(of: model.categoryDirectOnly) { _, _ in model.applyFilters() }
                }
                if let tag = model.selectedTag {
                    filterChip(title: tag.name, systemImage: "tag") {
                        model.selectedTag = nil
                        model.applyFilters()
                    }
                }
                if let author = model.authorFilter {
                    filterChip(title: author, systemImage: "person") {
                        model.authorFilter = nil
                        model.applyFilters()
                    }
                }
                if let series = model.seriesFilter {
                    filterChip(title: series, systemImage: "books.vertical") {
                        model.seriesFilter = nil
                        model.applyFilters()
                    }
                }
                if model.sourceFilter != .all {
                    filterChip(title: model.sourceFilter.label, systemImage: "externaldrive") {
                        model.sourceFilter = .all
                    }
                }
                if let format = model.formatFilter {
                    filterChip(title: format.uppercased(), systemImage: "doc") {
                        model.formatFilter = nil
                        model.applyFilters()
                    }
                }
                if !model.viewingRecentlyDeleted, let status = model.readStatusFilter {
                    filterChip(title: status.label, systemImage: "bookmark") {
                        model.readStatusFilter = nil
                        model.applyFilters()
                    }
                }
            }
            .padding(.horizontal, 16)
        }
    }

    private func filterChip(title: String, systemImage: String, onRemove: @escaping () -> Void) -> some View {
        Button(action: onRemove) {
            HStack(spacing: 5) {
                Image(systemName: systemImage)
                Text(title)
                Image(systemName: "xmark.circle.fill")
                    .foregroundStyle(.secondary)
            }
            .font(.caption.weight(.medium))
            .foregroundStyle(.primary)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(Color.primary.opacity(0.08), in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private var filterMenu: some View {
        Menu {
            if canSelectBooks && effectiveViewMode != .gallery {
                Button {
                    bookSelection.removeAll()
                    selectingBooks = true
                } label: {
                    Label(bookDockText("选择书籍"), systemImage: "checkmark.circle")
                }
                Divider()
            }

            Picker(bookDockText("显示模式"), selection: Binding(
                get: {
                    if model.viewMode.isGrid { return 0 }
                    if model.viewMode == .list { return 1 }
                    return 2
                },
                set: { value in
                    if value == 0 {
                        model.viewMode = lastGridMode
                    } else if value == 1 {
                        if model.viewMode.isGrid {
                            lastGridMode = model.viewMode
                        }
                        model.viewMode = .list
                    } else {
                        if model.viewMode.isGrid {
                            lastGridMode = model.viewMode
                        }
                        model.viewMode = .gallery
                    }
                }
            )) {
                Label(bookDockText("网格"), systemImage: "square.grid.2x2").tag(0)
                Label(bookDockText("列表"), systemImage: "list.bullet").tag(1)
                if !model.viewingRecentlyDeleted && !selectingBooks {
                    Label(bookDockText("画廊"), systemImage: "rectangle.stack").tag(2)
                }
            }

            if model.viewMode != .gallery || model.viewingRecentlyDeleted || selectingBooks {
                Menu {
                    if effectiveViewMode.isGrid {
                        Picker(bookDockText("网格列数"), selection: Binding(
                            get: { effectiveViewMode.isGrid ? effectiveViewMode : lastGridMode },
                            set: { mode in
                                lastGridMode = mode
                                model.viewMode = mode
                            }
                        )) {
                            Text(bookDockText("自动")).tag(LibraryViewMode.gridAuto)
                            Text(bookDockText("两列")).tag(LibraryViewMode.grid2)
                            Text(bookDockText("三列")).tag(LibraryViewMode.grid3)
                        }
                    } else {
                        Picker(bookDockText("列表样式"), selection: $model.appPreferences.libraryListDensity) {
                            ForEach(LibraryListDensity.allCases) { density in
                                Text(density.label).tag(density)
                            }
                        }
                    }

                    Divider()

                    Picker(bookDockText("封面显示"), selection: $model.appPreferences.coverDisplayMode) {
                        ForEach(CoverDisplayMode.allCases) { mode in
                            Text(mode.label).tag(mode)
                        }
                    }
                } label: {
                    Label(bookDockText("显示选项"), systemImage: "slider.horizontal.3")
                }
            } else {
                Menu {
                    Picker(bookDockText("封面显示"), selection: $model.appPreferences.coverDisplayMode) {
                        ForEach(CoverDisplayMode.allCases) { mode in
                            Text(mode.label).tag(mode)
                        }
                    }

                    if !reduceMotion {
                        Divider()
                        Toggle(bookDockText("动态光感"), isOn: $model.appPreferences.galleryMotionEnabled)
                    }
                } label: {
                    Label(bookDockText("显示选项"), systemImage: "slider.horizontal.3")
                }
            }

            if !model.viewingRecentlyDeleted {
                Menu {
                    let fields = model.activeLibrary != nil ? BookSortField.catalogFields : BookSortField.personalFields
                    ForEach(fields) { field in
                        Button {
                            model.selectSort(field)
                        } label: {
                            HStack {
                                Text(field.label)
                                if model.effectiveSort.field == field {
                                    Image(systemName: model.effectiveSort.order == .asc ? "arrow.up" : "arrow.down")
                                }
                            }
                        }
                    }
                } label: {
                    Label(bookDockText("排序方式"), systemImage: "arrow.up.arrow.down")
                }
            }

            if model.activeLibrary == nil && model.hasServerContext {
                Menu {
                    ForEach(LibrarySourceFilter.allCases.filter { !model.viewingRecentlyDeleted || $0 != .downloaded }) { source in
                        Button {
                            model.sourceFilter = source
                            model.applyFilters()
                        } label: {
                            HStack {
                                Text(source.label)
                                if model.sourceFilter == source {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                } label: {
                    Label(bookDockText("来源"), systemImage: "externaldrive")
                }
            }

            Menu {
                formatButton(nil, title: bookDockText("全部格式"))
                formatButton("epub", title: "EPUB")
                formatButton("txt", title: "TXT")
            } label: {
                Label(bookDockText("格式"), systemImage: "doc")
            }

            if model.activeLibrary == nil && !model.viewingRecentlyDeleted {
                Menu {
                    Button {
                        model.readStatusFilter = nil
                        model.applyFilters()
                    } label: {
                        HStack {
                            Text(bookDockText("全部状态"))
                            if model.readStatusFilter == nil { Image(systemName: "checkmark") }
                        }
                    }
                    ForEach(ReaderReadStatus.allCases, id: \.self) { status in
                        Button {
                            model.readStatusFilter = status
                            model.applyFilters()
                        } label: {
                            HStack {
                                Text(status.label)
                                if model.readStatusFilter == status { Image(systemName: "checkmark") }
                            }
                        }
                    }
                } label: {
                    Label(bookDockText("阅读状态"), systemImage: "bookmark")
                }
            }

            if model.activeLibrary == nil && !model.viewingRecentlyDeleted {
                Divider()
                Button {
                    do {
                        try model.setShowsHiddenBooks(!model.showsHiddenBooks)
                    } catch {
                        model.showError(error)
                    }
                } label: {
                    HStack {
                        Label(bookDockText("显示隐藏内容"), systemImage: model.showsHiddenBooks ? "eye" : "eye.slash")
                        if model.showsHiddenBooks {
                            Image(systemName: "checkmark")
                        }
                    }
                }
            }

            if model.hasActiveFilters {
                Divider()
                Button(bookDockText("重置筛选"), role: .destructive) {
                    model.clearAllFilters()
                }
            }
        } label: {
            Label(
                bookDockText("筛选与视图"),
                systemImage: model.hasActiveFilters
                    ? "line.3.horizontal.decrease.circle.fill"
                    : "line.3.horizontal.decrease.circle"
            )
        }
    }

    private func formatButton(_ value: String?, title: String) -> some View {
        Button {
            model.formatFilter = value
            model.applyFilters()
        } label: {
            HStack {
                Text(title)
                if model.formatFilter == value { Image(systemName: "checkmark") }
            }
        }
    }

    private var canImportInCurrentView: Bool {
        model.libraryImportDestination != .server || model.allowsServerUpload
    }

    @ViewBuilder
    private var importMenu: some View {
        if let destination = model.libraryImportDestination {
            if destination != .server || model.allowsServerUpload {
                Button {
                    uploadToServer = destination == .server
                    importing = true
                } label: {
                    Label(bookDockText("导入"), systemImage: "plus")
                }
                .disabled(model.busy)
            }
        } else if model.allowsServerUpload {
            Menu {
                ForEach(model.availableImportDestinations, id: \.self) { destination in
                    Button {
                        uploadToServer = destination == .server
                        importing = true
                    } label: {
                        if destination == .server {
                            Label(bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up")
                        } else {
                            Label(bookDockText("导入到本机"), systemImage: "iphone.and.arrow.forward")
                        }
                    }
                }
            } label: {
                Label(bookDockText("导入"), systemImage: "plus")
            }
            .disabled(model.busy)
        } else {
            Button {
                uploadToServer = false
                importing = true
            } label: {
                Label(bookDockText("导入"), systemImage: "plus")
            }
            .disabled(model.busy)
        }
    }

    @ViewBuilder
    private var searchSuggestionsContent: some View {
        if !model.searchHistory.isEmpty {
            Section {
                ForEach(model.searchHistory, id: \.self) { term in
                    Label(term, systemImage: "clock.arrow.circlepath")
                        .searchCompletion(term)
                        .swipeActions(edge: .trailing) {
                            Button(bookDockText("删除"), role: .destructive) {
                                model.removeSearchHistoryItem(term)
                            }
                        }
                }
            } header: {
                HStack {
                    Text(bookDockText("最近搜索"))
                    Spacer()
                    Button(bookDockText("清除")) {
                        model.clearSearchHistory()
                    }
                    .font(.caption)
                    .textCase(nil)
                }
            }
        } else {
            Label(bookDockText("输入书名或作者开始搜索"), systemImage: "magnifyingglass")
                .foregroundStyle(.secondary)
        }
    }

    private func scheduleServerSearch() {
        searchDebounceTask?.cancel()
        searchDebounceTask = Task {
            try? await Task.sleep(for: .milliseconds(300))
            guard !Task.isCancelled else { return }
            model.applyFilters()
        }
    }

    private var retryCatalogButton: some View {
        Button(bookDockText("重试")) {
            Task { await refreshLibraryCatalog() }
        }
        .disabled(loadingCatalog)
    }

    private func requestTabRefresh() {
        guard !selectingBooks, !loadingCatalog, !refreshingFromTab, !waitingForInitialUnifiedCatalog else { return }
        refreshingFromTab = true
    }

    private func refreshLibraryCatalog(userInitiated: Bool = false) async {
        guard !loadingCatalog else { return }
        if model.viewingRecentlyDeleted {
            do {
                try await model.refreshRecentlyDeleted()
            } catch {
                if userInitiated, !model.visibleBooks.isEmpty, !BookDockServer.isCancellation(error) {
                    model.showError(error)
                }
            }
            return
        }
        if model.activeLibrary == nil {
            model.reloadDeviceBooks()
        }
        if model.libraryIncludesServer {
            let needsInitialCatalog = model.activeLibrary == nil && model.privateLibrary == nil
            async let policy: Void? = needsInitialCatalog ? nil : (try? model.refreshInstancePolicy())
            do {
                if needsInitialCatalog {
                    try await model.refreshAll()
                } else {
                    try await model.reloadActiveContext(
                        includeDirectory: model.directoryLoadError != nil,
                        refreshShelves: model.shelvesLoadError != nil
                    )
                }
            } catch {
                if userInitiated, !model.visibleBooks.isEmpty, !BookDockServer.isCancellation(error) {
                    model.showError(error)
                }
            }
            _ = await policy
        }
    }

    private func performEmptyTrash(_ targets: [LibraryBookItem]) async {
        guard !batchMutating else { return }
        batchMutating = true
        defer { batchMutating = false }
        let receipt = await model.emptyTrash(targets)
        if receipt.issues.isEmpty {
            let count = receipt.succeeded.count
            if count > 0 { model.showToast(.success, bookDockText("已处理 \(count) 本书")) }
        } else {
            let succeeded = receipt.succeeded.count
            let failed = receipt.issues.count
            let reason = receipt.issues.first.map { BookDockServer.userFacingMessage(for: $0.error) } ?? ""
            model.alertMessage = bookDockText("已处理 \(succeeded) 本，\(failed) 本失败。") + "\n" + reason
        }
    }

    private func toggleBookSelection(_ book: LibraryBookItem) {
        guard !batchMutating else { return }
        bookSelection[book.id] = bookSelection[book.id] == nil ? book : nil
    }

    private func performBatchUpdate(_ action: CatalogCommands.SelectionAction) async {
        let targets = selectedBooks
        guard !targets.isEmpty, !batchMutating else { return }
        let connection = model.server
        let account = connection?.account
        batchMutating = true
        defer { batchMutating = false }

        let receipt = await model.updateSelection(targets, action: action)
        guard model.server === connection, model.server?.account == account else { return }
        let deletion: Bool
        if case .trash = action { deletion = true } else { deletion = false }
        model.registerBookSelectionUndo(receipt, undoManager: undoManager, deletion: deletion)
        guard model.activeLibrary == nil, model.viewingRecentlyDeleted == action.isTrashAction else { return }
        if receipt.issues.isEmpty {
            selectingBooks = false
            bookSelection.removeAll()
            let count = receipt.succeeded.count
            if count > 0 { model.showToast(.success, bookDockText("已处理 \(count) 本书")) }
        } else {
            let failedIDs = Set(receipt.issues.map(\.id))
            bookSelection = bookSelection.filter { failedIDs.contains($0.key) }
            let succeeded = receipt.succeeded.count
            let failed = bookSelection.count
            let reason = receipt.issues.first?.error.localizedDescription ?? ""
            model.alertMessage = bookDockText("已处理 \(succeeded) 本，\(failed) 本失败。") + "\n" + reason
        }
    }

    private func performUploadToServer(_ book: LibraryBookItem) async {
        guard let deviceBook = book.deviceBook, !model.isMigrating(book) else { return }
        do {
            let result = try await model.migrateDeviceBook(deviceBook.id, removeDeviceCopy: true)
            model.showToast(
                .success,
                bookDockText(result.removedDeviceCopy ? "已上传到服务器" : "已上传至服务器，本机副本已保留")
            )
        } catch is CancellationError {
        } catch let error as URLError where error.code == .cancelled {
        } catch let error as ServerError where error.code == "BOOK_DUPLICATE" {
            duplicateCleanupBook = book
        } catch {
            model.showError(error)
        }
    }

    private func performPurgeDuplicateBook(_ book: LibraryBookItem) async {
        guard let deviceBook = book.deviceBook else { return }
        do {
            try await model.purgeDuplicateDeviceBook(deviceBook.id)
            model.showToast(.success, bookDockText("已删除本机副本"))
        } catch {
            model.showError(error)
        }
    }
}

private struct BatchOrganizeBooksSheet: View {
    private enum ShelfOption: Hashable {
        case unchanged
        case clear
        case id(String)
    }

    private enum CategoryOption: Hashable {
        case unchanged
        case clear
        case existing([String])
        case custom
    }

    @Bindable var model: AppModel
    let books: [LibraryBookItem]
    let onApplied: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var shelfOption: ShelfOption = .unchanged
    @State private var categoryOption: CategoryOption = .unchanged
    @State private var customCategoryText = ""
    @State private var newTagText = ""
    @State private var addTags: [String] = []
    @State private var removeTags: [String] = []
    @State private var saving = false

    private var parsedCustomCategory: [String] {
        customCategoryText
            .split(separator: "/")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    private var hasAnyChange: Bool {
        shelfOption != .unchanged
            || (categoryOption != .unchanged && (categoryOption != .custom || !parsedCustomCategory.isEmpty))
            || !addTags.isEmpty
            || !removeTags.isEmpty
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker(bookDockText("书架"), selection: $shelfOption) {
                        Text(bookDockText("保持不变")).tag(ShelfOption.unchanged)
                        Text(bookDockText("移出书架")).tag(ShelfOption.clear)
                        ForEach(model.directoryShelves) { shelf in
                            Text(shelf.name).tag(ShelfOption.id(shelf.id))
                        }
                    }

                    Picker(bookDockText("分类"), selection: $categoryOption) {
                        Text(bookDockText("保持不变")).tag(CategoryOption.unchanged)
                        Text(bookDockText("清除分类")).tag(CategoryOption.clear)
                        ForEach(model.directoryCategories) { category in
                            Text(category.path.joined(separator: " / "))
                                .tag(CategoryOption.existing(category.path))
                        }
                        Text(bookDockText("自定义分类")).tag(CategoryOption.custom)
                    }

                    if categoryOption == .custom {
                        TextField(bookDockText("分类路径（用 / 分隔）"), text: $customCategoryText)
                    }
                }

                Section(bookDockText("添加标签")) {
                    HStack(spacing: 8) {
                        TextField(bookDockText("输入标签名"), text: $newTagText)
                            .onSubmit { appendNewTag() }
                        Button(bookDockText("添加")) {
                            appendNewTag()
                        }
                        .disabled(newTagText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }

                    if !addTags.isEmpty {
                        tagChipsRow(tags: addTags, selected: true) { tag in
                            addTags.removeAll { $0 == tag }
                        }
                    }

                    let suggestions = model.directoryTags.map(\.name).filter { !addTags.contains($0) }
                    if !suggestions.isEmpty {
                        tagChipsRow(tags: suggestions, selected: false) { tag in
                            addTag(tag)
                        }
                    }
                }

                if !model.directoryTags.isEmpty {
                    Section(bookDockText("移除标签")) {
                        let removable = model.directoryTags.map(\.name).filter { !addTags.contains($0) }
                        if !removable.isEmpty {
                            tagChipsRow(tags: removable, selectedSet: Set(removeTags)) { tag in
                                if removeTags.contains(tag) {
                                    removeTags.removeAll { $0 == tag }
                                } else {
                                    removeTags.append(tag)
                                }
                            }
                        }
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle(bookDockText("批量整理"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                    .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("应用")) {
                        Task { await applyChanges() }
                    }
                    .fontWeight(.semibold)
                    .disabled(!hasAnyChange || saving)
                }
            }
        }
        .tint(.primary)
    }

    @ViewBuilder
    private func tagChipsRow(tags: [String], selected: Bool, onTap: @escaping (String) -> Void) -> some View {
        DetailFlowLayout(spacing: 8, alignment: .leading) {
            ForEach(tags, id: \.self) { tag in
                Button {
                    onTap(tag)
                } label: {
                    HStack(spacing: 4) {
                        Text(tag)
                        if selected {
                            Image(systemName: "xmark.circle.fill")
                                .font(.caption2)
                        }
                    }
                    .font(.caption.weight(.medium))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(
                        selected ? Color.primary : Color(.tertiarySystemFill),
                        in: Capsule()
                    )
                    .foregroundStyle(selected ? Color(.systemBackground) : Color.primary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.vertical, 2)
    }

    @ViewBuilder
    private func tagChipsRow(tags: [String], selectedSet: Set<String>, onTap: @escaping (String) -> Void) -> some View {
        DetailFlowLayout(spacing: 8, alignment: .leading) {
            ForEach(tags, id: \.self) { tag in
                let isSelected = selectedSet.contains(tag)
                Button {
                    onTap(tag)
                } label: {
                    HStack(spacing: 4) {
                        Text(tag)
                        if isSelected {
                            Image(systemName: "checkmark")
                                .font(.caption2)
                        }
                    }
                    .font(.caption.weight(.medium))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(
                        isSelected ? Color.red.opacity(0.14) : Color(.tertiarySystemFill),
                        in: Capsule()
                    )
                    .foregroundStyle(isSelected ? Color.red : Color.primary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.vertical, 2)
    }

    private func appendNewTag() {
        let trimmed = newTagText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        addTag(trimmed)
        newTagText = ""
    }

    private func addTag(_ tag: String) {
        if !addTags.contains(tag) {
            addTags.append(tag)
        }
        removeTags.removeAll { $0 == tag }
    }

    private func applyChanges() async {
        saving = true
        defer { saving = false }

        let shelfUpdate: AppModel.FieldUpdate<String?> = switch shelfOption {
        case .unchanged: .unchanged
        case .clear: .set(nil)
        case .id(let id): .set(id)
        }

        let categoryUpdate: AppModel.FieldUpdate<[String]?> = switch categoryOption {
        case .unchanged: .unchanged
        case .clear: .set(nil)
        case .existing(let path): .set(path)
        case .custom: parsedCustomCategory.isEmpty ? .unchanged : .set(parsedCustomCategory)
        }

        let receipt = await model.organizeSelection(
            books,
            shelf: shelfUpdate,
            category: categoryUpdate,
            addTags: addTags,
            removeTags: removeTags
        )

        if !receipt.issues.isEmpty {
            model.showToast(.error, bookDockText("部分书籍整理失败"))
        }
        onApplied()
        dismiss()
    }
}

private struct BookDocumentPicker: UIViewControllerRepresentable {
    let onPick: (URL?) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onPick: onPick) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let controller = UIDocumentPickerViewController(forOpeningContentTypes: [.item], asCopy: true)
        controller.delegate = context.coordinator
        controller.allowsMultipleSelection = false
        return controller
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onPick: (URL?) -> Void

        init(onPick: @escaping (URL?) -> Void) { self.onPick = onPick }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            onPick(urls.first)
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            onPick(nil)
        }
    }
}

#if DEBUG
#Preview("书架 - 封面网格") {
    LibraryView(model: .preview())
}

#Preview("书架 - 空状态") {
    LibraryView(model: .preview(empty: true))
}

#Preview("书库 - 已有服务器缓存，正在加载本机书库") {
    let model = AppModel.preview()
    model.serverBookListing = .mirror
    return LibraryView(model: model, preparingDeviceLibrary: true)
}

#Preview("Library load failed") {
    let model = AppModel.preview(empty: true)
    model.deviceLibraryLoadError = bookDockText("无法访问本机书库数据库。请稍后重试。")
    return LibraryView(model: model)
}

#Preview("批量整理弹窗") {
    let previewModel = AppModel.preview()
    return BatchOrganizeBooksSheet(model: previewModel, books: previewModel.visibleBooks) {}
}

#Preview("最近删除 · 清理期限") {
    LibraryView(model: .previewRecentlyDeleted())
}
#endif

private struct LibrarySearchModifier<Suggestions: View>: ViewModifier {
    let enabled: Bool
    @Bindable var model: AppModel
    let onSearchChange: () -> Void
    let onSearchScopeChange: () -> Void
    @ViewBuilder let suggestions: () -> Suggestions

    func body(content: Content) -> some View {
        if enabled {
            content
                .searchable(
                    text: $model.searchText,
                    placement: .navigationBarDrawer(displayMode: .automatic),
                    prompt: bookDockText(model.searchScope == .full ? "搜索全部书籍信息" : "搜索书名、作者或系列")
                )
                .searchScopes($model.searchScope) {
                    Text(bookDockText("书名与作者")).tag(LibrarySearchScope.basic)
                    Text(bookDockText("全部信息")).tag(LibrarySearchScope.full)
                }
                .searchSuggestions {
                    if !model.searchHistory.isEmpty && model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        suggestions()
                    }
                }
                .onSubmit(of: .search) {
                    model.recordSearch(model.searchText)
                    model.applyFilters()
                }
                .onChange(of: model.searchText) { _, _ in
                    onSearchChange()
                }
                .onChange(of: model.searchScope) { _, _ in
                    onSearchScopeChange()
                }
        } else {
            content
        }
    }
}

private struct LibraryAtTopKey: PreferenceKey {
    static let defaultValue = false
    static func reduce(value: inout Bool, nextValue: () -> Bool) {
        value = nextValue()
    }
}

private extension View {
    @ViewBuilder
    func libraryScrollAnchor() -> some View {
        if #available(iOS 18.0, *) {
            id(RootScrollAnchor.top)
        } else {
            id(RootScrollAnchor.top).background {
                GeometryReader { geometry in
                    Color.clear.preference(key: LibraryAtTopKey.self, value: geometry.frame(in: .scrollView).minY >= -1)
                }
            }
        }
    }
}

private struct LibraryScrollModifier: ViewModifier {
    let refresh: () -> Void
    @State private var atTop = false

    func body(content: Content) -> some View {
        Group {
            if #available(iOS 18.0, *) {
                content.onScrollGeometryChange(for: Bool.self) { geometry in
                    geometry.contentOffset.y + geometry.contentInsets.top <= 1
                } action: { _, value in
                    atTop = value
                }
            } else {
                content.onPreferenceChange(LibraryAtTopKey.self) { atTop = $0 }
            }
        }
        .modifier(RootScrollModifier(atTop: atTop, refresh: refresh))
    }
}
