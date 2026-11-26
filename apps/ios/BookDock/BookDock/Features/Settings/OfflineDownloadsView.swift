import SwiftUI

struct OfflineDownloadsView: View {
    @Bindable var model: AppModel

    var body: some View {
        Group {
            if model.downloadedBooks.isEmpty {
                ContentUnavailableView {
                    Label(bookDockText("暂无离线书籍"), systemImage: "arrow.down.circle")
                } description: {
                    Text(bookDockText("在书库中长按或点击云端书籍菜单即可下载供离线阅读。"))
                }
            } else {
                List {
                    ForEach(model.downloadedBooks) { book in
                        row(for: book)
                    }
                }
                .listStyle(.insetGrouped)
            }
        }
        .navigationTitle(bookDockText("已下载离线书籍"))
        .navigationBarTitleDisplayMode(.inline)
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
                .font(.caption2)
                .foregroundStyle(.tertiary)
            }

            Spacer(minLength: 8)

            Button(role: .destructive) {
                model.removeDownload(book)
            } label: {
                Image(systemName: "trash")
                    .foregroundStyle(.red)
                    .frame(width: 32, height: 32)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(bookDockText("移除离线缓存"))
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
}

#if DEBUG
#Preview("离线下载") {
    NavigationStack {
        OfflineDownloadsView(model: .preview())
    }
}
#endif
