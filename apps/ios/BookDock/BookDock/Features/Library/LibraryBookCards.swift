import SwiftUI

struct BookGridCard: View {
    let book: LibraryBookItem
    let model: AppModel
    var dense = false

    private var progressText: String? {
        guard let progress = book.progress, progress > 0.005 else { return nil }
        let percent = min(100, max(1, Int((progress * 100).rounded())))
        return "\(percent)%"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            BookCoverView(book: book, server: model.server, dense: dense)
                .shadow(color: .black.opacity(0.08), radius: 6, y: 3)

            HStack(spacing: 6) {
                if let progressText {
                    Text(progressText)
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }

                Spacer(minLength: 4)

                if book.isDevice {
                    Image(systemName: "iphone")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .accessibilityLabel(bookDockText("本机"))
                } else if !book.isDownloaded && model.isConnected {
                    Image(systemName: "icloud")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .accessibilityLabel(bookDockText("云端"))
                }

                Menu {
                    BookContextMenuContent(book: book, model: model)
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .frame(width: 24, height: 20, alignment: .trailing)
                        .contentShape(Rectangle())
                }
                .accessibilityLabel(bookDockText("更多操作"))
            }
            .frame(minHeight: 20)
        }
        .contentShape(Rectangle())
    }
}

struct BookListRow: View {
    let book: LibraryBookItem
    let model: AppModel

    private var progressText: String? {
        guard let progress = book.progress, progress > 0.005 else { return nil }
        let percent = min(100, max(1, Int((progress * 100).rounded())))
        return "\(percent)%"
    }

    var body: some View {
        HStack(spacing: 14) {
            BookCoverView(book: book, server: model.server, compact: true)
                .frame(width: 54)
                .shadow(color: .black.opacity(0.08), radius: 4, y: 2)

            VStack(alignment: .leading, spacing: 4) {
                Text(book.title)
                    .font(.body.weight(.medium))
                    .foregroundStyle(.primary)
                    .lineLimit(2)

                Text(book.author ?? book.format.uppercased())
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)

                HStack(spacing: 8) {
                    if let progressText {
                        Text(progressText)
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }

                    Spacer(minLength: 4)

                    if book.isDevice {
                        Image(systemName: "iphone")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .accessibilityLabel(bookDockText("本机"))
                    } else if !book.isDownloaded && model.isConnected {
                        Image(systemName: "icloud")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .accessibilityLabel(bookDockText("云端"))
                    }

                    Menu {
                        BookContextMenuContent(book: book, model: model)
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .frame(width: 24, height: 20, alignment: .trailing)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(bookDockText("更多操作"))
                }
                .padding(.top, 2)
            }
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
    }
}

struct BookContextMenuContent: View {
    let book: LibraryBookItem
    let model: AppModel

    var body: some View {
        if model.viewingRecentlyDeleted {
            Button {
                Task {
                    do {
                        try await model.restoreFromTrash(book)
                        model.showToast(.success, bookDockText("已恢复《\(book.title)》"))
                    } catch {
                        model.alertMessage = error.localizedDescription
                    }
                }
            } label: {
                Label(bookDockText("恢复"), systemImage: "arrow.uturn.backward")
            }

            Button(role: .destructive) {
                Task {
                    do {
                        try await model.permanentlyDeleteFromTrash(book)
                        model.showToast(.info, bookDockText("已彻底删除《\(book.title)》"))
                    } catch {
                        model.alertMessage = error.localizedDescription
                    }
                }
            } label: {
                Label(bookDockText("彻底删除"), systemImage: "trash.slash")
            }
        } else {
            Button {
                model.openBook(book)
            } label: {
                Label(bookDockText("开始阅读"), systemImage: "book")
            }

            if let serverBook = book.serverBook {
                if book.isDownloaded {
                    Button(role: .destructive) {
                        model.removeDownload(serverBook)
                    } label: {
                        Label(bookDockText("移除离线缓存"), systemImage: "icloud.slash")
                    }
                } else {
                    Button {
                        model.downloadBook(serverBook)
                    } label: {
                        Label(bookDockText("下载供离线阅读"), systemImage: "arrow.down.circle")
                    }
                }
            }

            if book.serverBook == nil || (model.activeLibrary == nil && model.isConnected) {
                Divider()
                Button(role: .destructive) {
                    Task {
                        do {
                            try await model.moveToTrash(book)
                            model.showToast(.info, bookDockText("已删除《\(book.title)》"))
                        } catch {
                            model.alertMessage = error.localizedDescription
                        }
                    }
                } label: {
                    Label(bookDockText("删除"), systemImage: "trash")
                }
            }
        }
    }
}
