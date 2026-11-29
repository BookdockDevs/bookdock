import SwiftUI

struct OfflineDownloadsView: View {
    @Bindable var model: AppModel
    @State private var confirmingClearAll = false

    private var totalBytes: Int64 {
        model.downloadedBooks.reduce(into: Int64(0)) { partial, book in
            if let size = book.size, size > 0 {
                partial += Int64(size)
            }
        }
    }

    private var sectionHeaderTitle: String {
        let countText = String(format: bookDockText("共 %lld 本"), Int64(model.downloadedBooks.count))
        guard totalBytes > 0 else { return countText }
        let sizeText = ByteCountFormatter.string(fromByteCount: totalBytes, countStyle: .file)
        return "\(countText) · \(sizeText)"
    }

    var body: some View {
        Group {
            if model.downloadedBooks.isEmpty {
                ContentUnavailableView {
                    Label(bookDockText("暂无离线书籍"), systemImage: "arrow.down.circle")
                } description: {
                    Text(bookDockText("在书库中长按书籍或从详情页下载，即可离线阅读。"))
                }
            } else {
                List {
                    Section {
                        ForEach(model.downloadedBooks) { book in
                            row(for: book)
                        }
                        .onDelete(perform: deleteBooks)
                    } header: {
                        Text(sectionHeaderTitle)
                    }
                }
                .listStyle(.insetGrouped)
            }
        }
        .navigationTitle(bookDockText("离线书籍"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !model.downloadedBooks.isEmpty {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if model.downloadedBooks.count > 1 {
                        Button(bookDockText("清空")) {
                            confirmingClearAll = true
                        }
                    }
                    EditButton()
                }
            }
        }
        .confirmationDialog(
            bookDockText("移除全部离线书籍"),
            isPresented: $confirmingClearAll,
            titleVisibility: .visible
        ) {
            Button(bookDockText("全部移除"), role: .destructive) {
                clearAll()
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(String(format: bookDockText("将移除本机上的 %lld 本离线缓存，云端书库不受影响。"), Int64(model.downloadedBooks.count)))
        }
    }

    private func row(for book: ServerBook) -> some View {
        let item = LibraryBookItem.server(book, downloaded: true)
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
                    if let size = book.size, size > 0 {
                        Text("·")
                        Text(ByteCountFormatter.string(fromByteCount: Int64(size), countStyle: .file))
                    }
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

    private func deleteBooks(at offsets: IndexSet) {
        let targets = offsets.map { model.downloadedBooks[$0] }
        for book in targets {
            model.removeDownload(book)
        }
    }

    private func clearAll() {
        for book in model.downloadedBooks {
            model.removeDownload(book)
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
