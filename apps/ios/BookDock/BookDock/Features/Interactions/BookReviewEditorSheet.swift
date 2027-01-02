import ImageIO
import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct BookReviewEditorSheet: View {
    enum Mode {
        case device(content: ReadingContent, existing: DeviceBookReview?)
        case server(
            bookVersionID: String,
            composer: InstanceReviewContext.Composer,
            existing: InstanceReview?,
            server: BookDockServer
        )
    }

    let mode: Mode
    let onSaved: () async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var rating: Double?
    @State private var title: String
    @State private var bodyText: String
    @State private var bodyFormat: ReviewBodyFormat
    @State private var visibility: ReaderVisibility
    @State private var visibilityTouched = false
    @State private var isPreviewing = false
    @State private var selectedRange = NSRange(location: 0, length: 0)
    @State private var textViewRef = WeakTextViewBox()
    @State private var saving = false
    @State private var uploadingImage = false
    @State private var selectedPhoto: PhotosPickerItem?
    @State private var showingPhotoPicker = false
    @State private var draftID = UUID().uuidString
    @State private var hasUploadedImages = false
    @State private var errorMessage: String?

    init(mode: Mode, onSaved: @escaping () async -> Void) {
        self.mode = mode
        self.onSaved = onSaved
        switch mode {
        case let .device(_, existing):
            _rating = State(initialValue: existing?.rating)
            _title = State(initialValue: existing?.title ?? "")
            _bodyText = State(initialValue: existing?.body ?? "")
            _bodyFormat = State(initialValue: existing?.bodyFormat ?? .markdown)
            _visibility = State(initialValue: .private)
        case let .server(_, composer, existing, _):
            _rating = State(initialValue: existing?.rating)
            _title = State(initialValue: existing?.title ?? "")
            _bodyText = State(initialValue: existing?.body ?? "")
            _bodyFormat = State(initialValue: existing?.bodyFormat ?? .markdown)
            _visibility = State(initialValue: existing?.visibility ?? composer.defaultVisibility)
        }
    }

    private var isEditing: Bool {
        switch mode {
        case let .device(_, existing): return existing != nil
        case let .server(_, _, existing, _): return existing != nil
        }
    }

    private var serverContext: (bookVersionID: String, existing: InstanceReview?, server: BookDockServer)? {
        if case let .server(bookVersionID, _, existing, server) = mode {
            return (bookVersionID, existing, server)
        }
        return nil
    }

    private var canUploadImage: Bool {
        bodyFormat == .markdown && serverContext != nil && !(serverContext?.bookVersionID.isEmpty ?? true)
    }

    private var titleTooLong: Bool {
        title.trimmingCharacters(in: .whitespacesAndNewlines).utf16.count > NativeDomain.limits.reviewTitle
    }

    private var canSubmit: Bool {
        let trimmedBody = bodyText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !titleTooLong, bodyText.utf16.count <= NativeDomain.limits.reviewBody else { return false }
        return (rating != nil || !trimmedBody.isEmpty) && !uploadingImage
    }

    private var showFooterBar: Bool {
        if case let .server(_, composer, _, _) = mode, composer.anchor == "source" {
            return true
        }
        return bodyFormat == .plain || uploadingImage || bodyText.utf16.count > 80_000
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                ratingRow
                Divider()

                if let errorMessage {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                    Divider()
                } else if titleTooLong {
                    Text("\(title.trimmingCharacters(in: .whitespacesAndNewlines).utf16.count)/\(NativeDomain.limits.reviewTitle)")
                        .font(.footnote.monospacedDigit())
                        .foregroundStyle(.red)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                    Divider()
                }

                if isPreviewing {
                    previewBody
                } else {
                    writeBody
                }

                if showFooterBar {
                    Divider()
                    footerBar
                }
            }
            .background(Color(.systemBackground))
            .navigationTitle(isEditing ? bookDockText("编辑书评") : bookDockText("写书评"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                    .disabled(saving)
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if bodyFormat == .markdown {
                        Button {
                            if !isPreviewing {
                                textViewRef.textView?.resignFirstResponder()
                            }
                            isPreviewing.toggle()
                        } label: {
                            Image(systemName: isPreviewing ? "pencil" : "eye")
                        }
                        .accessibilityLabel(isPreviewing ? bookDockText("返回编辑") : bookDockText("预览"))
                    }

                    Button(bookDockText("保存")) { save() }
                        .fontWeight(.semibold)
                        .tint(.blue)
                        .disabled(!canSubmit || saving)
                }
            }
            .photosPicker(isPresented: $showingPhotoPicker, selection: $selectedPhoto, matching: .images)
            .onChange(of: selectedPhoto) { _, item in
                guard let item else { return }
                selectedPhoto = nil
                Task { await uploadAndInsertImage(item) }
            }
        }
        .tint(.primary)
        .interactiveDismissDisabled(saving || uploadingImage)
        .onDisappear {
            if hasUploadedImages, let server = serverContext?.server {
                let idToCancel = draftID
                hasUploadedImages = false
                Task { try? await server.cancelContentDraft(idToCancel) }
            }
        }
    }

    // MARK: - Subviews

    private var ratingRow: some View {
        HStack(spacing: 12) {
            Text(bookDockText("评分"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
            StarRatingView(rating: rating, starSize: 22, interactive: $rating)
            Spacer()
            if rating != nil {
                Button(bookDockText("清除评分")) {
                    rating = nil
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }

    private var writeBody: some View {
        VStack(spacing: 0) {
            TextField(bookDockText("标题（可选）"), text: $title)
                .font(.title3.weight(.semibold))
                .padding(.horizontal, 16)
                .padding(.top, 14)
                .padding(.bottom, 6)

            ZStack(alignment: .topLeading) {
                if bodyText.isEmpty {
                    Text(bookDockText("写下你的书评..."))
                        .font(.body)
                        .foregroundStyle(.tertiary)
                        .padding(.horizontal, 17)
                        .padding(.top, 8)
                        .allowsHitTesting(false)
                }

                MarkdownTextView(
                    text: $bodyText,
                    selectedRange: $selectedRange,
                    textViewBox: textViewRef,
                    enableMarkdownToolbar: bodyFormat == .markdown,
                    canUploadImage: canUploadImage,
                    onAction: handleToolbarAction
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
    }

    private var previewBody: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                let trimmedTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
                if !trimmedTitle.isEmpty {
                    Text(trimmedTitle)
                        .font(.title3.weight(.bold))
                        .foregroundStyle(.primary)
                }
                let trimmedBody = bodyText.trimmingCharacters(in: .whitespacesAndNewlines)
                if trimmedBody.isEmpty {
                    Text(bookDockText("暂无正文内容"))
                        .font(.subheadline)
                        .foregroundStyle(.tertiary)
                        .padding(.top, 16)
                } else {
                    MarkdownBlockView(
                        content: bodyText,
                        bodyFont: .body,
                        server: serverContext?.server
                    )
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(16)
        }
    }

    private var footerBar: some View {
        HStack(spacing: 12) {
            if case let .server(_, composer, _, _) = mode, composer.anchor == "source" {
                Menu {
                    Button {
                        visibility = .private
                        visibilityTouched = true
                    } label: {
                        Label(bookDockText("私密"), systemImage: visibility == .private ? "checkmark" : "lock")
                    }
                    if composer.canPublishShared {
                        Button {
                            visibility = .shared
                            visibilityTouched = true
                        } label: {
                            Label(bookDockText("共享"), systemImage: visibility == .shared ? "checkmark" : "globe")
                        }
                    }
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: visibility == .private ? "lock.fill" : "globe")
                            .font(.caption2)
                        Text(visibility == .private ? bookDockText("仅自己可见") : bookDockText("共享书库可见"))
                            .font(.caption.weight(.medium))
                    }
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Color(.tertiarySystemFill), in: Capsule())
                }
            }

            if bodyFormat == .plain {
                Button(bookDockText("转为 Markdown")) {
                    bodyFormat = .markdown
                }
                .font(.caption.weight(.medium))
            }

            Spacer()

            if uploadingImage {
                HStack(spacing: 6) {
                    ProgressView().controlSize(.mini)
                    Text(bookDockText("上传图片中…"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            } else if bodyText.utf16.count > 80_000 {
                Text("\(bodyText.utf16.count) / 100000")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(bodyText.utf16.count > NativeDomain.limits.reviewBody ? Color.red : Color(.tertiaryLabel))
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }

    // MARK: - Markdown Editing Helpers

    private func handleToolbarAction(_ action: MarkdownToolbarAction) {
        switch action {
        case .heading: cycleHeading()
        case .bold: wrapSelection(prefix: "**", suffix: "**", placeholder: bookDockText("粗体"))
        case .italic: wrapSelection(prefix: "*", suffix: "*", placeholder: bookDockText("斜体"))
        case .strikethrough: wrapSelection(prefix: "~~", suffix: "~~", placeholder: bookDockText("删除线"))
        case .quote: toggleLinePrefix("> ")
        case .bulletList: toggleLinePrefix("- ")
        case .numberedList: toggleLinePrefix("1. ")
        case .link: insertLink()
        case .code: wrapSelection(prefix: "`", suffix: "`", placeholder: "code")
        case .image: showingPhotoPicker = true
        case .undo: textViewRef.textView?.undoManager?.undo()
        case .redo: textViewRef.textView?.undoManager?.redo()
        case .dismissKeyboard: textViewRef.textView?.resignFirstResponder()
        }
    }

    private func applyEdit(replacement: String, range: NSRange, newSelection: NSRange) {
        let ns = bodyText as NSString
        let safeLoc = min(max(0, range.location), ns.length)
        let safeLen = min(max(0, range.length), ns.length - safeLoc)
        let safeRange = NSRange(location: safeLoc, length: safeLen)
        let updated = ns.replacingCharacters(in: safeRange, with: replacement)
        bodyText = updated
        selectedRange = newSelection
        if let tv = textViewRef.textView {
            tv.text = updated
            tv.selectedRange = newSelection
        }
    }

    private func wrapSelection(prefix: String, suffix: String, placeholder: String) {
        let ns = bodyText as NSString
        let loc = min(max(0, selectedRange.location), ns.length)
        let len = min(max(0, selectedRange.length), ns.length - loc)
        let range = NSRange(location: loc, length: len)
        let selected = len > 0 ? ns.substring(with: range) : placeholder
        let inserted = prefix + selected + suffix
        let newCursor = NSRange(location: loc + (prefix as NSString).length, length: (selected as NSString).length)
        applyEdit(replacement: inserted, range: range, newSelection: newCursor)
    }

    private func insertLink() {
        let ns = bodyText as NSString
        let loc = min(max(0, selectedRange.location), ns.length)
        let len = min(max(0, selectedRange.length), ns.length - loc)
        let range = NSRange(location: loc, length: len)
        let label = len > 0 ? ns.substring(with: range) : bookDockText("链接")
        let inserted = "[\(label)](https://)"
        let urlStart = loc + ("[\(label)](" as NSString).length
        applyEdit(replacement: inserted, range: range, newSelection: NSRange(location: urlStart, length: 8))
    }

    private func toggleLinePrefix(_ prefix: String) {
        let ns = bodyText as NSString
        let loc = min(max(0, selectedRange.location), ns.length)
        let lineRange = ns.lineRange(for: NSRange(location: loc, length: 0))
        let line = ns.substring(with: lineRange)
        if line.hasPrefix(prefix) {
            let stripped = String(line.dropFirst(prefix.count))
            let delta = (prefix as NSString).length
            let nextLoc = max(lineRange.location, loc - delta)
            applyEdit(replacement: stripped, range: lineRange, newSelection: NSRange(location: nextLoc, length: 0))
        } else {
            let prefixed = prefix + line
            let delta = (prefix as NSString).length
            applyEdit(replacement: prefixed, range: lineRange, newSelection: NSRange(location: loc + delta, length: 0))
        }
    }

    private func cycleHeading() {
        let ns = bodyText as NSString
        let loc = min(max(0, selectedRange.location), ns.length)
        let lineRange = ns.lineRange(for: NSRange(location: loc, length: 0))
        let line = ns.substring(with: lineRange)
        let nextLine: String
        let delta: Int
        if line.hasPrefix("### ") {
            nextLine = String(line.dropFirst(4))
            delta = -4
        } else if line.hasPrefix("## ") {
            nextLine = "### " + String(line.dropFirst(3))
            delta = 1
        } else if line.hasPrefix("# ") {
            nextLine = "## " + String(line.dropFirst(2))
            delta = 1
        } else {
            nextLine = "# " + line
            delta = 2
        }
        let nextLoc = max(lineRange.location, loc + delta)
        applyEdit(replacement: nextLine, range: lineRange, newSelection: NSRange(location: nextLoc, length: 0))
    }

    private func insertAtCursor(_ snippet: String) {
        let ns = bodyText as NSString
        let loc = min(max(0, selectedRange.location), ns.length)
        let len = min(max(0, selectedRange.length), ns.length - loc)
        let range = NSRange(location: loc, length: len)
        let needsLeadingNewline = loc > 0 && !ns.substring(to: loc).hasSuffix("\n")
        let prefix = needsLeadingNewline ? "\n\n" : ""
        let inserted = prefix + snippet + "\n"
        let nextLoc = loc + (inserted as NSString).length
        applyEdit(replacement: inserted, range: range, newSelection: NSRange(location: nextLoc, length: 0))
    }

    // MARK: - Image Upload & Save

    private func uploadAndInsertImage(_ item: PhotosPickerItem) async {
        guard let ctx = serverContext, !ctx.bookVersionID.isEmpty else { return }
        uploadingImage = true
        defer { uploadingImage = false }
        errorMessage = nil

        do {
            guard let rawData = try await item.loadTransferable(type: Data.self) else { return }
            let outputData: Data
            let ext: String
            let mime: String
            if let detected = Self.imageFormat(for: rawData) {
                outputData = rawData
                ext = detected.ext
                mime = detected.mime
            } else if let image = UIImage(data: rawData), let jpeg = image.jpegData(compressionQuality: 0.88) {
                outputData = jpeg
                ext = "jpg"
                mime = "image/jpeg"
            } else {
                throw ReaderServiceError.invalidInput
            }
            guard outputData.count <= ReaderContentImage.maxBytes else {
                throw PublicationError.size
            }

            let tempURL = FileManager.default.temporaryDirectory.appending(component: "\(UUID().uuidString).\(ext)")
            try outputData.write(to: tempURL, options: .atomic)
            defer { try? FileManager.default.removeItem(at: tempURL) }

            let uploaded = try await ctx.server.uploadContentImage(
                tempURL,
                name: "review-image.\(ext)",
                mime: mime,
                draftID: draftID,
                domain: .review,
                bookVersionID: ctx.bookVersionID,
                targetID: ctx.existing?.id
            )
            hasUploadedImages = true
            let url = uploaded.url ?? "/api/v1/content-files/\(uploaded.id)"
            insertAtCursor("![](\(url))")
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func save() {
        let trimmedTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedBody = bodyText.trimmingCharacters(in: .whitespacesAndNewlines)
        saving = true
        errorMessage = nil

        Task { @MainActor in
            defer { saving = false }
            do {
                switch mode {
                case let .device(content, existing):
                    let draft = ReviewDraft(
                        rating: rating,
                        title: trimmedTitle.isEmpty ? nil : trimmedTitle,
                        body: trimmedBody.isEmpty ? nil : bodyText,
                        bodyFormat: bodyFormat,
                        visibility: .private
                    )
                    _ = try DeviceReadingRecords(content: content).saveReview(draft, expected: existing)
                case let .server(bookVersionID, composer, existing, server):
                    let effectiveVisibility: ReaderVisibility
                    if composer.anchor == "source" && composer.canPublishShared {
                        effectiveVisibility = visibilityTouched ? visibility : (existing?.visibility ?? visibility)
                    } else {
                        effectiveVisibility = .private
                    }
                    let draft = ReviewDraft(
                        rating: rating,
                        title: trimmedTitle.isEmpty ? nil : trimmedTitle,
                        body: trimmedBody.isEmpty ? nil : bodyText,
                        bodyFormat: bodyFormat,
                        visibility: effectiveVisibility,
                        attachmentDraftID: hasUploadedImages ? draftID : nil
                    )
                    if let existing {
                        _ = try await server.editReview(existing.id, draft: draft, original: existing)
                    } else {
                        _ = try await server.createReview(draft, bookVersionID: bookVersionID)
                    }
                }
                hasUploadedImages = false
                await onSaved()
                dismiss()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private static func imageFormat(for data: Data) -> (ext: String, mime: String)? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let typeID = CGImageSourceGetType(source),
              let type = UTType(typeID as String) else {
            return nil
        }
        if type == .jpeg { return ("jpg", "image/jpeg") }
        if type == .png { return ("png", "image/png") }
        if type == .webP { return ("webp", "image/webp") }
        return nil
    }
}

private enum MarkdownToolbarAction: Int {
    case heading = 1
    case bold
    case italic
    case strikethrough
    case quote
    case bulletList
    case numberedList
    case link
    case code
    case image
    case undo
    case redo
    case dismissKeyboard
}

private final class WeakTextViewBox {
    weak var textView: UITextView?
}

private struct MarkdownTextView: UIViewRepresentable {
    @Binding var text: String
    @Binding var selectedRange: NSRange
    let textViewBox: WeakTextViewBox
    let enableMarkdownToolbar: Bool
    let canUploadImage: Bool
    let onAction: (MarkdownToolbarAction) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> UITextView {
        let tv = UITextView()
        tv.delegate = context.coordinator
        tv.font = .preferredFont(forTextStyle: .body)
        tv.adjustsFontForContentSizeCategory = true
        tv.backgroundColor = .clear
        tv.textContainerInset = UIEdgeInsets(top: 8, left: 12, bottom: 24, right: 12)
        tv.keyboardDismissMode = .interactive
        tv.text = text
        tv.inputAccessoryView = context.coordinator.buildAccessoryBar(
            markdownEnabled: enableMarkdownToolbar,
            canUploadImage: canUploadImage
        )
        textViewBox.textView = tv
        return tv
    }

    func updateUIView(_ uiView: UITextView, context: Context) {
        context.coordinator.parent = self
        textViewBox.textView = uiView
        if context.coordinator.lastMarkdownEnabled != enableMarkdownToolbar
            || context.coordinator.lastCanUploadImage != canUploadImage {
            uiView.inputAccessoryView = context.coordinator.buildAccessoryBar(
                markdownEnabled: enableMarkdownToolbar,
                canUploadImage: canUploadImage
            )
            uiView.reloadInputViews()
        }
        if uiView.text != text {
            uiView.text = text
            let clampedLoc = min(selectedRange.location, (text as NSString).length)
            let clampedLen = min(selectedRange.length, (text as NSString).length - clampedLoc)
            uiView.selectedRange = NSRange(location: clampedLoc, length: clampedLen)
        }
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        var parent: MarkdownTextView
        var lastMarkdownEnabled = false
        var lastCanUploadImage = false

        init(_ parent: MarkdownTextView) {
            self.parent = parent
        }

        func buildAccessoryBar(markdownEnabled: Bool, canUploadImage: Bool) -> UIView {
            lastMarkdownEnabled = markdownEnabled
            lastCanUploadImage = canUploadImage

            let container = UIInputView(frame: CGRect(x: 0, y: 0, width: 320, height: 44), inputViewStyle: .keyboard)
            container.autoresizingMask = [.flexibleWidth]

            let scroll = UIScrollView()
            scroll.showsHorizontalScrollIndicator = false
            scroll.translatesAutoresizingMaskIntoConstraints = false

            let stack = UIStackView()
            stack.axis = .horizontal
            stack.spacing = 6
            stack.alignment = .center
            stack.translatesAutoresizingMaskIntoConstraints = false

            if markdownEnabled {
                var specs: [(String, MarkdownToolbarAction, String)] = [
                    ("number", .heading, bookDockText("标题")),
                    ("bold", .bold, bookDockText("加粗")),
                    ("italic", .italic, bookDockText("斜体")),
                    ("strikethrough", .strikethrough, bookDockText("删除线")),
                    ("text.quote", .quote, bookDockText("引用")),
                    ("list.bullet", .bulletList, bookDockText("无序列表")),
                    ("list.number", .numberedList, bookDockText("有序列表")),
                    ("link", .link, bookDockText("插入链接")),
                    ("chevron.left.forwardslash.chevron.right", .code, bookDockText("代码")),
                ]
                if canUploadImage {
                    specs.append(("photo", .image, bookDockText("插入图片")))
                }
                specs.append(("arrow.uturn.backward", .undo, bookDockText("撤销")))
                specs.append(("arrow.uturn.forward", .redo, bookDockText("重做")))

                for (symbol, action, label) in specs {
                    stack.addArrangedSubview(makeAccessoryButton(symbol: symbol, action: action, label: label))
                }
            }

            scroll.addSubview(stack)

            let dismissBtn = makeAccessoryButton(
                symbol: "keyboard.chevron.compact.down",
                action: .dismissKeyboard,
                label: bookDockText("收起键盘")
            )
            dismissBtn.translatesAutoresizingMaskIntoConstraints = false

            container.addSubview(scroll)
            container.addSubview(dismissBtn)

            NSLayoutConstraint.activate([
                scroll.leadingAnchor.constraint(equalTo: container.safeAreaLayoutGuide.leadingAnchor, constant: 8),
                scroll.topAnchor.constraint(equalTo: container.topAnchor),
                scroll.bottomAnchor.constraint(equalTo: container.bottomAnchor),
                scroll.trailingAnchor.constraint(equalTo: dismissBtn.leadingAnchor, constant: -6),

                stack.leadingAnchor.constraint(equalTo: scroll.contentLayoutGuide.leadingAnchor),
                stack.trailingAnchor.constraint(equalTo: scroll.contentLayoutGuide.trailingAnchor),
                stack.topAnchor.constraint(equalTo: scroll.frameLayoutGuide.topAnchor),
                stack.bottomAnchor.constraint(equalTo: scroll.frameLayoutGuide.bottomAnchor),

                dismissBtn.trailingAnchor.constraint(equalTo: container.safeAreaLayoutGuide.trailingAnchor, constant: -8),
                dismissBtn.centerYAnchor.constraint(equalTo: container.centerYAnchor),
                dismissBtn.widthAnchor.constraint(equalToConstant: 36),
                dismissBtn.heightAnchor.constraint(equalToConstant: 34),
            ])

            return container
        }

        private func makeAccessoryButton(symbol: String, action: MarkdownToolbarAction, label: String) -> UIButton {
            var config = UIButton.Configuration.plain()
            config.image = UIImage(systemName: symbol, withConfiguration: UIImage.SymbolConfiguration(pointSize: 15, weight: .medium))
            config.baseForegroundColor = .label
            config.contentInsets = NSDirectionalEdgeInsets(top: 6, leading: 8, bottom: 6, trailing: 8)
            let button = UIButton(configuration: config)
            button.tag = action.rawValue
            button.accessibilityLabel = label
            button.addTarget(self, action: #selector(handleTap(_:)), for: .touchUpInside)
            return button
        }

        @objc private func handleTap(_ sender: UIButton) {
            guard let action = MarkdownToolbarAction(rawValue: sender.tag) else { return }
            parent.onAction(action)
        }

        func textViewDidChange(_ textView: UITextView) {
            parent.text = textView.text ?? ""
            parent.selectedRange = textView.selectedRange
        }

        func textViewDidChangeSelection(_ textView: UITextView) {
            parent.selectedRange = textView.selectedRange
        }
    }
}

#Preview("Review Editor") {
    let existing = DeviceBookReview(
        ratingHalves: 9,
        title: "宏大而克制的宇宙史诗",
        body: "## 读后感\n\n从红岸基地到**黑暗森林法则**，节奏层层递进。\n\n> 给岁月以文明，而不是给文明以岁月。",
        bodyFormat: .markdown,
        createdAt: 1_700_000_000_000,
        updatedAt: 1_700_000_000_000
    )
    return BookReviewEditorSheet(
        mode: .device(
            content: .device(bookID: UUID(), revisionID: "preview"),
            existing: existing
        ),
        onSaved: {}
    )
}
