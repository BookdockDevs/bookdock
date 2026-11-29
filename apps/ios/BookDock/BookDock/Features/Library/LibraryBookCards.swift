import SwiftUI

struct BookGridCard: View {
    let book: LibraryBookItem
    let model: AppModel
    var dense = false
    var isSelecting = false
    var isSelected = false
    var onShowDetail: ((LibraryBookItem) -> Void)? = nil
    var onMoveToShelf: ((LibraryBookItem) -> Void)? = nil
    var onUploadToServer: ((LibraryBookItem) -> Void)? = nil

    private var progressText: String? {
        guard let percent = book.progressPercent else { return nil }
        return "\(percent)%"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            BookCoverView(book: book, server: model.server, dense: dense)
                .opacity(book.isHidden ? 0.65 : 1)
                .shadow(color: .black.opacity(0.08), radius: 6, y: 3)
                .overlay(alignment: .topTrailing) {
                    if isSelecting {
                        Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                            .font(.title3)
                            .symbolRenderingMode(.palette)
                            .foregroundStyle(
                                isSelected ? Color(.systemBackground) : Color.white.opacity(0.9),
                                isSelected ? Color.primary : Color.black.opacity(0.35)
                            )
                            .padding(6)
                    }
                }

            HStack(spacing: 6) {
                if let progressText {
                    Text(progressText)
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }

                if book.isPinned {
                    Image(systemName: "pin.fill")
                        .font(.caption2)
                        .foregroundStyle(.orange)
                        .accessibilityLabel(bookDockText("置顶"))
                }

                if book.isHidden {
                    Image(systemName: "eye.slash")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .accessibilityLabel(bookDockText("隐藏"))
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

                if !isSelecting {
                    Menu {
                        BookContextMenuContent(
                            book: book,
                            model: model,
                            onShowDetail: onShowDetail,
                            onMoveToShelf: onMoveToShelf,
                            onUploadToServer: onUploadToServer
                        )
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .frame(width: 24, height: 20, alignment: .trailing)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(bookDockText("更多操作"))
                }
            }
            .frame(minHeight: 20)
        }
        .contentShape(Rectangle())
    }
}

struct BookListRow: View {
    let book: LibraryBookItem
    let model: AppModel
    var isSelecting = false
    var isSelected = false
    var onShowDetail: ((LibraryBookItem) -> Void)? = nil
    var onMoveToShelf: ((LibraryBookItem) -> Void)? = nil
    var onUploadToServer: ((LibraryBookItem) -> Void)? = nil

    private var progressText: String? {
        guard let percent = book.progressPercent else { return nil }
        return "\(percent)%"
    }

    var body: some View {
        HStack(spacing: 14) {
            if isSelecting {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isSelected ? Color.primary : Color.secondary.opacity(0.6))
            }

            BookCoverView(book: book, server: model.server, compact: true)
                .frame(width: 54)
                .opacity(book.isHidden ? 0.65 : 1)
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

                    if book.isPinned {
                        Image(systemName: "pin.fill")
                            .font(.caption2)
                            .foregroundStyle(.orange)
                            .accessibilityLabel(bookDockText("置顶"))
                    }

                    if book.isHidden {
                        Image(systemName: "eye.slash")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .accessibilityLabel(bookDockText("隐藏"))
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

                    if !isSelecting {
                        Menu {
                            BookContextMenuContent(
                                book: book,
                                model: model,
                                onShowDetail: onShowDetail,
                                onMoveToShelf: onMoveToShelf,
                                onUploadToServer: onUploadToServer
                            )
                        } label: {
                            Image(systemName: "ellipsis")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .frame(width: 24, height: 20, alignment: .trailing)
                                .contentShape(Rectangle())
                        }
                        .accessibilityLabel(bookDockText("更多操作"))
                    }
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
    var onShowDetail: ((LibraryBookItem) -> Void)? = nil
    var onMoveToShelf: ((LibraryBookItem) -> Void)? = nil
    var onUploadToServer: ((LibraryBookItem) -> Void)? = nil
    @Environment(\.undoManager) private var undoManager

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

            if let onShowDetail {
                Button {
                    onShowDetail(book)
                } label: {
                    Label(bookDockText("书籍详情"), systemImage: "info.circle")
                }
            }

            if let onMoveToShelf, model.isBookEditable(book), model.activeLibrary == nil {
                BookShelfMenu(model: model, book: book) {
                    onMoveToShelf(book)
                }
            }

            if model.isBookEditable(book), model.activeLibrary == nil {
                Button {
                    let nextPinned = !book.isPinned
                    Task {
                        do {
                            try await model.updateBookVisibility(book, pinned: nextPinned)
                            model.showToast(.success, bookDockText(nextPinned ? "已置顶" : "已取消置顶"))
                        } catch {
                            model.alertMessage = error.localizedDescription
                        }
                    }
                } label: {
                    Label(bookDockText(book.isPinned ? "取消置顶" : "置顶"), systemImage: book.isPinned ? "pin.slash" : "pin")
                }

                Button {
                    let nextHidden = !book.isHidden
                    Task {
                        do {
                            try await model.updateBookVisibility(book, hidden: nextHidden)
                            model.showToast(.info, bookDockText(nextHidden ? "已隐藏" : "已取消隐藏"))
                        } catch {
                            model.alertMessage = error.localizedDescription
                        }
                    }
                } label: {
                    Label(bookDockText(book.isHidden ? "取消隐藏" : "隐藏"), systemImage: book.isHidden ? "eye" : "eye.slash")
                }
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

            if let onUploadToServer, book.isDevice,
               model.isConnected && model.allowsServerUpload && model.activeLibrary == nil {
                Button {
                    onUploadToServer(book)
                } label: {
                    Label(bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up")
                }
            }

            if book.serverBook == nil || (model.activeLibrary == nil && model.isConnected) {
                Divider()
                Button(role: .destructive) {
                    Task {
                        do {
                            try await model.moveToTrash(book, undoManager: undoManager)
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
