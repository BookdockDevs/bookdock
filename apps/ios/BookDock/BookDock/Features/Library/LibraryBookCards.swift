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
    var onPurgeFromTrash: ((LibraryBookItem) -> Void)? = nil
    var onTap: (() -> Void)? = nil

    private var progressText: String? {
        guard let percent = book.progressPercent else { return nil }
        return "\(percent)%"
    }

    var body: some View {
        let hidden = book.isHidden || (book.serverBook.map(model.isServerBookHidden) ?? false)
        VStack(alignment: .leading, spacing: 6) {
            Button {
                onTap?()
            } label: {
                BookCoverView(
                    book: book,
                    server: model.server,
                    dense: dense,
                    displayMode: model.appPreferences.coverDisplayMode
                )
                    .opacity(hidden ? 0.65 : 1)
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
            }
            .buttonStyle(.plain)
            .contextMenu {
                if !isSelecting {
                    BookContextMenuContent(
                        book: book,
                        model: model,
                        onShowDetail: onShowDetail,
                        onMoveToShelf: onMoveToShelf,
                        onUploadToServer: onUploadToServer,
                        onPurgeFromTrash: onPurgeFromTrash
                    )
                }
            }

            if model.viewingRecentlyDeleted {
                Text(book.title)
                    .font(.caption.weight(.medium))
                    .lineLimit(1)
            }
            HStack(spacing: 6) {
                if model.viewingRecentlyDeleted {
                    TrashBookInfo(book: book, model: model)
                } else if let progressText {
                    Text(progressText)
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }

                if !model.viewingRecentlyDeleted && book.isPinned {
                    Image(systemName: "pin.fill")
                        .font(.caption2)
                        .foregroundStyle(.orange)
                        .accessibilityLabel(bookDockText("置顶"))
                }

                if !model.viewingRecentlyDeleted && hidden {
                    Image(systemName: "eye.slash")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .accessibilityLabel(bookDockText("隐藏"))
                }

                Spacer(minLength: 4)

                if !isSelecting {
                    Menu {
                        BookContextMenuContent(
                            book: book,
                            model: model,
                            onShowDetail: onShowDetail,
                            onMoveToShelf: onMoveToShelf,
                            onUploadToServer: onUploadToServer,
                            onPurgeFromTrash: onPurgeFromTrash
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
    var onPurgeFromTrash: ((LibraryBookItem) -> Void)? = nil
    var onTap: (() -> Void)? = nil

    private var progressText: String? {
        guard let percent = book.progressPercent else { return nil }
        return "\(percent)%"
    }

    var body: some View {
        let hidden = book.isHidden || (book.serverBook.map(model.isServerBookHidden) ?? false)
        HStack(spacing: 12) {
            Button {
                onTap?()
            } label: {
                HStack(spacing: 14) {
                    if isSelecting {
                        Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                            .font(.title3)
                            .foregroundStyle(isSelected ? Color.primary : Color.secondary.opacity(0.6))
                    }

                    BookCoverView(
                        book: book,
                        server: model.server,
                        compact: true,
                        displayMode: model.appPreferences.coverDisplayMode
                    )
                        .frame(width: 54)
                        .opacity(hidden ? 0.65 : 1)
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

                        if model.viewingRecentlyDeleted {
                            HStack(spacing: 8) {
                                TrashBookInfo(book: book, model: model)
                                if model.isConnected {
                                    Text(bookDockText(book.isDevice ? "本机" : "服务器"))
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .padding(.top, 2)
                        } else {
                            statusRow(hidden: hidden)
                        }
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .contextMenu {
                if !isSelecting {
                    BookContextMenuContent(
                        book: book,
                        model: model,
                        onShowDetail: onShowDetail,
                        onMoveToShelf: onMoveToShelf,
                        onUploadToServer: onUploadToServer,
                        onPurgeFromTrash: onPurgeFromTrash
                    )
                }
            }

            if !isSelecting {
                Menu {
                    BookContextMenuContent(
                        book: book,
                        model: model,
                        onShowDetail: onShowDetail,
                        onMoveToShelf: onMoveToShelf,
                        onUploadToServer: onUploadToServer,
                        onPurgeFromTrash: onPurgeFromTrash
                    )
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .frame(width: 28, height: 28, alignment: .center)
                        .contentShape(Rectangle())
                }
                .accessibilityLabel(bookDockText("更多操作"))
            }
        }
        .padding(.vertical, 6)
    }

    private func statusRow(hidden: Bool) -> some View {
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
            if hidden {
                Image(systemName: "eye.slash")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .accessibilityLabel(bookDockText("隐藏"))
            }
            Spacer(minLength: 4)
        }
        .padding(.top, 2)
    }
}

struct BookContextMenuContent: View {
    let book: LibraryBookItem
    let model: AppModel
    var onShowDetail: ((LibraryBookItem) -> Void)? = nil
    var onMoveToShelf: ((LibraryBookItem) -> Void)? = nil
    var onUploadToServer: ((LibraryBookItem) -> Void)? = nil
    var onPurgeFromTrash: ((LibraryBookItem) -> Void)? = nil
    @Environment(\.undoManager) private var undoManager

    var body: some View {
        if model.viewingRecentlyDeleted {
            Button {
                Task {
                    do {
                        try await model.restoreFromTrash(book)
                    } catch {
                        model.alertMessage = error.localizedDescription
                    }
                }
            } label: {
                Label(bookDockText("恢复"), systemImage: "arrow.uturn.backward")
            }

            if let onPurgeFromTrash {
                Button(role: .destructive) {
                    onPurgeFromTrash(book)
                } label: {
                    Label(bookDockText("彻底删除"), systemImage: "trash.slash")
                }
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
