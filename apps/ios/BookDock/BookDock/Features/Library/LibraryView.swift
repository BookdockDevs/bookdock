import SwiftUI
import UniformTypeIdentifiers

struct LibraryView: View {
    @Bindable var model: AppModel
    @Binding var showConnectSheet: Bool
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @State private var showDirectory = false
    @State private var importing = false
    @State private var uploadToServer = false
    @State private var searchDebounceTask: Task<Void, Never>?
    @State private var selectedTrashBook: LibraryBookItem?
    @State private var confirmingPurgeBook: LibraryBookItem?
    @State private var detailBook: LibraryBookItem?
    @State private var createShelfForBook: LibraryBookItem?
    @State private var newShelfName = ""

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
            .sheet(isPresented: $showDirectory) {
                LibraryDirectorySheet(model: model)
            }
            .navigationDestination(item: $detailBook) { book in
                BookDetailView(model: model, initialBook: book)
            }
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
            .confirmationDialog(
                bookDockText("确定彻底删除这本书吗？"),
                isPresented: Binding(
                    get: { confirmingPurgeBook != nil },
                    set: { if !$0 { confirmingPurgeBook = nil } }
                ),
                titleVisibility: .visible,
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
            } message: { book in
                Text(book.title)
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
    }

    private var gridContent: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if model.hasActiveFilters || model.viewingRecentlyDeleted {
                        activeFilterChips
                    }
                    LazyVGrid(columns: gridColumns, spacing: model.viewMode == .grid3 ? 16 : 20) {
                        ForEach(model.visibleBooks) { book in
                            Button {
                                if !model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                    model.recordSearch(model.searchText)
                                }
                                if model.viewingRecentlyDeleted {
                                    selectedTrashBook = book
                                } else {
                                    model.openBook(book)
                                }
                            } label: {
                                BookGridCard(
                                    book: book,
                                    model: model,
                                    dense: model.viewMode == .grid3,
                                    onShowDetail: { detailBook = $0 },
                                    onMoveToShelf: {
                                        newShelfName = ""
                                        createShelfForBook = $0
                                    }
                                )
                            }
                            .buttonStyle(.plain)
                            .contextMenu {
                                BookContextMenuContent(
                                    book: book,
                                    model: model,
                                    onShowDetail: { detailBook = $0 },
                                    onMoveToShelf: {
                                        newShelfName = ""
                                        createShelfForBook = $0
                                    }
                                )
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
        }
    }

    private var listContent: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    LazyVStack(spacing: 0) {
                        if model.hasActiveFilters || model.viewingRecentlyDeleted {
                            activeFilterChips
                                .padding(.bottom, 8)
                        }

                        ForEach(model.visibleBooks) { book in
                            Button {
                                if !model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                    model.recordSearch(model.searchText)
                                }
                                if model.viewingRecentlyDeleted {
                                    selectedTrashBook = book
                                } else {
                                    model.openBook(book)
                                }
                            } label: {
                                BookListRow(
                                    book: book,
                                    model: model,
                                    onShowDetail: { detailBook = $0 },
                                    onMoveToShelf: {
                                        newShelfName = ""
                                        createShelfForBook = $0
                                    }
                                )
                                    .padding(.horizontal, 16)
                            }
                            .buttonStyle(.plain)
                            .contextMenu {
                                BookContextMenuContent(
                                    book: book,
                                    model: model,
                                    onShowDetail: { detailBook = $0 },
                                    onMoveToShelf: {
                                        newShelfName = ""
                                        createShelfForBook = $0
                                    }
                                )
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
                activeFilterChips
                    .padding(.top, 8)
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
                    filterChip(title: bookDockText("分类: \(category.path.joined(separator: " / "))"), systemImage: "folder") {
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
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(Color.accentColor.opacity(0.12), in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private var filterMenu: some View {
        Menu {
            Picker(bookDockText("视图"), selection: $model.viewMode) {
                Label(bookDockText("两列网格"), systemImage: "square.grid.2x2").tag(LibraryViewMode.grid2)
                Label(bookDockText("三列网格"), systemImage: "square.grid.3x3").tag(LibraryViewMode.grid3)
                Label(bookDockText("列表"), systemImage: "list.bullet").tag(LibraryViewMode.list)
            }

            Menu(bookDockText("排序方式")) {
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
            }

            if model.activeLibrary == nil && model.hasServerContext {
                Menu(bookDockText("来源")) {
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
                }
            }

            Menu(bookDockText("格式")) {
                formatButton(nil, title: bookDockText("全部格式"))
                formatButton("epub", title: "EPUB")
                formatButton("txt", title: "TXT")
            }

            if model.activeLibrary == nil {
                Menu(bookDockText("阅读状态")) {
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
}

#if DEBUG
#Preview("书架 - 封面网格") {
    LibraryView(model: .preview(), showConnectSheet: .constant(false))
}

#Preview("书架 - 空状态") {
    LibraryView(model: .preview(empty: true), showConnectSheet: .constant(false))
}
#endif
