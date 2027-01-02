import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct ReaderIdeaPopoverItem: Identifiable, Equatable {
    let id: String
    let mark: ReaderMark
    let cfi: String
    let rect: CGRect?
    let own: Bool
    let authorName: String?
    var authorAvatarKey: String? = nil
    let likeCount: Int
    let commentCount: Int
    let isShared: Bool
    let anchor: ReaderAnchor
}

struct ReaderIdeaPopoverHighlightShortcut: Equatable {
    let mark: ReaderMark
    let hit: ReaderControls.AnnotationHit
}

struct ReaderIdeaPopoverHost: View {
    let items: [ReaderIdeaPopoverItem]
    let overlappingHighlight: ReaderIdeaPopoverHighlightShortcut?
    let isRemote: Bool
    let commands: AnnotationCommands
    let server: BookDockServer?
    let onFocusItem: (ReaderIdeaPopoverItem?) -> Void
    let onEdit: (ReaderMark) -> Void
    let onInlineSave: (ReaderMark, String, [ReaderContentImage]?, ReaderVisibility?) throws -> Void
    let onWriteOwnIdea: (ReaderAnchor) -> Void
    let onShare: (ReaderMark) -> Void
    let onDelete: (ReaderMark) -> Void
    let onOpenDetail: (ReaderIdeaPopoverItem) -> Void
    let onOpenAllList: ([ReaderIdeaPopoverItem]) -> Void
    let onSelectHighlight: (ReaderIdeaPopoverHighlightShortcut) -> Void
    let onDismiss: () -> Void

    @State private var currentIndex = 0

    private var safeIndex: Int {
        guard !items.isEmpty else { return 0 }
        return min(max(0, currentIndex), items.count - 1)
    }

    private var activeItem: ReaderIdeaPopoverItem? {
        guard items.indices.contains(safeIndex) else { return nil }
        return items[safeIndex]
    }

    private var isPresented: Binding<Bool> {
        Binding(
            get: { !items.isEmpty },
            set: { presented in
                if !presented {
                    onDismiss()
                }
            }
        )
    }

    var body: some View {
        GeometryReader { geo in
            let anchor = resolvedAnchorRect(in: geo.size)
            let edge: Edge = anchor.midY > geo.size.height * 0.58 ? .bottom : .top

            Color.clear
                .allowsHitTesting(false)
                .popover(
                    isPresented: isPresented,
                    attachmentAnchor: .rect(.rect(anchor)),
                    arrowEdge: edge
                ) {
                    ReaderIdeaPopoverContent(
                        items: items,
                        currentIndex: $currentIndex,
                        overlappingHighlight: overlappingHighlight,
                        isRemote: isRemote,
                        commands: commands,
                        server: server,
                        onFocusItem: onFocusItem,
                        onEdit: onEdit,
                        onInlineSave: onInlineSave,
                        onWriteOwnIdea: onWriteOwnIdea,
                        onShare: onShare,
                        onDelete: onDelete,
                        onOpenDetail: onOpenDetail,
                        onOpenAllList: onOpenAllList,
                        onSelectHighlight: onSelectHighlight
                    )
                    .presentationCompactAdaptation(.popover)
                }
        }
        .ignoresSafeArea()
        .allowsHitTesting(false)
        .onChange(of: items.map(\.id)) { _, _ in
            if currentIndex >= items.count {
                currentIndex = max(0, items.count - 1)
            }
        }
    }

    private func resolvedAnchorRect(in size: CGSize) -> CGRect {
        guard let rect = activeItem?.rect, rect.width > 0 || rect.height > 0 else {
            return CGRect(x: size.width / 2 - 1, y: size.height / 2 - 1, width: 2, height: 2)
        }
        let padded = rect.insetBy(dx: 0, dy: -6)
        let clampedX = min(max(16, padded.minX), max(16, size.width - 16))
        let clampedY = min(max(44, padded.minY), max(44, size.height - 44))
        let clampedW = max(2, min(padded.width, size.width - clampedX - 16))
        let clampedH = max(2, min(padded.height, size.height - clampedY - 44))
        return CGRect(x: clampedX, y: clampedY, width: clampedW, height: clampedH)
    }
}

struct ReaderIdeaPopoverContent: View {
    private static let maxImages = 9
    private static let maxPreviewImages = 3

    let items: [ReaderIdeaPopoverItem]
    @Binding var currentIndex: Int
    let overlappingHighlight: ReaderIdeaPopoverHighlightShortcut?
    let isRemote: Bool
    let commands: AnnotationCommands
    let server: BookDockServer?
    let onFocusItem: (ReaderIdeaPopoverItem?) -> Void
    let onEdit: (ReaderMark) -> Void
    let onInlineSave: (ReaderMark, String, [ReaderContentImage]?, ReaderVisibility?) throws -> Void
    let onWriteOwnIdea: (ReaderAnchor) -> Void
    let onShare: (ReaderMark) -> Void
    let onDelete: (ReaderMark) -> Void
    let onOpenDetail: (ReaderIdeaPopoverItem) -> Void
    let onOpenAllList: ([ReaderIdeaPopoverItem]) -> Void
    let onSelectHighlight: (ReaderIdeaPopoverHighlightShortcut) -> Void

    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    // Inline editing state for iPad / regular width
    @State private var inlineEditingID: String?
    @State private var editText = ""
    @State private var editImages: [ReaderContentImage] = []
    @State private var editNewlyStaged: [ReaderContentImage] = []
    @State private var editVisibility: ReaderVisibility = .private
    @State private var editUserChangedVisibility = false
    @State private var editVisibilityEligible = false
    @State private var editSelectedPhotos: [PhotosPickerItem] = []
    @State private var editImportingFiles = false
    @State private var editProcessingImages = false
    @State private var editErrorMessage: String?
    @FocusState private var inlineFieldFocused: Bool

    private var safeIndex: Int {
        guard !items.isEmpty else { return 0 }
        return min(max(0, currentIndex), items.count - 1)
    }

    private var activeItem: ReaderIdeaPopoverItem? {
        guard items.indices.contains(safeIndex) else { return nil }
        return items[safeIndex]
    }

    private var isInlineEditing: Bool {
        guard let activeItem else { return false }
        return inlineEditingID == activeItem.id && activeItem.own
    }

    private var canSaveInlineEdit: Bool {
        !editText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !editImages.isEmpty
    }

    var body: some View {
        Group {
            if let item = activeItem {
                VStack(alignment: .leading, spacing: 10) {
                    if items.count > 1 || !item.own || overlappingHighlight != nil {
                        headerRow(for: item)
                    }

                    if isInlineEditing {
                        inlineEditorContent(for: item)
                    } else {
                        viewerContent(for: item)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.top, 12)
                .padding(.bottom, 10)
                .frame(
                    minWidth: isInlineEditing ? 280 : 212,
                    idealWidth: isInlineEditing ? 320 : 256,
                    maxWidth: isInlineEditing ? 360 : 300,
                    alignment: .leading
                )
                .fixedSize(horizontal: false, vertical: true)
                .contentShape(Rectangle())
                .simultaneousGesture(
                    DragGesture(minimumDistance: 28)
                        .onEnded { value in
                            guard items.count > 1, !isInlineEditing else { return }
                            guard abs(value.translation.width) > abs(value.translation.height) * 1.4 else { return }
                            if value.translation.width < -32 {
                                stepItem(by: 1)
                            } else if value.translation.width > 32 {
                                stepItem(by: -1)
                            }
                        }
                )
            }
        }
        .onAppear {
            onFocusItem(activeItem)
        }
        .onDisappear {
            cleanupInlineStagedImages()
            onFocusItem(nil)
        }
        .onChange(of: safeIndex) { _, _ in
            cleanupInlineStagedImages()
            inlineEditingID = nil
            onFocusItem(activeItem)
        }
        .onChange(of: editSelectedPhotos) { _, picked in
            guard !picked.isEmpty else { return }
            let batch = picked
            editSelectedPhotos = []
            Task { await stageInlinePhotos(batch) }
        }
        .fileImporter(
            isPresented: $editImportingFiles,
            allowedContentTypes: [.jpeg, .png, .webP],
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case let .success(urls):
                stageInlineFiles(urls)
            case let .failure(error):
                editErrorMessage = error.localizedDescription
            }
        }
    }

    private func stepItem(by delta: Int) {
        guard items.count > 1 else { return }
        withAnimation(.snappy(duration: 0.18)) {
            currentIndex = (safeIndex + delta + items.count) % items.count
        }
    }

    private func headerRow(for item: ReaderIdeaPopoverItem) -> some View {
        HStack(spacing: 6) {
            if !item.own {
                HStack(spacing: 4) {
                    if let author = item.authorName, !author.isEmpty {
                        Text(author)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    if let timestamp = relativeTimeText(for: item.mark.updatedAt ?? item.mark.createdAt) {
                        Text("·")
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                        Text(timestamp)
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                            .lineLimit(1)
                    }
                }
            } else if items.count > 1 {
                Text(bookDockText("想法"))
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
            }

            Spacer(minLength: 4)

            if let shortcut = overlappingHighlight, !isInlineEditing {
                Button {
                    onSelectHighlight(shortcut)
                } label: {
                    HStack(spacing: 4) {
                        Circle()
                            .fill(highlightColor(for: shortcut.mark.color))
                            .frame(width: 7, height: 7)
                        Image(systemName: "highlighter")
                            .font(.caption2.weight(.semibold))
                    }
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Color(.tertiarySystemFill), in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(bookDockText("查看重叠划线"))
            }

            if items.count > 1 {
                HStack(spacing: 2) {
                    Button {
                        stepItem(by: -1)
                    } label: {
                        Image(systemName: "chevron.left")
                            .font(.caption2.weight(.semibold))
                            .frame(width: 22, height: 22)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("上一条想法"))

                    Text("\(safeIndex + 1)/\(items.count)")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                        .frame(minWidth: 26)

                    Button {
                        stepItem(by: 1)
                    } label: {
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                            .frame(width: 22, height: 22)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("下一条想法"))
                }
                .foregroundStyle(.primary)
                .disabled(isInlineEditing)
            }
        }
    }

    @ViewBuilder
    private func viewerContent(for item: ReaderIdeaPopoverItem) -> some View {
        let noteBody = (item.mark.note ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let images = item.mark.images ?? []
        let isLongText = noteBody.count > 105 || noteBody.components(separatedBy: .newlines).count > 4
        let hasExtraImages = images.count > Self.maxPreviewImages

        if !noteBody.isEmpty {
            Text(noteBody)
                .font(.subheadline)
                .foregroundStyle(.primary)
                .lineSpacing(4)
                .lineLimit(5)
                .frame(maxWidth: .infinity, alignment: .leading)
                .textSelection(.enabled)
        }

        if !images.isEmpty {
            PopoverImagePreviewStrip(
                images: images,
                maxVisible: Self.maxPreviewImages,
                commands: commands,
                server: server,
                onTapOverflow: { onOpenDetail(item) }
            )
        }

        if item.own {
            ownFooterRow(for: item)

            let showsDetailRow = (isRemote && item.isShared) || isLongText || hasExtraImages || items.count > 1
            if showsDetailRow {
                Divider()
                detailAndListBar(for: item, showGlobe: isRemote && item.isShared)
            }
        } else {
            Divider()
            friendBottomBar(for: item)
        }
    }

    private func ownFooterRow(for item: ReaderIdeaPopoverItem) -> some View {
        HStack(spacing: 6) {
            if let timestamp = relativeTimeText(for: item.mark.updatedAt ?? item.mark.createdAt) {
                Text(timestamp)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            Spacer(minLength: 8)

            Button {
                if horizontalSizeClass == .regular {
                    beginInlineEdit(for: item)
                } else {
                    onEdit(item.mark)
                }
            } label: {
                Image(systemName: "square.and.pencil")
                    .font(.system(size: 14, weight: .medium))
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            .accessibilityLabel(bookDockText("编辑"))

            Button {
                onShare(item.mark)
            } label: {
                Image(systemName: "square.and.arrow.up")
                    .font(.system(size: 14, weight: .medium))
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            .accessibilityLabel(bookDockText("分享"))

            Button(role: .destructive) {
                onDelete(item.mark)
            } label: {
                Image(systemName: "trash")
                    .font(.system(size: 14, weight: .medium))
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            .accessibilityLabel(bookDockText("删除"))
        }
    }

    private func detailAndListBar(for item: ReaderIdeaPopoverItem, showGlobe: Bool) -> some View {
        HStack(spacing: 10) {
            Button {
                onOpenDetail(item)
            } label: {
                HStack(spacing: 5) {
                    if showGlobe {
                        Image(systemName: "globe")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Text(detailEntryText(for: item))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    if items.count <= 1 {
                        Spacer(minLength: 4)
                    }
                    Image(systemName: "chevron.right")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.tertiary)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if items.count > 1 {
                Spacer(minLength: 4)
                Button {
                    onOpenAllList(items)
                } label: {
                    HStack(spacing: 3) {
                        Text(bookDockText("全部 \(items.count) 条"))
                            .font(.caption.weight(.medium))
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                    }
                    .foregroundStyle(.secondary)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func friendBottomBar(for item: ReaderIdeaPopoverItem) -> some View {
        HStack(spacing: 10) {
            Button {
                onWriteOwnIdea(item.anchor)
            } label: {
                Label(bookDockText("写我的想法"), systemImage: "square.and.pencil")
                    .font(.caption.weight(.medium))
            }
            .buttonStyle(.plain)
            .foregroundStyle(.blue)

            Spacer(minLength: 6)

            if items.count > 1 {
                Button {
                    onOpenAllList(items)
                } label: {
                    HStack(spacing: 3) {
                        Text(bookDockText("全部 \(items.count) 条"))
                            .font(.caption)
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .foregroundStyle(.secondary)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            } else {
                Button {
                    onOpenDetail(item)
                } label: {
                    HStack(spacing: 4) {
                        Text(detailEntryText(for: item))
                            .font(.caption)
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .foregroundStyle(.secondary)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func inlineEditorContent(for item: ReaderIdeaPopoverItem) -> some View {
        TextField(bookDockText("写下你的想法…"), text: $editText, axis: .vertical)
            .font(.subheadline)
            .lineSpacing(4)
            .lineLimit(3...8)
            .focused($inlineFieldFocused)
            .padding(8)
            .background(Color(.tertiarySystemFill).opacity(0.6), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

        if !editImages.isEmpty {
            IdeaImageStripView(
                images: editImages,
                commands: commands,
                server: server,
                thumbnailSize: 56,
                onRemove: { removed in
                    editImages.removeAll { $0.id == removed.id }
                    if let idx = editNewlyStaged.firstIndex(where: { $0.id == removed.id }) {
                        let staged = editNewlyStaged.remove(at: idx)
                        try? commands.discardStagedImage(staged)
                    }
                }
            )
        }

        if let editErrorMessage {
            Text(editErrorMessage)
                .font(.caption)
                .foregroundStyle(.red)
        }

        VStack(spacing: 8) {
            HStack(spacing: 10) {
                let atLimit = editImages.count >= Self.maxImages
                PhotosPicker(
                    selection: $editSelectedPhotos,
                    maxSelectionCount: max(1, Self.maxImages - editImages.count),
                    matching: .images
                ) {
                    Image(systemName: "photo")
                        .font(.subheadline)
                        .frame(width: 28, height: 28)
                        .contentShape(Rectangle())
                }
                .tint(.secondary)
                .foregroundStyle(.secondary)
                .disabled(editProcessingImages || atLimit)
                .accessibilityLabel(bookDockText("从相册选择"))

                Button {
                    editImportingFiles = true
                } label: {
                    Image(systemName: "folder")
                        .font(.subheadline)
                        .frame(width: 28, height: 28)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(editProcessingImages || atLimit)
                .foregroundStyle(.secondary)
                .accessibilityLabel(bookDockText("选择文件"))

                if !editImages.isEmpty || editProcessingImages {
                    HStack(spacing: 4) {
                        if editProcessingImages {
                            ProgressView()
                                .controlSize(.small)
                        }
                        Text("\(editImages.count)/\(Self.maxImages)")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                }

                Spacer(minLength: 4)

                if isRemote && editVisibilityEligible {
                    Menu {
                        Button {
                            editVisibility = .private
                            editUserChangedVisibility = true
                        } label: {
                            Label(bookDockText("私密"), systemImage: editVisibility == .private ? "checkmark" : "lock")
                        }
                        Button {
                            editVisibility = .shared
                            editUserChangedVisibility = true
                        } label: {
                            Label(bookDockText("共享"), systemImage: editVisibility == .shared ? "checkmark" : "globe")
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: editVisibility == .shared ? "globe" : "lock.fill")
                                .font(.caption2)
                            Text(editVisibility == .shared ? bookDockText("共享") : bookDockText("私密"))
                                .font(.caption.weight(.medium))
                                .lineLimit(1)
                        }
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                    }
                    .accessibilityLabel(bookDockText("可见性"))
                }
            }

            HStack(spacing: 10) {
                Spacer()

                Button(bookDockText("取消")) {
                    cleanupInlineStagedImages()
                    inlineEditingID = nil
                }
                .font(.caption.weight(.medium))
                .foregroundStyle(.secondary)
                .buttonStyle(.plain)

                Button(bookDockText("保存")) {
                    do {
                        try onInlineSave(
                            item.mark,
                            editText,
                            editImages,
                            (isRemote && editVisibilityEligible) ? editVisibility : nil
                        )
                        editNewlyStaged.removeAll()
                        inlineEditingID = nil
                    } catch {
                        editErrorMessage = error.localizedDescription
                    }
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
                .controlSize(.small)
                .tint(.blue)
                .disabled(!canSaveInlineEdit || editProcessingImages)
            }
        }
    }

    private func beginInlineEdit(for item: ReaderIdeaPopoverItem) {
        cleanupInlineStagedImages()
        editText = item.mark.note ?? ""
        editImages = item.mark.images ?? []
        editVisibility = item.mark.visibility ?? .private
        editUserChangedVisibility = false
        editErrorMessage = nil
        inlineEditingID = item.id
        inlineFieldFocused = true
        if isRemote, let server {
            if let cached = server.cachedIdeaComposer(for: commands.content) {
                editVisibilityEligible = cached.eligible
                if item.mark.visibility == nil && !editUserChangedVisibility {
                    editVisibility = cached.defaultVisibility
                }
            }
            Task {
                if let composer = try? await server.ideaComposer(for: commands.content) {
                    editVisibilityEligible = composer.eligible
                    if item.mark.visibility == nil && !editUserChangedVisibility {
                        editVisibility = composer.defaultVisibility
                    }
                }
            }
        }
    }

    private func stageInlinePhotos(_ items: [PhotosPickerItem]) async {
        editProcessingImages = true
        defer { editProcessingImages = false }
        editErrorMessage = nil
        for item in items {
            guard editImages.count < Self.maxImages else { break }
            do {
                if let staged = try await ReaderIdeaImageStager.stagePhotoItem(item, commands: commands) {
                    editImages.append(staged)
                    editNewlyStaged.append(staged)
                }
            } catch {
                editErrorMessage = error.localizedDescription
            }
        }
    }

    private func stageInlineFiles(_ urls: [URL]) {
        editErrorMessage = nil
        for url in urls {
            guard editImages.count < Self.maxImages else { break }
            do {
                let staged = try commands.stageImage(url)
                editImages.append(staged)
                editNewlyStaged.append(staged)
            } catch {
                editErrorMessage = error.localizedDescription
            }
        }
    }

    private func cleanupInlineStagedImages() {
        for staged in editNewlyStaged {
            try? commands.discardStagedImage(staged)
        }
        editNewlyStaged.removeAll()
    }

    private func detailEntryText(for item: ReaderIdeaPopoverItem) -> String {
        if item.likeCount > 0 || item.commentCount > 0 {
            return bookDockText("\(item.likeCount) 赞 · \(item.commentCount) 评论")
        }
        return bookDockText("查看详情")
    }

    private func relativeTimeText(for timestampMs: Int?) -> String? {
        ReaderIdeaTimeFormatter.relativeString(for: timestampMs)
    }

    private func highlightColor(for raw: String) -> Color {
        ReaderHighlightColor(rawValue: raw)?.color ?? .yellow
    }
}

private struct PopoverImagePreviewStrip: View {
    let images: [ReaderContentImage]
    let maxVisible: Int
    let commands: AnnotationCommands
    let server: BookDockServer?
    let onTapOverflow: () -> Void

    @State private var loadedImages: [String: UIImage] = [:]
    @State private var failedImageIDs: Set<String> = []
    @State private var viewingImage: PopoverLightboxImage?

    private var visibleImages: [ReaderContentImage] {
        Array(images.prefix(maxVisible))
    }

    private var overflowCount: Int {
        max(0, images.count - maxVisible)
    }

    var body: some View {
        HStack(spacing: 8) {
            ForEach(Array(visibleImages.enumerated()), id: \.element.id) { index, item in
                let isOverflowSlot = overflowCount > 0 && index == visibleImages.count - 1
                Button {
                    if isOverflowSlot {
                        onTapOverflow()
                    } else if let uiImage = loadedImages[item.id] {
                        viewingImage = PopoverLightboxImage(id: item.id, image: uiImage)
                    }
                } label: {
                    ZStack {
                        if let uiImage = loadedImages[item.id] {
                            Image(uiImage: uiImage)
                                .resizable()
                                .scaledToFill()
                        } else if failedImageIDs.contains(item.id) {
                            Color(.tertiarySystemFill)
                            Image(systemName: "photo")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        } else {
                            Color(.tertiarySystemFill)
                            ProgressView()
                                .controlSize(.small)
                        }

                        if isOverflowSlot {
                            Color.black.opacity(0.45)
                            Text("+\(overflowCount)")
                                .font(.caption.weight(.semibold).monospacedDigit())
                                .foregroundStyle(.white)
                        }
                    }
                    .frame(width: 56, height: 56)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                    )
                }
                .buttonStyle(.plain)
                .task(id: item.id) {
                    guard loadedImages[item.id] == nil else { return }
                    do {
                        let data = try await commands.imageData(item, server: server)
                        if let uiImage = await DiskImageCache.decodeThumbnailAsync(data: data, maxPixelSize: 1200) {
                            failedImageIDs.remove(item.id)
                            loadedImages[item.id] = uiImage
                        } else {
                            failedImageIDs.insert(item.id)
                        }
                    } catch {
                        if !BookDockServer.isCancellation(error) {
                            failedImageIDs.insert(item.id)
                        }
                    }
                }
            }
        }
        .fullScreenCover(item: $viewingImage) { entry in
            ContentImageLightboxView(image: entry.image)
        }
    }
}

private struct PopoverLightboxImage: Identifiable {
    let id: String
    let image: UIImage
}

enum ReaderIdeaTimeFormatter {
    static func relativeString(for timestampMs: Int?) -> String? {
        guard let timestampMs, timestampMs > 0 else { return nil }
        let date = Date(timeIntervalSince1970: Double(timestampMs) / 1000.0)
        let now = Date()
        if now.timeIntervalSince(date) < 60 {
            return bookDockText("刚刚")
        }
        let formatter = RelativeDateTimeFormatter()
        formatter.unitsStyle = .short
        return formatter.localizedString(for: date, relativeTo: now)
    }
}

struct ReaderIdeaListSheet: View {
    let items: [ReaderIdeaPopoverItem]
    let commands: AnnotationCommands
    let server: BookDockServer?
    let onSelectDetail: (ReaderIdeaPopoverItem) -> Void
    let onWriteOwnIdea: (ReaderAnchor) -> Void
    let onClose: () -> Void

    private var hasDistinctRanges: Bool {
        Set(items.map(\.cfi)).count > 1
    }

    var body: some View {
        NavigationStack {
            List {
                ForEach(items) { item in
                    Button {
                        onSelectDetail(item)
                    } label: {
                        VStack(alignment: .leading, spacing: 8) {
                            HStack(spacing: 6) {
                                Text(item.own ? bookDockText("我的想法") : (item.authorName ?? bookDockText("书友")))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(item.own ? .blue : .secondary)

                                if let time = ReaderIdeaTimeFormatter.relativeString(for: item.mark.updatedAt ?? item.mark.createdAt) {
                                    Text("·")
                                        .font(.caption)
                                        .foregroundStyle(.tertiary)
                                    Text(time)
                                        .font(.caption)
                                        .foregroundStyle(.tertiary)
                                }

                                Spacer()

                                if item.likeCount > 0 || item.commentCount > 0 {
                                    Text(bookDockText("\(item.likeCount) 赞 · \(item.commentCount) 评论"))
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }

                                Image(systemName: "chevron.right")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }

                            if hasDistinctRanges {
                                let excerpt = item.mark.text.trimmingCharacters(in: .whitespacesAndNewlines)
                                if !excerpt.isEmpty {
                                    Text(excerpt)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                        .padding(.leading, 8)
                                        .overlay(alignment: .leading) {
                                            RoundedRectangle(cornerRadius: 1)
                                                .fill(Color.secondary.opacity(0.35))
                                                .frame(width: 2)
                                        }
                                }
                            }

                            let noteBody = (item.mark.note ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                            if !noteBody.isEmpty {
                                Text(noteBody)
                                    .font(.subheadline)
                                    .foregroundStyle(.primary)
                                    .lineSpacing(3)
                                    .lineLimit(4)
                            }

                            if let images = item.mark.images, !images.isEmpty {
                                IdeaImageStripView(
                                    images: images,
                                    commands: commands,
                                    server: server,
                                    thumbnailSize: 52
                                )
                            }
                        }
                        .padding(.vertical, 4)
                    }
                    .buttonStyle(.plain)
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(bookDockText("想法（\(items.count)）"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        onClose()
                    } label: {
                        Image(systemName: "xmark")
                    }
                    .accessibilityLabel(bookDockText("关闭"))
                }
                if let primary = items.first {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button {
                            onWriteOwnIdea(primary.anchor)
                        } label: {
                            Image(systemName: "square.and.pencil")
                        }
                        .accessibilityLabel(bookDockText("写我的想法"))
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

#Preview("Idea Popover - Local Private") {
    let sampleMark = ReaderMark(
        id: "local-1",
        type: .note,
        cfiRange: "epubcfi(/6/4!/4/2/1:0,/4/2/1:20)",
        cfiAnchor: nil,
        text: "给岁月以文明，而不是给文明以岁月。",
        note: "读到大低谷纪念碑这一段，非常有力量，值得反复回味。",
        chapter: "大低谷纪念碑",
        style: "dashed",
        color: "yellow",
        revisionId: "preview",
        locationAvailable: true,
        createdAt: Int(Date().addingTimeInterval(-3600).timeIntervalSince1970 * 1000)
    )
    ReaderIdeaPopoverContent(
        items: [
            ReaderIdeaPopoverItem(
                id: sampleMark.id,
                mark: sampleMark,
                cfi: sampleMark.cfiRange ?? "",
                rect: CGRect(x: 80, y: 260, width: 220, height: 24),
                own: true,
                authorName: nil,
                likeCount: 0,
                commentCount: 0,
                isShared: false,
                anchor: ReaderAnchor(cfi: sampleMark.cfiRange ?? "", text: sampleMark.text, chapter: sampleMark.chapter)
            )
        ],
        currentIndex: .constant(0),
        overlappingHighlight: nil,
        isRemote: false,
        commands: AnnotationCommands(content: .device(bookID: UUID(), revisionID: "preview")),
        server: nil,
        onFocusItem: { _ in },
        onEdit: { _ in },
        onInlineSave: { _, _, _, _ in },
        onWriteOwnIdea: { _ in },
        onShare: { _ in },
        onDelete: { _ in },
        onOpenDetail: { _ in },
        onOpenAllList: { _ in },
        onSelectHighlight: { _ in }
    )
    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    .padding()
}

#Preview("Idea Popover - Shared Friend Compact") {
    let friendMark = ReaderMark(
        id: "friend-1",
        type: .note,
        cfiRange: "epubcfi(/6/4!/4/2/1:0,/4/2/1:30)",
        cfiAnchor: nil,
        text: "远处，渐渐驶来一辆黑色的轿车。",
        note: "多人共享想法测试",
        chapter: "第2章",
        style: "dashed",
        color: "#9ca3af",
        revisionId: "preview",
        locationAvailable: true,
        createdAt: Int(Date().addingTimeInterval(-540).timeIntervalSince1970 * 1000),
        visibility: .shared
    )
    ReaderIdeaPopoverContent(
        items: [
            ReaderIdeaPopoverItem(
                id: friendMark.id,
                mark: friendMark,
                cfi: friendMark.cfiRange ?? "",
                rect: CGRect(x: 70, y: 240, width: 240, height: 44),
                own: false,
                authorName: "林远",
                likeCount: 0,
                commentCount: 0,
                isShared: true,
                anchor: ReaderAnchor(cfi: friendMark.cfiRange ?? "", text: friendMark.text, chapter: friendMark.chapter)
            )
        ],
        currentIndex: .constant(0),
        overlappingHighlight: nil,
        isRemote: true,
        commands: AnnotationCommands(content: .device(bookID: UUID(), revisionID: "preview")),
        server: nil,
        onFocusItem: { _ in },
        onEdit: { _ in },
        onInlineSave: { _, _, _, _ in },
        onWriteOwnIdea: { _ in },
        onShare: { _ in },
        onDelete: { _ in },
        onOpenDetail: { _ in },
        onOpenAllList: { _ in },
        onSelectHighlight: { _ in }
    )
    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    .padding()
}

#Preview("Idea Popover - Overlapping & Long") {
    let longMark = ReaderMark(
        id: "long-1",
        type: .note,
        cfiRange: "epubcfi(/6/4!/4/2/1:0,/4/2/1:12)",
        cfiAnchor: nil,
        text: "给岁月以文明",
        note: "这是一条非常长的想法测试，用来验证超过五行的内容在轻便签里优雅截断而不是在很窄的气泡里面做嵌套滚动，底部自动出现查看详情入口，点击后直接展开完整详情视图查看全文和全部配图。",
        chapter: "大低谷纪念碑",
        style: "dashed",
        color: "yellow",
        revisionId: "preview",
        locationAvailable: true,
        createdAt: Int(Date().addingTimeInterval(-7200).timeIntervalSince1970 * 1000)
    )
    let mark2 = ReaderMark(
        id: "friend-2",
        type: .note,
        cfiRange: "epubcfi(/6/4!/4/2/1:0,/4/2/1:30)",
        cfiAnchor: nil,
        text: "给岁月以文明，而不是给文明以岁月。",
        note: "书友批注：大低谷之后人类才真正学会珍惜当下的生活。",
        chapter: "大低谷纪念碑",
        style: "dashed",
        color: "#9ca3af",
        revisionId: "preview",
        locationAvailable: true,
        createdAt: Int(Date().addingTimeInterval(-86400).timeIntervalSince1970 * 1000),
        visibility: .shared
    )
    ReaderIdeaPopoverContent(
        items: [
            ReaderIdeaPopoverItem(
                id: longMark.id,
                mark: longMark,
                cfi: longMark.cfiRange ?? "",
                rect: CGRect(x: 90, y: 240, width: 160, height: 22),
                own: true,
                authorName: nil,
                likeCount: 0,
                commentCount: 0,
                isShared: false,
                anchor: ReaderAnchor(cfi: longMark.cfiRange ?? "", text: longMark.text, chapter: longMark.chapter)
            ),
            ReaderIdeaPopoverItem(
                id: mark2.id,
                mark: mark2,
                cfi: mark2.cfiRange ?? "",
                rect: CGRect(x: 70, y: 240, width: 240, height: 44),
                own: false,
                authorName: "林远",
                likeCount: 5,
                commentCount: 1,
                isShared: true,
                anchor: ReaderAnchor(cfi: mark2.cfiRange ?? "", text: mark2.text, chapter: mark2.chapter)
            )
        ],
        currentIndex: .constant(0),
        overlappingHighlight: nil,
        isRemote: true,
        commands: AnnotationCommands(content: .device(bookID: UUID(), revisionID: "preview")),
        server: nil,
        onFocusItem: { _ in },
        onEdit: { _ in },
        onInlineSave: { _, _, _, _ in },
        onWriteOwnIdea: { _ in },
        onShare: { _ in },
        onDelete: { _ in },
        onOpenDetail: { _ in },
        onOpenAllList: { _ in },
        onSelectHighlight: { _ in }
    )
    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    .padding()
    .preferredColorScheme(.dark)
}

#Preview("Idea List Sheet") {
    let items: [ReaderIdeaPopoverItem] = [
        ReaderIdeaPopoverItem(
            id: "1",
            mark: ReaderMark(
                id: "1", type: .note, cfiRange: "epubcfi(/6/4!/4/2/1:0,/4/2/1:12)", cfiAnchor: nil,
                text: "给岁月以文明", note: "这半句本身就是全书的题眼。", chapter: "大低谷纪念碑",
                style: "dashed", color: "yellow", revisionId: "preview", locationAvailable: true,
                createdAt: Int(Date().addingTimeInterval(-300).timeIntervalSince1970 * 1000)
            ),
            cfi: "epubcfi(/6/4!/4/2/1:0,/4/2/1:12)", rect: nil, own: true, authorName: nil,
            likeCount: 2, commentCount: 1, isShared: true,
            anchor: ReaderAnchor(cfi: "epubcfi(/6/4!/4/2/1:0,/4/2/1:12)", text: "给岁月以文明", chapter: "大低谷纪念碑")
        ),
        ReaderIdeaPopoverItem(
            id: "2",
            mark: ReaderMark(
                id: "2", type: .note, cfiRange: "epubcfi(/6/4!/4/2/1:0,/4/2/1:30)", cfiAnchor: nil,
                text: "给岁月以文明，而不是给文明以岁月。", note: "大低谷之后人类才真正学会珍惜当下的生活。", chapter: "大低谷纪念碑",
                style: "dashed", color: "#9ca3af", revisionId: "preview", locationAvailable: true,
                createdAt: Int(Date().addingTimeInterval(-7200).timeIntervalSince1970 * 1000)
            ),
            cfi: "epubcfi(/6/4!/4/2/1:0,/4/2/1:30)", rect: nil, own: false, authorName: "林远",
            likeCount: 5, commentCount: 3, isShared: true,
            anchor: ReaderAnchor(cfi: "epubcfi(/6/4!/4/2/1:0,/4/2/1:30)", text: "给岁月以文明，而不是给文明以岁月。", chapter: "大低谷纪念碑")
        )
    ]
    ReaderIdeaListSheet(
        items: items,
        commands: AnnotationCommands(content: .device(bookID: UUID(), revisionID: "preview")),
        server: nil,
        onSelectDetail: { _ in },
        onWriteOwnIdea: { _ in },
        onClose: {}
    )
}
