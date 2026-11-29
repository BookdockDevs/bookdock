import SwiftUI
import UniformTypeIdentifiers

struct LibraryView: View {
    @Bindable var model: AppModel
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.undoManager) private var undoManager

    @State private var showDirectory = false
    @State private var importing = false
    @State private var uploadToServer = false
    @State private var searchDebounceTask: Task<Void, Never>?
    @State private var selectedTrashBook: LibraryBookItem?
    @State private var confirmingPurgeBook: LibraryBookItem?
    @State private var detailBook: LibraryBookItem?
    @State private var createShelfForBook: LibraryBookItem?
    @State private var newShelfName = ""
    @State private var selectingBooks = false
    @State private var selectedBookIDs: Set<String> = []
    @State private var showBatchOrganizeSheet = false
    @State private var confirmingBatchDelete = false
    @State private var batchMutating = false
    @State private var uploadToServerBook: LibraryBookItem?
    @State private var duplicateCleanupBook: LibraryBookItem?
    @State private var uploadingBookToServer = false

    private var selectedBooks: [LibraryBookItem] {
        model.visibleBooks.filter { selectedBookIDs.contains($0.id) }
    }

    private var canSelectBooks: Bool {
        model.activeLibrary == nil && !model.viewingRecentlyDeleted && !model.visibleBooks.isEmpty
    }

    private var hasVisibleFilterChips: Bool {
        model.viewingRecentlyDeleted
            || model.activeLibrary != nil
            || model.selectedShelf != nil
            || model.selectedCategory != nil
            || model.selectedTag != nil
            || model.authorFilter != nil
            || model.seriesFilter != nil
            || model.sourceFilter != .all
            || model.formatFilter != nil
            || model.readStatusFilter != nil
    }

    private var gridColumns: [GridItem] {
        if horizontalSizeClass == .regular {
            let minWidth: CGFloat = model.viewMode == .grid3 ? 110 : 150
            return [GridItem(.adaptive(minimum: minWidth, maximum: 190), spacing: 16, alignment: .top)]
        }
        let count = model.viewMode == .grid3 ? 3 : 2
        let spacing: CGFloat = model.viewMode == .grid3 ? 12 : 16
        return Array(repeating: GridItem(.flexible(), spacing: spacing, alignment: .top), count: count)
    }

    var body: some View {
        NavigationStack {
            withDialogs(withSheets(libraryContent))
        }
        .tint(.primary)
    }

    private func withSheets<Content: View>(_ content: Content) -> some View {
        content
            .onChange(of: model.activeLibrary?.id) { _, newLibraryID in
                if newLibraryID != nil {
                    selectingBooks = false
                    selectedBookIDs.removeAll()
                }
            }
            .onChange(of: model.viewingRecentlyDeleted) { _, isTrash in
                if isTrash {
                    selectingBooks = false
                    selectedBookIDs.removeAll()
                }
            }
            .sheet(isPresented: $showBatchOrganizeSheet) {
                BatchOrganizeBooksSheet(model: model, books: selectedBooks) {
                    selectingBooks = false
                    selectedBookIDs.removeAll()
                }
            }
            .sheet(isPresented: $showDirectory) {
                LibraryDirectorySheet(model: model)
            }
            .navigationDestination(item: $detailBook) { book in
                BookDetailView(model: model, initialBook: book)
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.epub, .plainText]) { result in
                let shouldUpload = uploadToServer
                uploadToServer = false
                do {
                    let file = try result.get()
                    model.importBook(file, to: shouldUpload ? .server : .device)
                } catch {
                    model.alertMessage = error.localizedDescription
                }
            }
            .overlay {
                if model.busy {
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
                            model.showToast(.success, bookDockText("已移至「\(created.name)」"))
                        } catch {
                            model.alertMessage = error.localizedDescription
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
                            model.showToast(.success, bookDockText("已恢复《\(book.title)》"))
                        } catch {
                            model.alertMessage = error.localizedDescription
                        }
                    }
                }
                Button(bookDockText("彻底删除"), role: .destructive) {
                    confirmingPurgeBook = book
                }
                Button(bookDockText("取消"), role: .cancel) {}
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
                            model.showToast(.info, bookDockText("已彻底删除《\(book.title)》"))
                        } catch {
                            model.alertMessage = error.localizedDescription
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { _ in
                Text(bookDockText("此操作无法撤销。"))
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
        Group {
            if model.visibleBooks.isEmpty {
                emptyView
            } else if model.viewMode.isGrid {
                gridContent
            } else {
                listContent
            }
        }
        .navigationTitle(model.activeLibraryTitle)
        .searchable(
            text: $model.searchText,
            placement: .navigationBarDrawer(displayMode: .automatic),
            prompt: bookDockText("搜索书名或作者")
        )
        .searchSuggestions {
            if model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                searchSuggestionsContent
            }
        }
        .onSubmit(of: .search) {
            model.recordSearch(model.searchText)
            model.applyFilters()
        }
        .onChange(of: model.searchText) { _, _ in
            scheduleServerSearch()
        }
        .toolbar {
            libraryToolbar
        }
        .safeAreaInset(edge: .bottom) {
            selectionBottomBar
        }
    }

    @ToolbarContentBuilder
    private var libraryToolbar: some ToolbarContent {
        if selectingBooks {
            ToolbarItem(placement: .topBarLeading) {
                Button {
                    let allIDs = Set(model.visibleBooks.map(\.id))
                    if selectedBookIDs.count == allIDs.count && !allIDs.isEmpty {
                        selectedBookIDs.removeAll()
                    } else {
                        selectedBookIDs = allIDs
                    }
                } label: {
                    let allSelected = !model.visibleBooks.isEmpty && selectedBookIDs.count == model.visibleBooks.count
                    Text(bookDockText(allSelected ? "取消全选" : "全选"))
                }
            }

            ToolbarItem(placement: .topBarTrailing) {
                Button(bookDockText("完成")) {
                    selectingBooks = false
                    selectedBookIDs.removeAll()
                }
                .fontWeight(.semibold)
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
                filterMenu
                    .disabled(model.visibleBooks.isEmpty && !model.hasActiveFilters)
                if !model.viewingRecentlyDeleted {
                    importMenu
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
                    Text(bookDockText("已选 \(selectedBookIDs.count) 本"))
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                    Spacer()
                    Button {
                        showBatchOrganizeSheet = true
                    } label: {
                        Label(bookDockText("整理"), systemImage: "folder.badge.gearshape")
                            .font(.subheadline.weight(.medium))
                    }
                    .disabled(selectedBookIDs.isEmpty || batchMutating)

                    Button(role: .destructive) {
                        confirmingBatchDelete = true
                    } label: {
                        Label(bookDockText("删除"), systemImage: "trash")
                            .font(.subheadline.weight(.medium))
                    }
                    .disabled(selectedBookIDs.isEmpty || batchMutating)
                    .confirmationDialog(
                        bookDockText("删除选中的 \(selectedBookIDs.count) 本书？"),
                        isPresented: $confirmingBatchDelete,
                        titleVisibility: .visible
                    ) {
                        Button(bookDockText("删除"), role: .destructive) {
                            Task { await performBatchDelete() }
                        }
                        Button(bookDockText("取消"), role: .cancel) {}
                    }
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .background(.ultraThinMaterial)
            }
        }
    }

    private var gridContent: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if hasVisibleFilterChips {
                        activeFilterChips
                    }
                    LazyVGrid(columns: gridColumns, spacing: model.viewMode == .grid3 ? 16 : 20) {
                        ForEach(model.visibleBooks) { book in
                            Button {
                                if selectingBooks {
                                    toggleBookSelection(book.id)
                                } else {
                                    if !model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                        model.recordSearch(model.searchText)
                                    }
                                    if model.viewingRecentlyDeleted {
                                        selectedTrashBook = book
                                    } else {
                                        model.openBook(book)
                                    }
                                }
                            } label: {
                                BookGridCard(
                                    book: book,
                                    model: model,
                                    dense: model.viewMode == .grid3,
                                    isSelecting: selectingBooks,
                                    isSelected: selectedBookIDs.contains(book.id),
                                    onShowDetail: { detailBook = $0 },
                                    onMoveToShelf: {
                                        newShelfName = ""
                                        createShelfForBook = $0
                                    },
                                    onUploadToServer: { uploadToServerBook = $0 }
                                )
                            }
                            .buttonStyle(.plain)
                            .contextMenu {
                                if !selectingBooks {
                                    BookContextMenuContent(
                                        book: book,
                                        model: model,
                                        onShowDetail: { detailBook = $0 },
                                        onMoveToShelf: {
                                            newShelfName = ""
                                            createShelfForBook = $0
                                        },
                                        onUploadToServer: { uploadToServerBook = $0 }
                                    )
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 16)

                    Spacer(minLength: 16)

                    bookCountFooter
                }
                .padding(.top, 8)
                .frame(minHeight: geo.size.height, alignment: .top)
            }
            .refreshable {
                await refreshLibraryCatalog()
            }
        }
    }

    private var listContent: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    LazyVStack(spacing: 0) {
                        if hasVisibleFilterChips {
                            activeFilterChips
                                .padding(.bottom, 8)
                        }

                        ForEach(model.visibleBooks) { book in
                            Button {
                                if selectingBooks {
                                    toggleBookSelection(book.id)
                                } else {
                                    if !model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                        model.recordSearch(model.searchText)
                                    }
                                    if model.viewingRecentlyDeleted {
                                        selectedTrashBook = book
                                    } else {
                                        model.openBook(book)
                                    }
                                }
                            } label: {
                                BookListRow(
                                    book: book,
                                    model: model,
                                    isSelecting: selectingBooks,
                                    isSelected: selectedBookIDs.contains(book.id),
                                    onShowDetail: { detailBook = $0 },
                                    onMoveToShelf: {
                                        newShelfName = ""
                                        createShelfForBook = $0
                                    },
                                    onUploadToServer: { uploadToServerBook = $0 }
                                )
                                    .padding(.horizontal, 16)
                            }
                            .buttonStyle(.plain)
                            .contextMenu {
                                if !selectingBooks {
                                    BookContextMenuContent(
                                        book: book,
                                        model: model,
                                        onShowDetail: { detailBook = $0 },
                                        onMoveToShelf: {
                                            newShelfName = ""
                                            createShelfForBook = $0
                                        },
                                        onUploadToServer: { uploadToServerBook = $0 }
                                    )
                                }
                            }

                            Divider()
                                .padding(.leading, 84)
                        }
                    }

                    Spacer(minLength: 16)

                    bookCountFooter
                }
                .padding(.top, 4)
                .frame(minHeight: geo.size.height, alignment: .top)
            }
            .refreshable {
                await refreshLibraryCatalog()
            }
        }
    }

    private var bookCountFooter: some View {
        Text(bookDockText("\(model.visibleBooks.count) 本书"))
            .font(.footnote)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity)
            .padding(.bottom, 16)
    }

    @ViewBuilder
    private var emptyView: some View {
        if model.hasActiveFilters {
            VStack(spacing: 0) {
                if hasVisibleFilterChips {
                    activeFilterChips
                        .padding(.top, 8)
                }
                ContentUnavailableView {
                    Label(bookDockText("未找到匹配的书籍"), systemImage: "magnifyingglass")
                } description: {
                    Text(bookDockText("可以尝试调整搜索词或清除当前筛选条件。"))
                } actions: {
                    Button(bookDockText("清除筛选")) {
                        model.clearAllFilters()
                    }
                    .buttonStyle(.borderedProminent)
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
            }
        } else {
            ContentUnavailableView {
                Label(bookDockText("暂无书籍"), systemImage: "books.vertical")
            } description: {
                Text(bookDockText("导入 EPUB 或 TXT 即可开始阅读。"))
            } actions: {
                Button(bookDockText("添加书籍")) {
                    uploadToServer = model.defaultImportDestination == .server
                    importing = true
                }
                .buttonStyle(.borderedProminent)
            }
        }
    }

    private var activeFilterChips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                if model.viewingRecentlyDeleted {
                    filterChip(title: bookDockText("最近删除"), systemImage: "trash") {
                        model.switchLibrary(nil)
                    }
                }
                if let library = model.activeLibrary {
                    filterChip(title: bookDockText("书库: \(library.name)"), systemImage: "person.2") {
                        model.switchLibrary(nil)
                    }
                }
                if let shelf = model.selectedShelf {
                    filterChip(title: bookDockText("书架: \(shelf.name)"), systemImage: "tray") {
                        model.selectedShelf = nil
                        model.applyFilters()
                    }
                }
                if let category = model.selectedCategory {
                    let title = category.path.isEmpty
                        ? bookDockText("分类: 未分类")
                        : bookDockText("分类: \(category.path.joined(separator: " / "))")
                    filterChip(title: title, systemImage: "folder") {
                        model.selectedCategory = nil
                        model.applyFilters()
                    }
                }
                if let tag = model.selectedTag {
                    filterChip(title: bookDockText("标签: \(tag.name)"), systemImage: "tag") {
                        model.selectedTag = nil
                        model.applyFilters()
                    }
                }
                if let author = model.authorFilter {
                    filterChip(title: bookDockText("作者: \(author)"), systemImage: "person") {
                        model.authorFilter = nil
                        model.applyFilters()
                    }
                }
                if let series = model.seriesFilter {
                    filterChip(title: bookDockText("丛书: \(series)"), systemImage: "books.vertical") {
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
                if let status = model.readStatusFilter {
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
            if canSelectBooks {
                Button {
                    selectedBookIDs.removeAll()
                    selectingBooks = true
                } label: {
                    Label(bookDockText("选择书籍"), systemImage: "checkmark.circle")
                }
                Divider()
            }

            Picker(bookDockText("视图"), selection: $model.viewMode) {
                Label(bookDockText("两列网格"), systemImage: "square.grid.2x2").tag(LibraryViewMode.grid2)
                Label(bookDockText("三列网格"), systemImage: "square.grid.3x3").tag(LibraryViewMode.grid3)
                Label(bookDockText("列表"), systemImage: "list.bullet").tag(LibraryViewMode.list)
            }

            Menu {
                let fields = model.activeLibrary != nil ? BookSortField.catalogFields : BookSortField.personalFields
                ForEach(fields) { field in
                    Button {
                        if model.sortBy == field {
                            model.sortOrder = model.sortOrder == .asc ? .desc : .asc
                        } else {
                            model.sortBy = field
                            model.sortOrder = field.defaultOrder
                        }
                        model.applyFilters()
                    } label: {
                        HStack {
                            Text(field.label)
                            if model.sortBy == field {
                                Image(systemName: model.sortOrder == .asc ? "arrow.up" : "arrow.down")
                            }
                        }
                    }
                }
            } label: {
                Label(bookDockText("排序方式"), systemImage: "arrow.up.arrow.down")
            }

            if model.activeLibrary == nil && model.hasServerContext {
                Menu {
                    ForEach(LibrarySourceFilter.allCases) { source in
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

            if model.activeLibrary == nil {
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
                    let next = !model.showsHiddenBooks
                    Task {
                        do {
                            try await model.setShowsHiddenBooks(next)
                        } catch {
                            model.alertMessage = error.localizedDescription
                        }
                    }
                } label: {
                    Label(bookDockText("显示隐藏内容"), systemImage: model.showsHiddenBooks ? "eye" : "eye.slash")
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

    @ViewBuilder
    private var importMenu: some View {
        if model.allowsServerUpload {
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

    private func refreshLibraryCatalog() async {
        if model.viewingRecentlyDeleted {
            try? await model.refreshRecentlyDeleted()
            return
        }
        if model.activeLibrary == nil {
            model.reloadDeviceBooks()
        }
        if model.isConnected, let library = model.activeLibrary ?? model.privateLibrary {
            do {
                _ = try await model.syncLibraryCatalog(library)
            } catch is CancellationError {
                return
            } catch {
                try? await model.reloadActiveContext(includeDirectory: false)
            }
        }
    }

    private func toggleBookSelection(_ id: String) {
        if selectedBookIDs.contains(id) {
            selectedBookIDs.remove(id)
        } else {
            selectedBookIDs.insert(id)
        }
    }

    private func performBatchDelete() async {
        let targets = selectedBooks
        guard !targets.isEmpty else { return }
        batchMutating = true
        defer { batchMutating = false }

        let receipt = await model.deleteSelection(targets)
        model.registerBatchDeleteUndo(receipt, undoManager: undoManager)
        if receipt.issues.isEmpty {
            model.showToast(.info, bookDockText("已删除 \(receipt.succeeded.count) 本书"))
        } else {
            model.showToast(.error, bookDockText("部分书籍删除失败"))
        }
        selectingBooks = false
        selectedBookIDs.removeAll()
    }

    private func performUploadToServer(_ book: LibraryBookItem) async {
        guard let deviceBook = book.deviceBook, !uploadingBookToServer else { return }
        uploadingBookToServer = true
        defer { uploadingBookToServer = false }
        do {
            let result = try await model.migrateDeviceBook(deviceBook.id, removeDeviceCopy: true)
            model.showToast(
                .success,
                bookDockText(result.removedDeviceCopy ? "已上传到服务器" : "已上传至服务器，本机副本已保留")
            )
        } catch let error as ServerError where error.code == "BOOK_DUPLICATE" {
            duplicateCleanupBook = book
        } catch {
            model.alertMessage = error.localizedDescription
        }
    }

    private func performPurgeDuplicateBook(_ book: LibraryBookItem) async {
        guard let deviceBook = book.deviceBook else { return }
        do {
            try await model.purgeDuplicateDeviceBook(deviceBook.id)
            model.showToast(.success, bookDockText("已删除本机副本"))
        } catch {
            model.alertMessage = error.localizedDescription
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
                Section(bookDockText("书架")) {
                    Picker(bookDockText("书架"), selection: $shelfOption) {
                        Text(bookDockText("保持不变")).tag(ShelfOption.unchanged)
                        Text(bookDockText("移出书架")).tag(ShelfOption.clear)
                        ForEach(model.directoryShelves) { shelf in
                            Text(shelf.name).tag(ShelfOption.id(shelf.id))
                        }
                    }
                }

                Section(bookDockText("分类")) {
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
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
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
    }

    @ViewBuilder
    private func tagChipsRow(tags: [String], selectedSet: Set<String>, onTap: @escaping (String) -> Void) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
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

        if receipt.issues.isEmpty {
            let count = max(receipt.succeeded.count, receipt.instance?.succeeded ?? 0)
            model.showToast(.success, bookDockText("已整理 \(count) 本书"))
        } else {
            model.showToast(.error, bookDockText("部分书籍整理失败"))
        }
        onApplied()
        dismiss()
    }
}

#if DEBUG
#Preview("书架 - 封面网格") {
    LibraryView(model: .preview())
}

#Preview("书架 - 空状态") {
    LibraryView(model: .preview(empty: true))
}

#Preview("批量整理弹窗") {
    let previewModel = AppModel.preview()
    return BatchOrganizeBooksSheet(model: previewModel, books: previewModel.visibleBooks) {}
}
#endif
