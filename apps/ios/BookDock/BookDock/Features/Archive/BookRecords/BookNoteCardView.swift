import SwiftUI
import UIKit

struct BookNoteCardView: View {
    let mark: ArchiveMarkItem
    var showTimeMetadata: Bool = false
    var bodyLineLimit: Int? = nil
    var revisionID: String? = nil
    var isRemote: Bool = false
    var model: AppModel? = nil
    var server: BookDockServer? = nil
    var annotationCommands: AnnotationCommands? = nil
    var selecting: Bool = false
    var isSelected: Bool = false
    var canJump: Bool = false
    var canViewIdeaDetail: Bool = false
    var canEdit: Bool = false
    var canDelete: Bool = false
    var canShare: Bool = true
    var onToggleSelect: (() -> Void)? = nil
    var onJump: (() -> Void)? = nil
    var onJumpUnavailable: (() -> Void)? = nil
    var onOpenIdeaDetail: (() -> Void)? = nil
    var onEdit: (() -> Void)? = nil
    var onShare: (() -> Void)? = nil
    var onCopy: ((String) -> Void)? = nil
    var onStartMultiSelect: (() -> Void)? = nil
    var onDelete: (() -> Void)? = nil
    var onIdeaDetailEdit: (() -> Void)? = nil
    var onIdeaDetailShare: (() -> Void)? = nil
    var onIdeaDetailDelete: (() -> Void)? = nil

    private var highlightColor: Color {
        ReaderHighlightColor(rawValue: mark.color)?.color ?? .yellow
    }

    private var highlightStyle: ReaderHighlightStyle {
        ReaderHighlightStyle(rawValue: mark.style) ?? .highlight
    }

    private var bookmarkText: BookmarkText? {
        mark.type == .bookmark ? mark.bookmarkText : nil
    }

    private var copyablePayload: String? {
        if let bookmarkText { return bookmarkText.copyText }
        let note = mark.note?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let text = mark.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !note.isEmpty && !text.isEmpty {
            return "\(note)\n\n「\(text)」"
        }
        if !note.isEmpty { return note }
        if !text.isEmpty { return text }
        return nil
    }

    private var timeMetadataText: String? {
        guard showTimeMetadata else { return nil }
        var parts: [String] = []
        if let createdAt = mark.createdAt, createdAt > 0 {
            parts.append(Self.formatMarkDate(createdAt))
        }
        if let chapter = mark.chapter?.trimmingCharacters(in: .whitespacesAndNewlines), !chapter.isEmpty {
            parts.append(chapter)
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    var body: some View {
        let trimmedText = mark.text.trimmingCharacters(in: .whitespacesAndNewlines)
        let isSplitIdeaCard = !selecting && canViewIdeaDetail && mark.type == .note
        let cardSurface = Group {
            if isSplitIdeaCard {
                splitIdeaCardBody(trimmedText: trimmedText)
            } else {
                standardCardBody(trimmedText: trimmedText)
            }
        }
        .background(
            isSelected && selecting
                ? Color.accentColor.opacity(0.08)
                : Color(.secondarySystemGroupedBackground),
            in: RoundedRectangle(cornerRadius: 14, style: .continuous)
        )
        .overlay {
            if isSelected && selecting {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(Color.accentColor.opacity(0.35), lineWidth: 1)
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

        Group {
            if selecting {
                Button {
                    onToggleSelect?()
                } label: {
                    cardSurface
                }
                .buttonStyle(.plain)
            } else if isSplitIdeaCard {
                cardSurface
            } else {
                Button {
                    if canJump {
                        onJump?()
                    } else {
                        onJumpUnavailable?()
                    }
                } label: {
                    cardSurface
                }
                .buttonStyle(.plain)
            }
        }
        .contextMenu {
            if !selecting {
                if canJump, let onJump {
                    Button(action: onJump) {
                        Label(bookDockText("跳转原文"), systemImage: "book.pages")
                    }
                }

                if let payload = copyablePayload {
                    Button {
                        if let onCopy {
                            onCopy(payload)
                        } else {
                            UIPasteboard.general.string = payload
                        }
                    } label: {
                        Label(bookDockText("复制"), systemImage: "doc.on.doc")
                    }
                }

                if canShare, mark.type != .bookmark, copyablePayload != nil, let onShare {
                    Button(action: onShare) {
                        Label(bookDockText("分享"), systemImage: "square.and.arrow.up")
                    }
                }

                if canEdit, let onEdit {
                    Button(action: onEdit) {
                        Label(
                            mark.type == .bookmark ? bookDockText("重命名") : bookDockText("编辑"),
                            systemImage: "pencil"
                        )
                    }
                }

                if let onStartMultiSelect {
                    Button(action: onStartMultiSelect) {
                        Label(bookDockText("多选"), systemImage: "checkmark.circle")
                    }
                }

                if canDelete, let onDelete {
                    Divider()
                    Button(role: .destructive, action: onDelete) {
                        Label(bookDockText("删除"), systemImage: "trash")
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var leadingTypeBadge: some View {
        switch mark.type {
        case .note:
            Image(systemName: "lightbulb.fill")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(Color.orange)
                .frame(width: 22, height: 22)
                .background(Color.orange.opacity(0.13), in: Circle())
                .accessibilityLabel(bookDockText("想法"))

        case .highlight:
            let iconName: String = {
                switch highlightStyle {
                case .highlight: return "highlighter"
                case .underline: return "underline"
                case .squiggly: return "scribble"
                }
            }()
            Image(systemName: iconName)
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(highlightColor)
                .frame(width: 22, height: 22)
                .background(highlightColor.opacity(0.14), in: Circle())
                .accessibilityLabel(bookDockText("划线"))

        case .bookmark:
            Image(systemName: "bookmark.fill")
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(Color.blue)
                .frame(width: 22, height: 22)
                .background(Color.blue.opacity(0.13), in: Circle())
                .accessibilityLabel(bookDockText("书签"))
        }
    }

    @ViewBuilder
    private var bookmarkContent: some View {
        let bookmark = mark.bookmarkText
        VStack(alignment: .leading, spacing: 6) {
            let heading = (bookmark.title?.isEmpty == false ? bookmark.title : nil)
                ?? (bookmark.excerpt == nil ? (mark.chapter ?? mark.type.label) : nil)
            if let heading {
                Text(heading)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                    .lineSpacing(3.5)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
            }
            if let excerpt = bookmark.excerpt {
                let compactExcerpt = Self.collapseBlankLines(excerpt)
                if heading != nil {
                    excerptQuote(compactExcerpt)
                } else {
                    Text(compactExcerpt)
                        .font(.subheadline)
                        .foregroundStyle(.primary)
                        .lineSpacing(4.5)
                        .lineLimit(bodyLineLimit ?? 4)
                        .multilineTextAlignment(.leading)
                }
            }
        }
    }

    private func standardCardBody(trimmedText: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            if selecting {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isSelected ? Color.accentColor : Color.secondary.opacity(0.6))
                    .frame(width: 24, height: 24)
            } else {
                leadingTypeBadge
                    .padding(.top, 1)
            }

            VStack(alignment: .leading, spacing: 8) {
                switch mark.type {
                case .bookmark:
                    bookmarkContent

                case .note:
                    ideaContent(trimmedText: trimmedText)

                case .highlight:
                    highlightContent(trimmedText: trimmedText)
                }

                if let meta = timeMetadataText {
                    Text(meta)
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                        .lineLimit(1)
                        .padding(.top, 2)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 13)
    }

    private func splitIdeaCardBody(trimmedText: String) -> some View {
        let primaryLabel = HStack(alignment: .top, spacing: 10) {
            leadingTypeBadge
                .padding(.top, 1)

            VStack(alignment: .leading, spacing: 8) {
                if let note = mark.note?.trimmingCharacters(in: .whitespacesAndNewlines), !note.isEmpty {
                    Text(note)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineSpacing(4)
                        .lineLimit(bodyLineLimit)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                }

                if let imgs = mark.images, !imgs.isEmpty, let annotationCommands {
                    IdeaImageStripView(
                        images: imgs,
                        commands: annotationCommands,
                        server: server,
                        thumbnailSize: 56
                    )
                }

                if trimmedText.isEmpty, let meta = timeMetadataText {
                    Text(meta)
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                        .lineLimit(1)
                        .padding(.top, 2)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 14)
        .padding(.top, 13)
        .padding(.bottom, trimmedText.isEmpty ? 13 : 8)
        .contentShape(Rectangle())

        return VStack(alignment: .leading, spacing: 0) {
            if let onOpenIdeaDetail {
                Button(action: onOpenIdeaDetail) {
                    primaryLabel
                }
                .buttonStyle(.plain)
            } else {
                NavigationLink {
                    DiscussionDetailView(
                        target: (isRemote && server != nil)
                            ? .idea(id: mark.id, revisionID: revisionID)
                            : .localIdea(mark.asReaderMark),
                        model: model,
                        server: isRemote ? server : nil,
                        annotationCommands: annotationCommands,
                        canJumpToSource: canJump,
                        onJumpToSource: {
                            if canJump {
                                onJump?()
                            } else {
                                onJumpUnavailable?()
                            }
                        },
                        onEditIdea: onIdeaDetailEdit,
                        onShareIdea: onIdeaDetailShare,
                        onDeleteIdea: onIdeaDetailDelete
                    )
                } label: {
                    primaryLabel
                }
                .buttonStyle(.plain)
            }

            if !trimmedText.isEmpty {
                Button {
                    if canJump {
                        onJump?()
                    } else {
                        onJumpUnavailable?()
                    }
                } label: {
                    VStack(alignment: .leading, spacing: 8) {
                        excerptQuote(trimmedText)
                        if let meta = timeMetadataText {
                            Text(meta)
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                                .lineLimit(1)
                                .padding(.top, 2)
                        }
                    }
                    .padding(.leading, 46)
                    .padding(.trailing, 14)
                    .padding(.bottom, 13)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func ideaContent(trimmedText: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if let note = mark.note?.trimmingCharacters(in: .whitespacesAndNewlines), !note.isEmpty {
                Text(note)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                    .lineSpacing(4)
                    .lineLimit(bodyLineLimit)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if let imgs = mark.images, !imgs.isEmpty, let annotationCommands {
                IdeaImageStripView(
                    images: imgs,
                    commands: annotationCommands,
                    server: server,
                    thumbnailSize: 56
                )
            }

            if !trimmedText.isEmpty {
                excerptQuote(trimmedText)
            }
        }
    }

    @ViewBuilder
    private func highlightContent(trimmedText: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            let display = trimmedText.isEmpty ? (mark.chapter ?? mark.type.label) : trimmedText
            Text(display)
                .font(.subheadline)
                .foregroundStyle(.primary)
                .lineSpacing(4.5)
                .lineLimit(bodyLineLimit)
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)

            if let imgs = mark.images, !imgs.isEmpty, let annotationCommands {
                IdeaImageStripView(
                    images: imgs,
                    commands: annotationCommands,
                    server: server,
                    thumbnailSize: 56
                )
            }
        }
    }

    private func excerptQuote(_ text: String) -> some View {
        HStack(alignment: .top, spacing: 8) {
            RoundedRectangle(cornerRadius: 1, style: .continuous)
                .fill(Color.primary.opacity(0.14))
                .frame(width: 2)
            Text(Self.collapseBlankLines(text))
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineSpacing(3.5)
                .lineLimit(3)
                .multilineTextAlignment(.leading)
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
    }

    private static func collapseBlankLines(_ text: String) -> String {
        text
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: #"\n[ \t]*\n+"#, with: "\n", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func formatMarkDate(_ ms: Int) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
        let cal = Calendar.current
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        if cal.component(.year, from: date) == cal.component(.year, from: .now) {
            formatter.dateFormat = "M月d日 HH:mm"
        } else {
            formatter.dateFormat = "yyyy年M月d日 HH:mm"
        }
        return formatter.string(from: date)
    }
}

struct BookReviewCardView: View {
    let title: String?
    let bodyText: String?
    let format: ReviewBodyFormat
    let rating: Double?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(title.flatMap { $0.isEmpty ? nil : $0 } ?? bookDockText("书评"))
                    .font(.headline)
                Spacer()
                Text(bookDockText("书评"))
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2)
                    .background(Color(.systemGroupedBackground), in: Capsule())
            }
            if let rating {
                StarRatingView(rating: rating, starSize: 14)
            }
            if let bodyText, !bodyText.isEmpty {
                if format == .markdown,
                   let markdown = try? AttributedString(markdown: bodyText, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)) {
                    Text(markdown)
                        .font(.subheadline)
                        .lineSpacing(3)
                } else {
                    Text(bodyText)
                        .font(.subheadline)
                        .lineSpacing(3)
                }
            }
        }
        .foregroundStyle(.primary)
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}
