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
    var onDelete: ((LibraryBookItem) -> Void)? = nil
    var onPurgeFromTrash: ((LibraryBookItem) -> Void)? = nil
    var onTap: (() -> Void)? = nil
    @Environment(\.readerTransitionNamespace) private var readerTransitionNamespace
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var progressText: String? {
        guard let percent = book.progressPercent else { return nil }
        return "\(percent)%"
    }

    private var isHighlighted: Bool {
        model.highlightedBookID == book.id
    }

    private var activeUpload: AppModel.ActiveUpload? {
        guard let upload = model.activeUpload(for: book), upload.isVisible else { return nil }
        return upload
    }

    var body: some View {
        let hidden = !model.viewingRecentlyDeleted && (book.isHidden || (book.serverBook.map(model.isServerBookHidden) ?? false))
        let pinned = !model.viewingRecentlyDeleted && book.isPinned
        VStack(alignment: .leading, spacing: 6) {
            Button {
                onTap?()
            } label: {
                BookCoverView(
                    book: book,
                    server: model.server,
                    dense: dense,
                    tier: .medium,
                    displayMode: model.appPreferences.coverDisplayMode,
                    showsPinnedBadge: pinned && !isSelecting,
                    showsHiddenBadge: hidden
                )
                    .shadow(color: .black.opacity(0.05), radius: 2, y: 1)
                    .shadow(color: .black.opacity(0.12), radius: 12, y: 6)
                    .readerTransitionSource(id: "grid-\(book.id)", in: readerTransitionNamespace)
                    .overlay {
                        if let activeUpload {
                            UploadCoverOverlay(progress: activeUpload.progress)
                                .clipShape(
                                    UnevenRoundedRectangle(
                                        topLeadingRadius: 1.5,
                                        bottomLeadingRadius: 1.5,
                                        bottomTrailingRadius: dense ? 3.5 : 4.0,
                                        topTrailingRadius: dense ? 3.5 : 4.0,
                                        style: .continuous
                                    )
                                )
                                .transition(.opacity)
                        }
                    }
                    .overlay {
                        if isHighlighted {
                            UnevenRoundedRectangle(
                                topLeadingRadius: 1.5,
                                bottomLeadingRadius: 1.5,
                                bottomTrailingRadius: dense ? 3.5 : 4.0,
                                topTrailingRadius: dense ? 3.5 : 4.0,
                                style: .continuous
                            )
                            .strokeBorder(Color.primary.opacity(0.42), lineWidth: 2)
                            .transition(.opacity)
                        }
                    }
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.25), value: isHighlighted)
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: activeUpload?.id)
                    .overlayPreferenceValue(BookCoverArtworkBoundsKey.self) { bounds in
                        if isSelecting, let bounds {
                            GeometryReader { proxy in
                                let artwork = proxy[bounds]
                                selectionBadge
                                    .frame(width: artwork.width, height: artwork.height, alignment: .topTrailing)
                                    .position(x: artwork.midX, y: artwork.midY)
                            }
                            .allowsHitTesting(false)
                        }
                    }
                    .overlay(alignment: .topTrailing) {
                        if !isSelecting && model.viewingRecentlyDeleted {
                            TrashBookInfo(book: book, model: model, style: .pill)
                                .padding(6)
                        }
                    }
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(isSelecting && isSelected ? .isSelected : [])
            .accessibilityValue(bookStatusAccessibilityValue(pinned: pinned, hidden: hidden))
            .contentShape(
                .contextMenuPreview,
                UnevenRoundedRectangle(
                    topLeadingRadius: 1.5,
                    bottomLeadingRadius: 1.5,
                    bottomTrailingRadius: dense ? 3.5 : 4.0,
                    topTrailingRadius: dense ? 3.5 : 4.0,
                    style: .continuous
                )
            )
            .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(Color.primary.opacity(isHighlighted ? 0.35 : 0), lineWidth: 1.5)
                .animation(reduceMotion ? nil : .easeInOut(duration: 0.3), value: isHighlighted)
        )
        .contextMenu {
                if !isSelecting {
                    BookContextMenuContent(
                        book: book,
                        model: model,
                        onShowDetail: onShowDetail,
                        onMoveToShelf: onMoveToShelf,
                        onUploadToServer: onUploadToServer,
                        onDelete: onDelete,
                        onPurgeFromTrash: onPurgeFromTrash
                    )
                }
            }

            if model.viewingRecentlyDeleted {
                HStack(spacing: 4) {
                    Text(book.title)
                        .font(.caption.weight(.medium))
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    if !isSelecting {
                        Menu {
                            BookContextMenuContent(
                                book: book,
                                model: model,
                                onShowDetail: onShowDetail,
                                onMoveToShelf: onMoveToShelf,
                                onUploadToServer: onUploadToServer,
                                onDelete: onDelete,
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
            } else {
                HStack(spacing: 6) {
                    if let progressText {
                        Text(progressText)
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.secondary)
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
                                onDelete: onDelete,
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
        }
        .contentShape(Rectangle())
    }

    private var selectionBadge: some View {
        Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
            .font(.system(size: BookCoverView.badgeSize))
            .symbolRenderingMode(.palette)
            .foregroundStyle(
                isSelected ? Color(.systemBackground) : Color.white.opacity(0.9),
                isSelected ? Color.primary : Color.black.opacity(0.35)
            )
            .frame(width: BookCoverView.badgeSize, height: BookCoverView.badgeSize)
            .padding(BookCoverView.badgeInset)
            .accessibilityHidden(true)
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
    var onDelete: ((LibraryBookItem) -> Void)? = nil
    var onPurgeFromTrash: ((LibraryBookItem) -> Void)? = nil
    var onTap: (() -> Void)? = nil
    @Environment(\.readerTransitionNamespace) private var readerTransitionNamespace
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private let menuSize: CGFloat = 28
    private let metadataMenuWidth: CGFloat = 36
    private let statusIconWidth: CGFloat = 16
    private let statusIconSpacing: CGFloat = 4

    private var isHighlighted: Bool {
        model.highlightedBookID == book.id
    }

    private var activeUpload: AppModel.ActiveUpload? {
        guard let upload = model.activeUpload(for: book), upload.isVisible else { return nil }
        return upload
    }

    private var density: LibraryListDensity {
        model.appPreferences.libraryListDensity
    }

    private var progressValue: Double? {
        guard let progress = book.progress, progress.isFinite, progress >= 0.5 else { return nil }
        return min(100, progress)
    }

    private var progressText: String? {
        guard let percent = book.progressPercent else { return nil }
        return "\(percent)%"
    }

    private var palette: MorandiPalette {
        MorandiPalette.palette(for: book.paletteSeed, customID: book.customPaletteId)
    }

    private var isEditorialCard: Bool {
        density.showsAmbientBackground && !model.viewingRecentlyDeleted
    }

    private var actionTitle: String {
        bookDockText("阅读")
    }

    private var taxonomyItems: (category: String?, tags: [String]) {
        guard density.showsTaxonomy, !model.viewingRecentlyDeleted else { return (nil, []) }
        let tags = Array(book.tagLabels.prefix(2))
        return (book.categoryLabel, tags)
    }

    private var metadataText: String? {
        guard density.showsMetadata, !model.viewingRecentlyDeleted, let lastReadAt = book.lastReadAt, lastReadAt > 0 else { return nil }
        let date = Date(timeIntervalSince1970: Double(lastReadAt) / 1000)
        let formatter = RelativeDateTimeFormatter()
        formatter.unitsStyle = .short
        return formatter.localizedString(for: date, relativeTo: .now)
    }

    private var hasActionButton: Bool {
        !isSelecting && !model.viewingRecentlyDeleted && density.showsActionButton
    }

    private var isThreeFourCover: Bool {
        model.appPreferences.coverDisplayMode == .crop3x4
    }

    private var expectedCoverHeight: CGFloat {
        density.coverWidth / model.appPreferences.coverDisplayMode.aspectRatio
    }

    private var rowVerticalPadding: CGFloat {
        guard isThreeFourCover else { return density.verticalPadding }
        switch density {
        case .compact: return 9
        case .comfortable: return 10
        case .editorial: return 11
        }
    }

    private var textColumnSpacing: CGFloat {
        switch density {
        case .compact: return isThreeFourCover ? 2.5 : 3
        case .comfortable: return isThreeFourCover ? 4 : 6
        case .editorial: return isThreeFourCover ? 5 : 6
        }
    }

    private func handleCardTap() {
        if hasActionButton, let onShowDetail {
            onShowDetail(book)
        } else {
            onTap?()
        }
    }

    var body: some View {
        let hidden = !model.viewingRecentlyDeleted && (book.isHidden || (book.serverBook.map(model.isServerBookHidden) ?? false))
        let pinned = !model.viewingRecentlyDeleted && book.isPinned
        let rowContent = HStack(alignment: .center, spacing: 12) {
            HStack(alignment: .center, spacing: 14) {
                if isSelecting {
                    Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                        .font(.title3)
                        .foregroundStyle(isSelected ? Color.primary : Color.secondary.opacity(0.6))
                        .accessibilityHidden(true)
                }

                BookCoverView(
                    book: book,
                    server: model.server,
                    compact: density == .compact,
                    dense: density == .editorial,
                    tier: density == .compact ? .small : .medium,
                    showsCompactPlaceholder: density != .editorial,
                    displayMode: model.appPreferences.coverDisplayMode,
                    contentAlignment: .center
                )
                .frame(width: density.coverWidth)
                .shadow(color: .black.opacity(0.08), radius: 1.5, y: 1)
                .shadow(color: .black.opacity(isEditorialCard ? 0.14 : 0.10), radius: isEditorialCard ? 8 : 5, y: isEditorialCard ? 4 : 2.5)
                .readerTransitionSource(id: "list-\(book.id)", in: readerTransitionNamespace)
                .allowsHitTesting(false)

                VStack(alignment: .leading, spacing: textColumnSpacing) {
                    Text(book.title)
                        .font(density == .compact ? .body.weight(.regular) : .body.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(2)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityRepresentation {
                            Button(book.title, action: handleCardTap)
                                .accessibilityAddTraits(isSelecting && isSelected ? .isSelected : [])
                                .accessibilityValue(bookStatusAccessibilityValue(pinned: pinned, hidden: hidden))
                        }

                    if model.viewingRecentlyDeleted {
                        Text(book.author ?? book.format.uppercased())
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)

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
                        HStack(alignment: .center, spacing: 10) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(book.author ?? book.format.uppercased())
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)

                                let taxonomy = taxonomyItems
                                if taxonomy.category != nil || !taxonomy.tags.isEmpty {
                                    HStack(spacing: 6) {
                                        if let category = taxonomy.category {
                                            Text(category)
                                                .font(.caption2.weight(.medium))
                                                .foregroundStyle(.primary.opacity(0.8))
                                                .padding(.horizontal, 6)
                                                .padding(.vertical, 2)
                                                .background(
                                                    Color.primary.opacity(colorScheme == .dark ? 0.12 : 0.06),
                                                    in: RoundedRectangle(cornerRadius: 5, style: .continuous)
                                                )
                                                .lineLimit(1)
                                                .layoutPriority(1)
                                        }
                                        ForEach(taxonomy.tags, id: \.self) { tag in
                                            Text("#\(tag)")
                                                .font(.caption2)
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                        }
                                    }
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)

                            if hasActionButton {
                                Button {
                                    onTap?()
                                } label: {
                                    Text(actionTitle)
                                        .font(.caption.weight(.semibold))
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6)
                                        .background(
                                            Color.primary.opacity(colorScheme == .dark ? 0.18 : 0.08),
                                            in: Capsule()
                                        )
                                        .overlay(
                                            Capsule()
                                                .strokeBorder(Color.primary.opacity(colorScheme == .dark ? 0.22 : 0.12), lineWidth: 0.5)
                                        )
                                        .foregroundStyle(.primary)
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        if density == .editorial {
                            Spacer(minLength: 2)
                        }

                        progressRow
                            .allowsHitTesting(false)

                        if density.showsMetadata {
                            HStack(spacing: 6) {
                                if let metadataText {
                                    Text(metadataText)
                                        .font(.caption2)
                                        .foregroundStyle(.tertiary)
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 2 * statusIconWidth + statusIconSpacing)
                                if hasActionButton {
                                    moreMenuButton
                                        .frame(width: metadataMenuWidth, height: menuSize, alignment: .trailing)
                                }
                            }
                            .overlay(alignment: .trailing) {
                                if hasActionButton && (pinned || hidden) {
                                    statusIndicators(pinned: pinned, hidden: hidden)
                                        .padding(.trailing, metadataMenuWidth)
                                }
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity, minHeight: density == .compact ? nil : expectedCoverHeight, alignment: .leading)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if !isSelecting && !hasActionButton {
                if let activeUpload {
                    UploadInlineStatus(progress: activeUpload.progress)
                        .transition(.opacity)
                } else {
                    moreMenuButton
                }
            }
        }
        // Attach the row tap behind interactive controls so Menu and Read Button always win hit-testing.
        .background {
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture {
                    handleCardTap()
                }
        }
        .overlay(alignment: .bottomTrailing) {
            if !hasActionButton && (pinned || hidden) {
                statusIndicators(pinned: pinned, hidden: hidden)
                    .padding(.trailing, (menuSize - statusIconWidth) / 2)
            }
        }

        Group {
            if isEditorialCard {
                let ambient = palette.background(for: colorScheme)
                rowContent
                    .padding(.horizontal, 14)
                    .padding(.vertical, rowVerticalPadding)
                    .background {
                        ZStack {
                            Color(.secondarySystemGroupedBackground)
                            LinearGradient(
                                colors: [
                                    ambient.opacity(colorScheme == .dark ? 0.34 : 0.42),
                                    ambient.opacity(colorScheme == .dark ? 0.12 : 0.14),
                                    Color.clear
                                ],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        }
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .strokeBorder(Color.primary.opacity(colorScheme == .dark ? 0.08 : 0.05), lineWidth: 0.5)
                    )
                    .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: 12, style: .continuous))
            } else {
                let bottomPadding = density == .comfortable && !model.viewingRecentlyDeleted ? 3 : rowVerticalPadding
                rowContent
                    .padding(.horizontal, 12)
                    .padding(.top, rowVerticalPadding)
                    .padding(.bottom, bottomPadding)
                    .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
        }
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(Color.primary.opacity(isHighlighted ? 0.35 : 0), lineWidth: 1.5)
                .animation(reduceMotion ? nil : .easeInOut(duration: 0.3), value: isHighlighted)
        )
        .contextMenu {
            if !isSelecting {
                BookContextMenuContent(
                    book: book,
                    model: model,
                    onShowDetail: onShowDetail,
                    onMoveToShelf: onMoveToShelf,
                    onUploadToServer: onUploadToServer,
                    onDelete: onDelete,
                    onPurgeFromTrash: onPurgeFromTrash
                )
            }
        }
    }

    private var moreMenuButton: some View {
        Menu {
            BookContextMenuContent(
                book: book,
                model: model,
                onShowDetail: onShowDetail,
                onMoveToShelf: onMoveToShelf,
                onUploadToServer: onUploadToServer,
                onDelete: onDelete,
                onPurgeFromTrash: onPurgeFromTrash
            )
        } label: {
            Image(systemName: "ellipsis")
                .font(.caption)
                .foregroundStyle(.secondary)
                .frame(width: menuSize, height: menuSize, alignment: .center)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(bookDockText("更多操作"))
    }

    private var progressRow: some View {
        HStack(spacing: 8) {
            if let value = progressValue, let progressText {
                if density.showsProgressBar {
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule()
                                .fill(Color.primary.opacity(colorScheme == .dark ? 0.14 : 0.08))
                            Capsule()
                                .fill(Color.primary.opacity(colorScheme == .dark ? 0.65 : 0.45))
                                .frame(width: max(4, geo.size.width * CGFloat(value / 100)))
                        }
                    }
                    .frame(height: 4)
                }

                Text(progressText)
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
            } else if book.readStatus == .finished {
                Text(bookDockText("已读"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            Spacer(minLength: 4)
        }
        .padding(.top, 1)
    }

    private func statusIndicators(pinned: Bool, hidden: Bool) -> some View {
        HStack(spacing: statusIconSpacing) {
            if pinned {
                Image(systemName: "pin")
                    .frame(width: statusIconWidth)
            }
            if hidden {
                Image(systemName: "eye.slash")
                    .frame(width: statusIconWidth)
            }
        }
        .font(.system(size: 11))
        .foregroundStyle(.secondary)
        .accessibilityHidden(true)
        .allowsHitTesting(false)
    }
}

private func bookStatusAccessibilityValue(pinned: Bool, hidden: Bool) -> Text {
    let status = [pinned ? bookDockText("已置顶") : nil, hidden ? bookDockText("隐藏") : nil]
        .compactMap { $0 }
        .joined(separator: ", ")
    return Text(verbatim: status)
}

#if DEBUG
#Preview("书库 - 置顶和隐藏标记") {
    let model = AppModel.preview()
    let books = model.serverBooks.prefix(2).enumerated().map { index, sample in
        var book = sample
        book.hidden = index == 0
        book.pinnedAt = index == 0 ? 1 : nil
        return LibraryBookItem.server(book, downloaded: false)
    }
    ScrollView {
        LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) {
            ForEach(books) { book in
                BookGridCard(book: book, model: model)
            }
        }
        ForEach(books) { book in
            BookListRow(book: book, model: model)
        }
    }
    .padding(.horizontal)
}
#endif

indirect enum LibraryBookMenuItem: View {
    case action(_ title: String, _ icon: String, destructive: Bool = false, handler: () -> Void)
    case submenu(_ title: String, _ icon: String, _ items: [LibraryBookMenuItem])
    case divider

    var body: some View {
        switch self {
        case let .action(title, icon, destructive, handler):
            Button(role: destructive ? .destructive : nil, action: handler) {
                Label(title, systemImage: icon)
            }
        case let .submenu(title, icon, items):
            Menu {
                ForEach(Array(items.enumerated()), id: \.offset) { _, item in item }
            } label: {
                Label(title, systemImage: icon)
            }
        case .divider:
            Divider()
        }
    }
}

struct BookContextMenuContent: View {
    let book: LibraryBookItem
    let model: AppModel
    var inTrash: Bool? = nil
    var onShowDetail: ((LibraryBookItem) -> Void)? = nil
    var onMoveToShelf: ((LibraryBookItem) -> Void)? = nil
    var onUploadToServer: ((LibraryBookItem) -> Void)? = nil
    var onDelete: ((LibraryBookItem) -> Void)? = nil
    var onPurgeFromTrash: ((LibraryBookItem) -> Void)? = nil
    @Environment(\.undoManager) private var undoManager

    var body: some View {
        ForEach(Array(items(undoManager: undoManager).enumerated()), id: \.offset) { _, item in item }
    }

    func items(undoManager: UndoManager?) -> [LibraryBookMenuItem] {
        var items: [LibraryBookMenuItem] = []
        if inTrash ?? model.viewingRecentlyDeleted {
            items.append(.action(bookDockText("恢复"), "arrow.uturn.backward") {
                Task {
                    do {
                        try await model.restoreFromTrash(book)
                    } catch {
                        model.showError(error)
                    }
                }
            })
            if let onPurgeFromTrash {
                items.append(.action(bookDockText("彻底删除"), "trash.slash", destructive: true) {
                    onPurgeFromTrash(book)
                })
            }
            return items
        }

        items.append(.action(bookDockText("开始阅读"), "book") {
            model.openBook(book)
        })

        if let onShowDetail {
            items.append(.action(bookDockText("书籍详情"), "info.circle") {
                onShowDetail(book)
            })
        }

        if let onMoveToShelf, model.isBookEditable(book), model.activeLibrary == nil {
            items.append(BookShelfMenu(model: model, book: book) {
                onMoveToShelf(book)
            }.menuItem)
        }

        if model.isBookEditable(book), model.activeLibrary == nil {
            items.append(.action(bookDockText(book.isPinned ? "取消置顶" : "置顶"), "pin.slash") {
                let nextPinned = !book.isPinned
                Task {
                    do {
                        try await model.updateBookVisibility(book, pinned: nextPinned)
                    } catch {
                        model.showError(error)
                    }
                }
            })

            items.append(.action(bookDockText(book.isHidden ? "取消隐藏" : "隐藏"), book.isHidden ? "eye" : "eye.slash") {
                let nextHidden = !book.isHidden
                Task {
                    do {
                        try await model.updateBookVisibility(book, hidden: nextHidden)
                    } catch {
                        model.showError(error)
                    }
                }
            })
        }

        if let serverBook = book.serverBook {
            if book.isDownloaded {
                items.append(.action(bookDockText("移除离线缓存"), "icloud.slash", destructive: true) {
                    model.removeDownload(serverBook)
                })
            } else {
                items.append(.action(bookDockText("离线缓存"), "arrow.down.circle") {
                    model.downloadBook(serverBook)
                })
            }
        }

        if let onUploadToServer, book.isDevice,
           model.isConnected && model.allowsServerUpload && model.activeLibrary == nil,
           !model.isMigrating(book) {
            items.append(.action(bookDockText("上传到服务器"), "icloud.and.arrow.up") {
                onUploadToServer(book)
            })
        }

        if book.serverBook == nil || (model.activeLibrary == nil && model.isConnected) {
            items.append(.divider)
            items.append(.action(bookDockText("删除"), "trash", destructive: true) {
                if let onDelete {
                    onDelete(book)
                } else {
                    Task {
                        do {
                            try await model.moveToTrash(book, undoManager: undoManager)
                        } catch {
                            model.showError(error)
                        }
                    }
                }
            })
        }
        return items
    }
}

extension View {
    func removeBooksConfirmationDialog(
        title: String,
        isPresented: Binding<Bool>,
        includesPermanentDeletion: Bool,
        onConfirm: @escaping (Bool) -> Void
    ) -> some View {
        confirmationDialog(title, isPresented: isPresented, titleVisibility: .visible) {
            Button(includesPermanentDeletion ? bookDockText("删除（保留阅读数据）") : bookDockText("移至回收站（保留阅读数据）"),
                   role: includesPermanentDeletion ? .destructive : nil) {
                onConfirm(false)
            }
            Button(includesPermanentDeletion ? bookDockText("删除并清除阅读数据") : bookDockText("移至回收站并清除阅读数据"),
                   role: .destructive) {
                onConfirm(true)
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(includesPermanentDeletion
                 ? bookDockText("收藏的书籍会直接移除，无法从回收站恢复。选择清除后，阅读时长、笔记与进度等将随书籍彻底删除。")
                 : bookDockText("可在“最近删除”中恢复。选择清除后，阅读时长、笔记与进度等将随书籍彻底删除。"))
        }
    }
}
