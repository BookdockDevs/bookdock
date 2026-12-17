import SwiftUI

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
    @State private var saving = false
    @State private var errorMessage: String?
    @FocusState private var bodyFocused: Bool

    init(mode: Mode, onSaved: @escaping () async -> Void) {
        self.mode = mode
        self.onSaved = onSaved
        switch mode {
        case let .device(_, existing):
            _rating = State(initialValue: existing?.rating)
            _title = State(initialValue: existing?.title ?? "")
            _bodyText = State(initialValue: existing?.body ?? "")
            _bodyFormat = State(initialValue: existing?.bodyFormat ?? .plain)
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

    private var canSubmit: Bool {
        let trimmedTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedBody = bodyText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmedTitle.utf16.count <= 200, bodyText.utf16.count <= 100_000 else { return false }
        return rating != nil || !trimmedBody.isEmpty
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    Text(bookDockText("评分"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    StarRatingView(rating: rating, starSize: 24, interactive: $rating)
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
                .padding(.vertical, 12)

                Divider()

                if case let .server(_, composer, _, _) = mode, composer.anchor == "source" {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(bookDockText("可见性"))
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                            Spacer()
                            Picker(bookDockText("可见性"), selection: $visibility) {
                                Text(bookDockText("私密")).tag(ReaderVisibility.private)
                                if composer.canPublishShared {
                                    Text(bookDockText("共享")).tag(ReaderVisibility.shared)
                                }
                            }
                            .labelsHidden()
                        }
                        if !composer.canPublishShared {
                            Text(bookDockText("当前来源暂不支持公开共享"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)

                    Divider()
                }

                if let errorMessage {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)

                    Divider()
                }

                TextField(bookDockText("标题（可选）"), text: $title)
                    .font(.headline)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)

                Divider()

                ZStack(alignment: .topLeading) {
                    if bodyText.isEmpty {
                        Text(bookDockText("写下你的书评..."))
                            .font(.body)
                            .foregroundStyle(.tertiary)
                            .padding(.horizontal, 20)
                            .padding(.vertical, 16)
                            .allowsHitTesting(false)
                    }

                    TextEditor(text: $bodyText)
                        .font(.body)
                        .scrollContentBackground(.hidden)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .focused($bodyFocused)
                }
            }
            .background(Color(.systemBackground))
            .navigationTitle(isEditing ? bookDockText("编辑书评") : bookDockText("写书评"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { save() }
                        .fontWeight(.semibold)
                        .tint(.blue)
                        .disabled(!canSubmit || saving)
                }
                ToolbarItemGroup(placement: .keyboard) {
                    if bodyFocused {
                        Spacer()
                        Button {
                            bodyFocused = false
                        } label: {
                            Image(systemName: "keyboard.chevron.compact.down")
                        }
                        .accessibilityLabel(bookDockText("收起键盘"))
                    }
                }
            }
        }
        .tint(.primary)
        .interactiveDismissDisabled(saving)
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
                    let effectiveVisibility: ReaderVisibility =
                        (composer.anchor == "source" && composer.canPublishShared) ? visibility : .private
                    let draft = ReviewDraft(
                        rating: rating,
                        title: trimmedTitle.isEmpty ? nil : trimmedTitle,
                        body: trimmedBody.isEmpty ? nil : bodyText,
                        bodyFormat: bodyFormat,
                        visibility: effectiveVisibility
                    )
                    if let existing {
                        _ = try await server.editReview(existing.id, draft: draft, original: existing)
                    } else {
                        _ = try await server.createReview(draft, bookVersionID: bookVersionID)
                    }
                }
                await onSaved()
                dismiss()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

#Preview("Review Editor") {
    let existing = DeviceBookReview(
        ratingHalves: 9,
        title: "宏大而克制的宇宙史诗",
        body: "从红岸基地到黑暗森林法则，节奏层层递进。",
        bodyFormat: .plain,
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
