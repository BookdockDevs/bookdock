import PhotosUI
import SwiftUI

struct ArchiveNoteEditSheet: View {
    private static let maxImages = 9

    let model: AppModel
    let content: ReadingContent
    let mark: ArchiveMarkItem
    let onSaved: () async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var draftText: String
    @State private var images: [ReaderContentImage]
    @State private var newlyStaged: [ReaderContentImage] = []
    @State private var visibility: ReaderVisibility
    @State private var visibilityEligible = false
    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    @State private var processingImages = false
    @State private var saving = false
    @State private var didSave = false
    @State private var errorMessage: String?

    private var commands: AnnotationCommands {
        AnnotationCommands(content: content, remote: model.remoteStore)
    }

    private var isRemote: Bool {
        if case .server = content { return true }
        return false
    }

    private var canSave: Bool {
        if mark.type == .note {
            return !draftText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !images.isEmpty
        }
        return true
    }

    init(model: AppModel, content: ReadingContent, mark: ArchiveMarkItem, onSaved: @escaping () async -> Void) {
        self.model = model
        self.content = content
        self.mark = mark
        self.onSaved = onSaved
        _draftText = State(initialValue: mark.type == .note ? (mark.note ?? "") : (mark.bookmarkText.title ?? ""))
        _images = State(initialValue: mark.images ?? [])
        _visibility = State(initialValue: mark.visibility ?? .private)
    }

    var body: some View {
        NavigationStack {
            Form {
                if mark.type == .note {
                    noteSections
                } else {
                    bookmarkSections
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(mark.type == .note ? bookDockText("编辑想法") : bookDockText("编辑书签"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        Task { await save() }
                    }
                    .fontWeight(.semibold)
                    .tint(.blue)
                    .disabled(saving || processingImages || !canSave)
                }
            }
            .onChange(of: selectedPhotoItems) { _, items in
                guard !items.isEmpty else { return }
                Task { await stageSelectedPhotos(items) }
            }
            .task {
                guard mark.type == .note, isRemote, let server = model.server else { return }
                if let context = try? await server.ideaComposer(for: content), !Task.isCancelled {
                    visibilityEligible = context.eligible
                }
            }
            .onDisappear {
                if !didSave {
                    for staged in newlyStaged {
                        try? commands.discardStagedImage(staged)
                    }
                }
            }
        }
        .tint(.primary)
        .interactiveDismissDisabled(saving || processingImages)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(Color(.systemGroupedBackground))
    }

    @ViewBuilder
    private var noteSections: some View {
        let quote = mark.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !quote.isEmpty {
            Section(bookDockText("原文摘录")) {
                Text(quote)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(4)
            }
        }

        Section(bookDockText("想法内容")) {
            ZStack(alignment: .topLeading) {
                if draftText.isEmpty {
                    Text(bookDockText("写下你的想法…"))
                        .foregroundStyle(.tertiary)
                        .padding(.top, 8)
                        .padding(.leading, 5)
                        .allowsHitTesting(false)
                }
                TextEditor(text: $draftText)
                    .frame(minHeight: 130)
            }
        }

        imagesSection

        if isRemote && visibilityEligible {
            Section(bookDockText("可见性")) {
                Picker(bookDockText("可见范围"), selection: $visibility) {
                    Text(bookDockText("仅自己可见")).tag(ReaderVisibility.private)
                    Text(bookDockText("书库共享")).tag(ReaderVisibility.shared)
                }
                .pickerStyle(.segmented)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
            }
        }
    }

    private var imagesSection: some View {
        Section {
            if !images.isEmpty {
                IdeaImageStripView(
                    images: images,
                    commands: commands,
                    server: model.server,
                    thumbnailSize: 64,
                    onRemove: { removed in
                        images.removeAll { $0.id == removed.id }
                        if let idx = newlyStaged.firstIndex(where: { $0.id == removed.id }) {
                            let staged = newlyStaged.remove(at: idx)
                            try? commands.discardStagedImage(staged)
                        }
                    }
                )
                .padding(.vertical, 4)
            }

            if images.count < Self.maxImages {
                PhotosPicker(
                    selection: $selectedPhotoItems,
                    maxSelectionCount: max(1, Self.maxImages - images.count),
                    matching: .images
                ) {
                    HStack {
                        Label(bookDockText("添加图片"), systemImage: "photo.on.rectangle.angled")
                        Spacer()
                        if processingImages {
                            ProgressView()
                                .controlSize(.small)
                        } else {
                            Text("\(images.count)/\(Self.maxImages)")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                .disabled(processingImages || saving)
            }
        } header: {
            Text(bookDockText("配图"))
        }
    }

    @ViewBuilder
    private var bookmarkSections: some View {
        Section(bookDockText("书签名称")) {
            TextField(bookDockText("输入书签名称"), text: $draftText)
        }
        if let excerpt = mark.contextText, !excerpt.isEmpty {
            Section(bookDockText("原文摘录")) {
                Text(excerpt)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private func stageSelectedPhotos(_ items: [PhotosPickerItem]) async {
        processingImages = true
        errorMessage = nil
        defer {
            processingImages = false
            selectedPhotoItems = []
        }
        for item in items {
            guard images.count < Self.maxImages else { break }
            do {
                if let staged = try await ReaderIdeaImageStager.stagePhotoItem(item, commands: commands) {
                    images.append(staged)
                    newlyStaged.append(staged)
                }
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func save() async {
        saving = true
        errorMessage = nil
        defer { saving = false }
        let updated = ReaderMark(
            id: mark.id,
            type: mark.type,
            cfiRange: mark.cfiRange,
            cfiAnchor: mark.cfiAnchor,
            text: mark.type == .bookmark ? draftText.trimmingCharacters(in: .whitespacesAndNewlines) : mark.text,
            note: mark.type == .note ? draftText : mark.note,
            chapter: mark.chapter,
            style: mark.style,
            color: mark.color,
            revisionId: mark.revisionID,
            locationAvailable: mark.locationAvailable,
            createdAt: mark.createdAt,
            updatedAt: AutomaticReadingTimer.now,
            visibility: mark.type == .note ? (isRemote && visibilityEligible ? visibility : mark.visibility) : mark.visibility,
            images: mark.type == .note ? images : mark.images,
            contextText: mark.contextText,
            chapterHref: mark.chapterHref,
            importChapterIndex: mark.importChapterIndex
        )
        do {
            let imagesChanged = mark.type == .note && images != (mark.images ?? [])
            if imagesChanged {
                try commands.saveIdea(updated, creating: false, images: images)
                if isRemote, let server = model.server {
                    try await model.remoteStore?.flush(using: server)
                }
            } else {
                try await ArchiveCommands.editNote(updated, content: content, server: model.server)
            }
            didSave = true
            dismiss()
            await onSaved()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}
