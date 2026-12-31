import SwiftUI

struct OfflineDownloadsView: View {
    private enum StorageEntryID: Hashable {
        case cached(String)
        case device(UUID)
    }

    @Bindable var model: AppModel
    @State private var editMode: EditMode = .inactive
    @State private var selection: Set<StorageEntryID> = []
    @State private var confirmingBatchDelete = false
    @State private var pendingTrashDeviceBook: DeviceBook?
    @State private var loaded = false
    @State private var loadError: String?
    @State private var retry = 0
    @State private var deviceBookSizes: [UUID: Int64] = [:]

    private var downloadedTotalBytes: Int64 {
        model.cachedServerBooks.reduce(0) { $0 + $1.bytes }
    }

    private var deviceTotalBytes: Int64 {
        deviceBookSizes.values.reduce(0, +)
    }

    private var allSelectableIDs: Set<StorageEntryID> {
        var ids = Set<StorageEntryID>()
        for cached in model.cachedServerBooks {
            ids.insert(.cached(cached.book.id))
        }
        for book in model.deviceBooks {
            ids.insert(.device(book.id))
        }
        return ids
    }

    private var activeSelection: Set<StorageEntryID> {
        selection.intersection(allSelectableIDs)
    }

    private var selectedCachedBooks: [ServerBook] {
        model.cachedServerBooks.compactMap { cached in
            activeSelection.contains(.cached(cached.book.id)) ? cached.book : nil
        }
    }

    private var selectedDeviceBooks: [DeviceBook] {
        model.deviceBooks.filter { activeSelection.contains(.device($0.id)) }
    }

    private var hasAnyBooks: Bool {
        !model.cachedServerBooks.isEmpty || !model.deviceBooks.isEmpty
    }

    private func sectionHeader(title: String, count: Int, bytes: Int64) -> String {
        let countText = String(format: bookDockText("共 %lld 本"), Int64(count))
        guard bytes > 0 else { return "\(title) · \(countText)" }
        let sizeText = ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
        return "\(title) · \(countText) · \(sizeText)"
    }

    var body: some View {
        Group {
            if !hasAnyBooks {
                if let loadError {
                    VStack(spacing: 10) {
                        Text(loadError).foregroundStyle(.secondary)
                        Button(bookDockText("重试")) { retry += 1 }
                            .buttonStyle(.bordered)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if !loaded {
                    DelayedLoadingView(active: true) {
                        ProgressView()
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                } else {
                    ContentUnavailableView {
                        Label(bookDockText("暂无本地与离线书籍"), systemImage: "internaldrive")
                    } description: {
                        Text(bookDockText("本机导入的书籍和已缓存的服务器书籍会显示在这里。"))
                    }
                }
            } else {
                List(selection: editMode.isEditing ? $selection : nil) {
                    if !model.cachedServerBooks.isEmpty {
                        Section {
                            ForEach(model.cachedServerBooks) { cached in
                                row(for: cached)
                                    .tag(StorageEntryID.cached(cached.book.id))
                            }
                        } header: {
                            Text(sectionHeader(title: bookDockText("服务器书籍缓存"), count: model.cachedServerBooks.count, bytes: downloadedTotalBytes))
                        }
                    }

                    if !model.deviceBooks.isEmpty {
                        Section {
                            ForEach(model.deviceBooks) { book in
                                deviceRow(for: book)
                                    .tag(StorageEntryID.device(book.id))
                            }
                        } header: {
                            Text(sectionHeader(title: bookDockText("本机书籍"), count: model.deviceBooks.count, bytes: deviceTotalBytes))
                        }
                    }
                }
                .listStyle(.insetGrouped)
            }
        }
        .environment(\.editMode, $editMode)
        .navigationTitle(bookDockText("存储管理"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if hasAnyBooks || editMode.isEditing {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(editMode.isEditing ? bookDockText("完成") : bookDockText("选择")) {
                        withAnimation {
                            if editMode.isEditing {
                                editMode = .inactive
                                selection.removeAll()
                            } else {
                                editMode = .active
                            }
                        }
                    }
                }
            }
        }
        .safeAreaInset(edge: .bottom) {
            if editMode.isEditing {
                selectionBar
            }
        }
        .onChange(of: model.server?.account) { _, _ in
            loaded = false
            retry += 1
        }
        .task(id: retry) {
            loadError = nil
            let account = model.server?.account
            let books = model.deviceBooks
            async let refresh: Void = model.refreshCachedServerBooks()
            let sizes = await Task.detached(priority: .utility) {
                var result: [UUID: Int64] = [:]
                for book in books {
                    result[book.id] = (try? DeviceLibrary.storageBytes(in: book.directory)) ?? 0
                }
                return result
            }.value
            do {
                try await refresh
            } catch {
                guard !Task.isCancelled, !BookDockServer.isCancellation(error), account == model.server?.account else { return }
                if !hasAnyBooks { loadError = BookDockServer.userFacingMessage(for: error) }
            }
            guard !Task.isCancelled, account == model.server?.account else { return }
            deviceBookSizes = sizes
            loaded = true
        }
        .onChange(of: allSelectableIDs) { _, valid in
            selection.formIntersection(valid)
            if valid.isEmpty && editMode.isEditing {
                editMode = .inactive
            }
        }
        .confirmationDialog(
            batchDeleteTitle,
            isPresented: $confirmingBatchDelete,
            titleVisibility: .visible
        ) {
            Button(batchDeleteActionTitle, role: .destructive) {
                performBatchDelete()
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(batchDeleteMessage)
        }
        .confirmationDialog(
            bookDockText("移入「最近删除」？"),
            isPresented: Binding(
                get: { pendingTrashDeviceBook != nil },
                set: { if !$0 { pendingTrashDeviceBook = nil } }
            ),
            titleVisibility: .visible,
            presenting: pendingTrashDeviceBook
        ) { book in
            Button(bookDockText("移至最近删除"), role: .destructive) {
                pendingTrashDeviceBook = nil
                Task {
                    _ = await model.deleteSelection([.device(book, readStatus: model.deviceReadStatuses[book.id] ?? .idle)])
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                pendingTrashDeviceBook = nil
            }
        } message: { book in
            Text(String(format: bookDockText("《%@》将移入「最近删除」，可在保留期内恢复。"), book.title))
        }
    }

    private var selectionBar: some View {
        let selected = activeSelection
        let allSelected = !allSelectableIDs.isEmpty && selected == allSelectableIDs
        return HStack {
            Button(allSelected ? bookDockText("取消全选") : bookDockText("全选")) {
                selection = allSelected ? [] : allSelectableIDs
            }
            .disabled(allSelectableIDs.isEmpty)

            Spacer()

            Text(String(format: bookDockText("已选 %lld 本"), Int64(selected.count)))
                .font(.subheadline)
                .foregroundStyle(.secondary)

            Spacer()

            Button(bookDockText("删除"), role: .destructive) {
                confirmingBatchDelete = true
            }
            .disabled(selected.isEmpty)
        }
        .padding(.horizontal)
        .padding(.vertical, 12)
        .background(.bar)
    }

    private var batchDeleteTitle: String {
        let cachedCount = selectedCachedBooks.count
        let deviceCount = selectedDeviceBooks.count
        if cachedCount > 0 && deviceCount == 0 {
            return String(format: bookDockText("移除所选的 %lld 本离线缓存？"), Int64(cachedCount))
        }
        if deviceCount > 0 && cachedCount == 0 {
            return bookDockText("移入「最近删除」？")
        }
        return String(format: bookDockText("清理所选的 %lld 本书籍？"), Int64(cachedCount + deviceCount))
    }

    private var batchDeleteActionTitle: String {
        let cachedCount = selectedCachedBooks.count
        let deviceCount = selectedDeviceBooks.count
        if cachedCount > 0 && deviceCount == 0 {
            return bookDockText("移除离线缓存")
        }
        if deviceCount > 0 && cachedCount == 0 {
            return bookDockText("移至最近删除")
        }
        return bookDockText("确认清理")
    }

    private var batchDeleteMessage: String {
        let cachedCount = selectedCachedBooks.count
        let deviceCount = selectedDeviceBooks.count
        if cachedCount > 0 && deviceCount == 0 {
            return bookDockText("移除离线缓存仅删除本机副本，云端书库不受影响。")
        }
        if deviceCount > 0 && cachedCount == 0 {
            return String(format: bookDockText("所选的 %lld 本本机书籍将移入「最近删除」，可在保留期内恢复。"), Int64(deviceCount))
        }
        return String(
            format: bookDockText("将移除 %lld 本服务器离线缓存（云端书库不受影响），并将 %lld 本本机书籍移入「最近删除」。"),
            Int64(cachedCount),
            Int64(deviceCount)
        )
    }

    private func performBatchDelete() {
        let cachedToClear = selectedCachedBooks
        let deviceToTrash = selectedDeviceBooks
        selection.removeAll()
        editMode = .inactive
        if !cachedToClear.isEmpty {
            model.clearCachedBooks(cachedToClear)
        }
        if !deviceToTrash.isEmpty {
            let items = deviceToTrash.map { book in
                LibraryBookItem.device(book, readStatus: model.deviceReadStatuses[book.id] ?? .idle)
            }
            Task {
                _ = await model.deleteSelection(items)
            }
        }
    }

    private func row(for cached: RemoteReadingStore.CachedBook) -> some View {
        let book = cached.book
        let item = LibraryBookItem.server(book, downloaded: cached.isComplete)
        return HStack(spacing: 12) {
            BookCoverView(book: item, server: model.server, compact: true)
                .frame(width: 44, height: 62)

            VStack(alignment: .leading, spacing: 4) {
                Text(item.title)
                    .font(.subheadline.weight(.medium))
                    .lineLimit(2)

                if let author = item.author, !author.isEmpty {
                    Text(author)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                HStack(spacing: 6) {
                    Text(cached.isComplete ? bookDockText("全本缓存") : bookDockText("部分缓存"))
                    Text("·")
                    Text(ByteCountFormatter.string(fromByteCount: cached.bytes, countStyle: .file))
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }

            Spacer(minLength: 0)
        }
        .padding(.vertical, 2)
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
            if !editMode.isEditing {
                Button(role: .destructive) {
                    model.removeDownload(book)
                } label: {
                    Label(bookDockText("移除离线缓存"), systemImage: "trash")
                }
            }
        }
    }

    private func deviceRow(for book: DeviceBook) -> some View {
        let item = LibraryBookItem.device(book, readStatus: model.deviceReadStatuses[book.id] ?? .idle)
        let size = deviceBookSizes[book.id] ?? 0
        return HStack(spacing: 12) {
            BookCoverView(book: item, server: model.server, compact: true)
                .frame(width: 44, height: 62)

            VStack(alignment: .leading, spacing: 4) {
                Text(item.title)
                    .font(.subheadline.weight(.medium))
                    .lineLimit(2)

                if let author = item.author, !author.isEmpty {
                    Text(author)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                HStack(spacing: 6) {
                    Text(book.format.uppercased())
                    if size > 0 {
                        Text("·")
                        Text(ByteCountFormatter.string(fromByteCount: size, countStyle: .file))
                    }
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }

            Spacer(minLength: 0)
        }
        .padding(.vertical, 2)
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if !editMode.isEditing {
                Button(role: .destructive) {
                    pendingTrashDeviceBook = book
                } label: {
                    Label(bookDockText("移至最近删除"), systemImage: "trash")
                }
            }
        }
    }
}

#if DEBUG
#Preview("离线书籍") {
    NavigationStack {
        OfflineDownloadsView(model: .preview())
    }
}
#endif
