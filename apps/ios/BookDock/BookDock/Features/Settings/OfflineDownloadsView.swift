import SwiftUI

struct OfflineDownloadsView: View {
    @Bindable var model: AppModel
    @State private var confirmingClearAll = false
    @State private var pendingTrashDeviceBook: DeviceBook?
    @State private var loaded = false
    @State private var deviceBookSizes: [UUID: Int64] = [:]

    private var downloadedTotalBytes: Int64 {
        model.cachedServerBooks.reduce(0) { $0 + $1.bytes }
    }

    private var deviceTotalBytes: Int64 {
        deviceBookSizes.values.reduce(0, +)
    }

    private func sectionHeader(title: String, count: Int, bytes: Int64) -> String {
        let countText = String(format: bookDockText("共 %lld 本"), Int64(count))
        guard bytes > 0 else { return "\(title) · \(countText)" }
        let sizeText = ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
        return "\(title) · \(countText) · \(sizeText)"
    }

    var body: some View {
        Group {
            if model.cachedServerBooks.isEmpty && model.deviceBooks.isEmpty {
                if !loaded {
                    ProgressView()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ContentUnavailableView {
                        Label(bookDockText("暂无本地与离线书籍"), systemImage: "internaldrive")
                    } description: {
                        Text(bookDockText("本机导入的书籍和已缓存的服务器书籍会显示在这里。"))
                    }
                }
            } else {
                List {
                    if !model.cachedServerBooks.isEmpty {
                        Section {
                            ForEach(model.cachedServerBooks) { cached in
                                row(for: cached)
                            }
                            .onDelete(perform: deleteBooks)
                        } header: {
                            Text(sectionHeader(title: bookDockText("服务器书籍缓存"), count: model.cachedServerBooks.count, bytes: downloadedTotalBytes))
                        } footer: {
                            Text(bookDockText("移除离线缓存仅删除本机副本，云端书库不受影响。"))
                        }
                    }

                    if !model.deviceBooks.isEmpty {
                        Section {
                            ForEach(model.deviceBooks) { book in
                                deviceRow(for: book)
                            }
                        } header: {
                            Text(sectionHeader(title: bookDockText("本机书籍"), count: model.deviceBooks.count, bytes: deviceTotalBytes))
                        } footer: {
                            Text(bookDockText("删除本机书籍会将其移入「最近删除」。"))
                        }
                    }
                }
                .listStyle(.insetGrouped)
            }
        }
        .navigationTitle(bookDockText("存储管理"))
        .task {
            let books = model.deviceBooks
            async let refresh: Void? = try? await model.refreshCachedServerBooks()
            let sizes = await Task.detached(priority: .utility) {
                var result: [UUID: Int64] = [:]
                for book in books {
                    result[book.id] = (try? DeviceLibrary.storageBytes(in: book.directory)) ?? 0
                }
                return result
            }.value
            _ = await refresh
            deviceBookSizes = sizes
            loaded = true
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !model.cachedServerBooks.isEmpty {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if model.cachedServerBooks.count > 1 {
                            Button(bookDockText("清空书籍缓存")) {
                            confirmingClearAll = true
                        }
                    }
                    EditButton()
                }
            }
        }
        .confirmationDialog(
            bookDockText("清除全部书籍缓存"),
            isPresented: $confirmingClearAll,
            titleVisibility: .visible
        ) {
            Button(bookDockText("全部移除"), role: .destructive) {
                clearAll()
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(String(format: bookDockText("将移除本机上的 %lld 本离线缓存，云端书库不受影响。"), Int64(model.cachedServerBooks.count)))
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
            Button(role: .destructive) {
                model.removeDownload(book)
            } label: {
                Label(bookDockText("移除离线缓存"), systemImage: "trash")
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
            Button(role: .destructive) {
                pendingTrashDeviceBook = book
            } label: {
                Label(bookDockText("移至最近删除"), systemImage: "trash")
            }
        }
    }

    private func deleteBooks(at offsets: IndexSet) {
        model.clearCachedBooks(offsets.map { model.cachedServerBooks[$0].book })
    }

    private func clearAll() {
        model.clearCachedBooks(model.cachedServerBooks.map(\.book))
    }
}

#if DEBUG
#Preview("离线书籍") {
    NavigationStack {
        OfflineDownloadsView(model: .preview())
    }
}
#endif
