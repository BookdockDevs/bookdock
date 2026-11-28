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
        if let data = try? await commands.imageData(item, server: server),
           let uiImage = UIImage(data: data) {
            loadedImages[item.id] = uiImage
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
    @State private var visibilityEligible = false
    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    @State private var importingFiles = false
    @State private var processingImages = false
    @State private var errorMessage: String?

    init(
        title: String,
        excerpt: String? = nil,
        initialText: String,
        isNote: Bool,
        isRemote: Bool,
        initialImages: [ReaderContentImage] = [],
        initialVisibility: ReaderVisibility? = nil,
        commands: AnnotationCommands,
        server: BookDockServer?,
        onSave: @escaping (String, [ReaderContentImage]?, ReaderVisibility?) -> Void,
        onCancel: @escaping () -> Void
    ) {
        self.title = title
        self.excerpt = excerpt
        self.isNote = isNote
        self.isRemote = isRemote
        self.commands = commands
        self.server = server
        self.onSave = onSave
        self.onCancel = onCancel
        _text = State(initialValue: initialText)
        _images = State(initialValue: initialImages)
        _visibility = State(initialValue: initialVisibility ?? .private)
    }

    private var canSave: Bool {
        let hasText = !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return hasText || (isNote && !images.isEmpty)
    }

    var body: some View {
        NavigationStack {
            Form {
                if let excerpt, !excerpt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Section {
                        Text(excerpt.trimmingCharacters(in: .whitespacesAndNewlines))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(3)
                    }
                }

                Section {
                    TextEditor(text: $text)
                        .frame(minHeight: 140)
                }

                if isNote {
                    Section {
                        if !images.isEmpty {
                            IdeaImageStripView(
                                images: images,
                                commands: commands,
                                server: server,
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
                            HStack(spacing: 12) {
                                PhotosPicker(
                                    selection: $selectedPhotoItems,
                                    maxSelectionCount: max(1, Self.maxImages - images.count),
                                    matching: .images
                                ) {
                                    Label(bookDockText("从相册选择"), systemImage: "photo")
                                }
                                .buttonStyle(.borderless)

                                Spacer()

                                Button {
                                    importingFiles = true
                                } label: {
                                    Label(bookDockText("选择文件"), systemImage: "folder")
                                }
                                .buttonStyle(.borderless)
                            }
                            .disabled(processingImages)
                        }
                    } header: {
                        HStack {
                            Text(bookDockText("图片附件"))
                            Spacer()
                            Text("\(images.count)/\(Self.maxImages)")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }

                    if isRemote && visibilityEligible {
                        Section {
                            Picker(bookDockText("可见性"), selection: $visibility) {
                                Text(bookDockText("私密")).tag(ReaderVisibility.private)
                                Text(bookDockText("共享")).tag(ReaderVisibility.shared)
                            }
                        }
                    }
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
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
                    .disabled(!canSave || processingImages)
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
                if let composer = try? await server.ideaComposer(for: commands.content) {
                    visibilityEligible = composer.eligible
                }
            }
        }
        .tint(.primary)
    }

    private func stagePhotoPickerItems(_ items: [PhotosPickerItem]) async {
        processingImages = true
        defer { processingImages = false }
        errorMessage = nil

        for item in items {
            guard images.count < Self.maxImages else { break }
            do {
                guard let rawData = try await item.loadTransferable(type: Data.self) else { continue }
                let fileExtension = Self.supportedImageExtension(for: rawData)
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

                let staged = try commands.stageImage(tempURL)
                images.append(staged)
                newlyStaged.append(staged)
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
