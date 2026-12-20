import ImageIO
import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct IdeaImageStripView: View {
    let images: [ReaderContentImage]
    let commands: AnnotationCommands?
    let server: BookDockServer?
    var thumbnailSize: CGFloat = 64
    var onRemove: ((ReaderContentImage) -> Void)? = nil

    @State private var loadedImages: [String: UIImage] = [:]
    @State private var failedImageIDs: Set<String> = []
    @State private var viewingImage: IdentifiableUIImage?

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                ForEach(images) { item in
                    ZStack(alignment: .topTrailing) {
                        Button {
                            if let uiImage = loadedImages[item.id] {
                                viewingImage = IdentifiableUIImage(id: item.id, image: uiImage)
                            }
                        } label: {
                            Group {
                                if let uiImage = loadedImages[item.id] {
                                    Image(uiImage: uiImage)
                                        .resizable()
                                        .scaledToFill()
                                } else if failedImageIDs.contains(item.id) {
                                    ZStack {
                                        Color(.tertiarySystemFill)
                                        Image(systemName: "photo")
                                            .font(.subheadline)
                                            .foregroundStyle(.secondary)
                                    }
                                } else {
                                    ZStack {
                                        Color(.tertiarySystemFill)
                                        ProgressView()
                                            .controlSize(.small)
                                    }
                                }
                            }
                            .frame(width: thumbnailSize, height: thumbnailSize)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                            )
                        }
                        .buttonStyle(.plain)

                        if let onRemove {
                            Button {
                                onRemove(item)
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .font(.system(size: 18))
                                    .foregroundStyle(.white, Color.black.opacity(0.65))
                            }
                            .buttonStyle(.plain)
                            .offset(x: 5, y: -5)
                            .accessibilityLabel(bookDockText("删除图片"))
                        }
                    }
                    .padding(.top, onRemove != nil ? 6 : 0)
                    .padding(.trailing, onRemove != nil ? 6 : 0)
                    .task(id: item.id) {
                        await loadImageIfNeeded(item)
                    }
                }
            }
        }
        .fullScreenCover(item: $viewingImage) { entry in
            ContentImageLightboxView(image: entry.image)
        }
    }

    private func loadImageIfNeeded(_ item: ReaderContentImage) async {
        guard loadedImages[item.id] == nil, let commands else { return }
        do {
            let data = try await commands.imageData(item, server: server)
            if let uiImage = UIImage(data: data) {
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

private struct IdentifiableUIImage: Identifiable {
    let id: String
    let image: UIImage
}

struct ContentImageLightboxView: View {
    let image: UIImage
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()

            Image(uiImage: image)
                .resizable()
                .scaledToFit()
                .frame(maxWidth: .infinity, maxHeight: .infinity)

            Button {
                dismiss()
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .font(.title)
                    .foregroundStyle(.white.opacity(0.9), Color.white.opacity(0.2))
                    .padding(20)
            }
            .accessibilityLabel(bookDockText("关闭"))
        }
    }
}

enum ReaderIdeaImageStager {
    static func stagePhotoItem(_ item: PhotosPickerItem, commands: AnnotationCommands) async throws -> ReaderContentImage? {
        guard let rawData = try await item.loadTransferable(type: Data.self) else { return nil }
        let fileExtension = supportedImageExtension(for: rawData)
        let outputData: Data
        let outputExt: String
        if let fileExtension {
            outputData = rawData
            outputExt = fileExtension
        } else if let uiImage = UIImage(data: rawData), let jpeg = uiImage.jpegData(compressionQuality: 0.88) {
            outputData = jpeg
            outputExt = "jpg"
        } else {
            throw ReaderServiceError.invalidInput
        }

        let tempURL = FileManager.default.temporaryDirectory
            .appending(component: "\(UUID().uuidString).\(outputExt)")
        try outputData.write(to: tempURL, options: .atomic)
        defer { try? FileManager.default.removeItem(at: tempURL) }

        return try commands.stageImage(tempURL)
    }

    static func supportedImageExtension(for data: Data) -> String? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              CGImageSourceGetCount(source) == 1,
              let typeID = CGImageSourceGetType(source),
              let type = UTType(typeID as String) else {
            return nil
        }
        if type == .jpeg { return "jpg" }
        if type == .png { return "png" }
        if type == .webP { return "webp" }
        return nil
    }
}

struct ReaderIdeaComposerSheet: View {
    private static let maxImages = 9

    let isNote: Bool
    let isRemote: Bool
    let commands: AnnotationCommands
    let server: BookDockServer?
    let onSave: (String, [ReaderContentImage]?, ReaderVisibility?) throws -> Void
    let onCancel: () -> Void

    @State private var text: String
    @State private var images: [ReaderContentImage]
    @State private var newlyStaged: [ReaderContentImage] = []
    @State private var visibility: ReaderVisibility
    @State private var userChangedVisibility = false
    @State private var visibilityEligible: Bool
    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    @State private var importingFiles = false
    @State private var processingImages = false
    @State private var errorMessage: String?
    @State private var didSave = false
    @FocusState private var editorFocused: Bool

    private let hasInitialVisibility: Bool

    init(
        initialText: String,
        isNote: Bool = true,
        isRemote: Bool,
        initialImages: [ReaderContentImage] = [],
        initialVisibility: ReaderVisibility? = nil,
        previewVisibilityEligible: Bool = false,
        commands: AnnotationCommands,
        server: BookDockServer?,
        onSave: @escaping (String, [ReaderContentImage]?, ReaderVisibility?) throws -> Void,
        onCancel: @escaping () -> Void
    ) {
        self.isNote = isNote
        self.isRemote = isRemote
        self.hasInitialVisibility = initialVisibility != nil
        self.commands = commands
        self.server = server
        self.onSave = onSave
        self.onCancel = onCancel
        _text = State(initialValue: initialText)
        _images = State(initialValue: initialImages)
        _visibility = State(initialValue: initialVisibility ?? .private)
        _visibilityEligible = State(initialValue: previewVisibilityEligible)
    }

    private var canSave: Bool {
        let hasText = !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return hasText || (isNote && !images.isEmpty)
    }

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    TextField(bookDockText("写下你的想法…"), text: $text, axis: .vertical)
                        .font(.body)
                        .lineSpacing(4)
                        .lineLimit(3...12)
                        .focused($editorFocused)
                        .frame(maxWidth: .infinity, minHeight: 88, alignment: .topLeading)

                    if isNote && !images.isEmpty {
                        IdeaImageStripView(
                            images: images,
                            commands: commands,
                            server: server,
                            thumbnailSize: 68,
                            onRemove: { removed in
                                images.removeAll { $0.id == removed.id }
                                if let idx = newlyStaged.firstIndex(where: { $0.id == removed.id }) {
                                    let staged = newlyStaged.remove(at: idx)
                                    try? commands.discardStagedImage(staged)
                                }
                            }
                        )
                    }
                }
                .padding(.horizontal, 18)
                .padding(.top, 22)
                .padding(.bottom, 12)
                .frame(maxWidth: .infinity, alignment: .topLeading)
                .contentShape(Rectangle())
                .onTapGesture {
                    editorFocused = true
                }
            }
            .scrollDismissesKeyboard(.interactively)

            if let errorMessage {
                HStack(spacing: 8) {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button {
                        self.errorMessage = nil
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("关闭"))
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 6)
            }

            Divider()

            toolbarRow
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
        }
        .presentationDetents(images.isEmpty ? [.height(216), .medium] : [.height(296), .medium])
        .presentationDragIndicator(.visible)
        .presentationCornerRadius(24)
        .interactiveDismissDisabled(processingImages)
        .onAppear {
            DispatchQueue.main.async {
                editorFocused = true
            }
        }
        .onDisappear {
            if !didSave {
                for staged in newlyStaged {
                    try? commands.discardStagedImage(staged)
                }
                newlyStaged.removeAll()
            }
        }
        .onChange(of: selectedPhotoItems) { _, items in
            guard !items.isEmpty else { return }
            let picked = items
            selectedPhotoItems = []
            Task { await stagePhotoPickerItems(picked) }
        }
        .fileImporter(
            isPresented: $importingFiles,
            allowedContentTypes: [.jpeg, .png, .webP],
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case let .success(urls):
                stageFileURLs(urls)
            case let .failure(error):
                errorMessage = error.localizedDescription
            }
        }
        .task {
            guard isNote && isRemote, let server else { return }
            if let cached = server.cachedIdeaComposer(for: commands.content) {
                visibilityEligible = cached.eligible
                if !hasInitialVisibility && !userChangedVisibility {
                    visibility = cached.defaultVisibility
                }
            }
            if let composer = try? await server.ideaComposer(for: commands.content) {
                visibilityEligible = composer.eligible
                if !hasInitialVisibility && !userChangedVisibility {
                    visibility = composer.defaultVisibility
                }
            }
        }
    }

    private var toolbarRow: some View {
        HStack(spacing: 12) {
            if isNote {
                let atLimit = images.count >= Self.maxImages
                PhotosPicker(
                    selection: $selectedPhotoItems,
                    maxSelectionCount: max(1, Self.maxImages - images.count),
                    matching: .images
                ) {
                    Image(systemName: "photo")
                        .font(.body.weight(.medium))
                        .frame(width: 32, height: 32)
                        .contentShape(Rectangle())
                }
                .tint(.secondary)
                .foregroundStyle(.secondary)
                .disabled(processingImages || atLimit)
                .accessibilityLabel(bookDockText("从相册选择"))

                Button {
                    importingFiles = true
                } label: {
                    Image(systemName: "folder")
                        .font(.body.weight(.medium))
                        .frame(width: 32, height: 32)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .foregroundStyle(.secondary)
                .disabled(processingImages || atLimit)
                .accessibilityLabel(bookDockText("选择文件"))

                if !images.isEmpty || processingImages {
                    HStack(spacing: 4) {
                        if processingImages {
                            ProgressView()
                                .controlSize(.small)
                        }
                        Text("\(images.count)/\(Self.maxImages)")
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                }
            }

            if isNote && isRemote && visibilityEligible {
                Menu {
                    Button {
                        visibility = .private
                        userChangedVisibility = true
                    } label: {
                        Label(bookDockText("私密"), systemImage: visibility == .private ? "checkmark" : "lock")
                    }
                    Button {
                        visibility = .shared
                        userChangedVisibility = true
                    } label: {
                        Label(bookDockText("共享"), systemImage: visibility == .shared ? "checkmark" : "globe")
                    }
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: visibility == .shared ? "globe" : "lock.fill")
                            .font(.caption2)
                        Text(visibility == .shared ? bookDockText("共享") : bookDockText("私密"))
                            .font(.caption.weight(.medium))
                    }
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.tertiarySystemFill), in: Capsule())
                }
                .accessibilityLabel(bookDockText("可见性"))
            }

            Spacer(minLength: 4)

            Button(bookDockText("保存")) {
                do {
                    try onSave(
                        text,
                        isNote ? images : nil,
                        (isNote && isRemote && visibilityEligible) ? visibility : nil
                    )
                    didSave = true
                    newlyStaged.removeAll()
                } catch {
                    errorMessage = error.localizedDescription
                }
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.capsule)
            .controlSize(.small)
            .tint(.blue)
            .disabled(!canSave || processingImages)
        }
    }

    private func stagePhotoPickerItems(_ items: [PhotosPickerItem]) async {
        processingImages = true
        defer { processingImages = false }
        errorMessage = nil

        for item in items {
            guard images.count < Self.maxImages else { break }
            do {
                if let staged = try await ReaderIdeaImageStager.stagePhotoItem(item, commands: commands) {
                    images.append(staged)
                    newlyStaged.append(staged)
                }
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func stageFileURLs(_ urls: [URL]) {
        errorMessage = nil
        for url in urls {
            guard images.count < Self.maxImages else { break }
            do {
                let staged = try commands.stageImage(url)
                images.append(staged)
                newlyStaged.append(staged)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }
}

struct ReaderIdeaEditorSheet: View {
    private static let maxImages = 9

    let title: String
    let excerpt: String?
    let isNote: Bool
    let isRemote: Bool
    let commands: AnnotationCommands
    let server: BookDockServer?
    let onSave: (String, [ReaderContentImage]?, ReaderVisibility?) -> Void
    let onCancel: () -> Void

    @State private var text: String
    @State private var images: [ReaderContentImage]
    @State private var newlyStaged: [ReaderContentImage] = []
    @State private var visibility: ReaderVisibility
    @State private var userChangedVisibility = false
    @State private var visibilityEligible = false
    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    @State private var importingFiles = false
    @State private var processingImages = false
    @State private var errorMessage: String?
    @FocusState private var editorFocused: Bool

    private let hasInitialVisibility: Bool

    init(
        title: String,
        excerpt: String? = nil,
        initialText: String,
        isNote: Bool,
        isRemote: Bool,
        initialImages: [ReaderContentImage] = [],
        initialVisibility: ReaderVisibility? = nil,
        previewVisibilityEligible: Bool = false,
        commands: AnnotationCommands,
        server: BookDockServer?,
        onSave: @escaping (String, [ReaderContentImage]?, ReaderVisibility?) -> Void,
        onCancel: @escaping () -> Void
    ) {
        self.title = title
        self.excerpt = excerpt
        self.isNote = isNote
        self.isRemote = isRemote
        self.hasInitialVisibility = initialVisibility != nil
        self.commands = commands
        self.server = server
        self.onSave = onSave
        self.onCancel = onCancel
        _text = State(initialValue: initialText)
        _images = State(initialValue: initialImages)
        _visibility = State(initialValue: initialVisibility ?? .private)
        _visibilityEligible = State(initialValue: previewVisibilityEligible)
    }

    private var canSave: Bool {
        let hasText = !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return hasText || (isNote && !images.isEmpty)
    }

    private var trimmedExcerpt: String? {
        guard let excerpt else { return nil }
        let trimmed = excerpt.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if let trimmedExcerpt {
                        HStack(alignment: .top, spacing: 10) {
                            RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                                .fill(Color.secondary.opacity(0.35))
                                .frame(width: 3)

                            Text(trimmedExcerpt)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(3)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .fixedSize(horizontal: false, vertical: true)

                        Divider()
                            .opacity(0.5)
                    }

                    TextField(bookDockText("写下你的想法…"), text: $text, axis: .vertical)
                        .font(.body)
                        .lineSpacing(5)
                        .focused($editorFocused)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    if isNote && !images.isEmpty {
                        IdeaImageStripView(
                            images: images,
                            commands: commands,
                            server: server,
                            thumbnailSize: 84,
                            onRemove: { removed in
                                images.removeAll { $0.id == removed.id }
                                if let idx = newlyStaged.firstIndex(where: { $0.id == removed.id }) {
                                    let staged = newlyStaged.remove(at: idx)
                                    try? commands.discardStagedImage(staged)
                                }
                            }
                        )
                        .padding(.top, 4)
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 14)
                .padding(.bottom, 24)
                .frame(maxWidth: .infinity, minHeight: 260, alignment: .topLeading)
                .contentShape(Rectangle())
                .onTapGesture {
                    editorFocused = true
                }
            }
            .scrollDismissesKeyboard(.interactively)
            .background(Color(.systemBackground))
            .safeAreaInset(edge: .bottom, spacing: 0) {
                bottomBar
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        cleanupNewStagedImages()
                        onCancel()
                    }
                    .disabled(processingImages)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        onSave(
                            text,
                            isNote ? images : nil,
                            (isNote && isRemote && visibilityEligible) ? visibility : nil
                        )
                    }
                    .fontWeight(.semibold)
                    .disabled(!canSave || processingImages)
                }
            }
            .onAppear {
                if text.isEmpty {
                    editorFocused = true
                }
            }
            .onChange(of: selectedPhotoItems) { _, items in
                guard !items.isEmpty else { return }
                let picked = items
                selectedPhotoItems = []
                Task { await stagePhotoPickerItems(picked) }
            }
            .fileImporter(
                isPresented: $importingFiles,
                allowedContentTypes: [.jpeg, .png, .webP],
                allowsMultipleSelection: true
            ) { result in
                switch result {
                case let .success(urls):
                    stageFileURLs(urls)
                case let .failure(error):
                    errorMessage = error.localizedDescription
                }
            }
            .task {
                guard isNote && isRemote, let server else { return }
                if let cached = server.cachedIdeaComposer(for: commands.content) {
                    visibilityEligible = cached.eligible
                    if !hasInitialVisibility && !userChangedVisibility {
                        visibility = cached.defaultVisibility
                    }
                }
                if let composer = try? await server.ideaComposer(for: commands.content) {
                    visibilityEligible = composer.eligible
                    if !hasInitialVisibility && !userChangedVisibility {
                        visibility = composer.defaultVisibility
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var bottomBar: some View {
        let hasAttachmentBar = isNote
        let hasVisibility = isNote && isRemote && visibilityEligible
        if hasAttachmentBar || hasVisibility || errorMessage != nil {
            VStack(spacing: 0) {
                if let errorMessage {
                    HStack(spacing: 8) {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Button {
                            self.errorMessage = nil
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(bookDockText("关闭"))
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(Color(.secondarySystemBackground))
                }

                if hasAttachmentBar || hasVisibility {
                    Divider()
                    HStack(spacing: 12) {
                        if isNote {
                            let atLimit = images.count >= Self.maxImages
                            PhotosPicker(
                                selection: $selectedPhotoItems,
                                maxSelectionCount: max(1, Self.maxImages - images.count),
                                matching: .images
                            ) {
                                Image(systemName: "photo")
                                    .font(.body.weight(.medium))
                                    .frame(width: 34, height: 34)
                                    .contentShape(Rectangle())
                            }
                            .disabled(processingImages || atLimit)
                            .accessibilityLabel(bookDockText("从相册选择"))

                            Button {
                                importingFiles = true
                            } label: {
                                Image(systemName: "folder")
                                    .font(.body.weight(.medium))
                                    .frame(width: 34, height: 34)
                                    .contentShape(Rectangle())
                            }
                            .disabled(processingImages || atLimit)
                            .accessibilityLabel(bookDockText("选择文件"))

                            if !images.isEmpty || processingImages {
                                HStack(spacing: 6) {
                                    if processingImages {
                                        ProgressView()
                                            .controlSize(.small)
                                    }
                                    Text("\(images.count)/\(Self.maxImages)")
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }

                        Spacer()

                        if hasVisibility {
                            Menu {
                                Button {
                                    visibility = .private
                                    userChangedVisibility = true
                                } label: {
                                    Label(bookDockText("私密"), systemImage: visibility == .private ? "checkmark" : "lock")
                                }
                                Button {
                                    visibility = .shared
                                    userChangedVisibility = true
                                } label: {
                                    Label(bookDockText("共享"), systemImage: visibility == .shared ? "checkmark" : "globe")
                                }
                            } label: {
                                HStack(spacing: 5) {
                                    Image(systemName: visibility == .shared ? "globe" : "lock.fill")
                                        .font(.caption)
                                    Text(visibility == .shared ? bookDockText("共享") : bookDockText("私密"))
                                        .font(.subheadline.weight(.medium))
                                    Image(systemName: "chevron.up.chevron.down")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                                .foregroundStyle(.primary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(Color(.secondarySystemFill), in: Capsule())
                            }
                            .accessibilityLabel(bookDockText("可见性"))
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(.bar)
                }
            }
        }
    }

    private func stagePhotoPickerItems(_ items: [PhotosPickerItem]) async {
        processingImages = true
        defer { processingImages = false }
        errorMessage = nil

        for item in items {
            guard images.count < Self.maxImages else { break }
            do {
                if let staged = try await ReaderIdeaImageStager.stagePhotoItem(item, commands: commands) {
                    images.append(staged)
                    newlyStaged.append(staged)
                }
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func stageFileURLs(_ urls: [URL]) {
        errorMessage = nil
        for url in urls {
            guard images.count < Self.maxImages else { break }
            do {
                let staged = try commands.stageImage(url)
                images.append(staged)
                newlyStaged.append(staged)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func cleanupNewStagedImages() {
        for staged in newlyStaged {
            try? commands.discardStagedImage(staged)
        }
        newlyStaged.removeAll()
    }

    private static func supportedImageExtension(for data: Data) -> String? {
        ReaderIdeaImageStager.supportedImageExtension(for: data)
    }
}

#Preview("Idea Composer - Compact Local") {
    ReaderIdeaComposerSheet(
        initialText: "读到大低谷纪念碑这一段，非常有力量。",
        isRemote: false,
        commands: AnnotationCommands(content: .device(bookID: UUID(), revisionID: "preview")),
        server: nil,
        onSave: { _, _, _ in },
        onCancel: {}
    )
}

#Preview("Idea Composer - Compact Remote") {
    ReaderIdeaComposerSheet(
        initialText: "",
        isRemote: true,
        initialVisibility: .shared,
        previewVisibilityEligible: true,
        commands: AnnotationCommands(content: .device(bookID: UUID(), revisionID: "preview")),
        server: nil,
        onSave: { _, _, _ in },
        onCancel: {}
    )
    .preferredColorScheme(.dark)
}

#Preview("Idea Editor") {
    ReaderIdeaEditorSheet(
        title: "想法",
        excerpt: "给岁月以文明，而不是给文明以岁月。",
        initialText: "读到大低谷纪念碑这一段，非常有力量。",
        isNote: true,
        isRemote: false,
        commands: AnnotationCommands(content: .device(bookID: UUID(), revisionID: "preview")),
        server: nil,
        onSave: { _, _, _ in },
        onCancel: {}
    )
}

#Preview("Idea Editor - Remote") {
    ReaderIdeaEditorSheet(
        title: "想法",
        excerpt: "给岁月以文明，而不是给文明以岁月。",
        initialText: "",
        isNote: true,
        isRemote: true,
        initialVisibility: .shared,
        previewVisibilityEligible: true,
        commands: AnnotationCommands(content: .device(bookID: UUID(), revisionID: "preview")),
        server: nil,
        onSave: { _, _, _ in },
        onCancel: {}
    )
}
