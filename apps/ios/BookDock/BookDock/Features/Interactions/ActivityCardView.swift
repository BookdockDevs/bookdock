import SwiftUI

enum ActivityCardScope: Equatable {
    case personal
    case library(filter: LibraryActivityFilter)

    var isLibrary: Bool {
        if case .library = self { return true }
        return false
    }
}

struct ActivityCardView: View {
    let item: ActivityItem
    let scope: ActivityCardScope
    let model: AppModel?
    let server: BookDockServer?
    var onOpenCatalogWork: ((String, String?, String) -> Void)? = nil
    var previewGroupChildren: [ActivityItem]? = nil

    private var isCompactEvent: Bool {
        switch item.payload {
        case .catalog, .catalogGroup, .management, .managementGroup:
            return true
        case .idea, .review, .other:
            return false
        }
    }

    private var eventLabel: String {
        switch item.payload {
        case .idea:
            return bookDockText(scope.isLibrary ? "发布了想法" : "想法")
        case .review:
            return bookDockText(scope.isLibrary ? "发布了书评" : "书评")
        case .catalog, .catalogGroup:
            switch item.eventType {
            case "work.added": return bookDockText("上传了新作品")
            case "version.added": return bookDockText("上传了新版本")
            case "revision.published": return bookDockText("更新了作品内容")
            default: return bookDockText("更新了书目")
            }
        case .management, .managementGroup:
            switch item.eventType {
            case "work.trashed": return bookDockText("移入了回收站")
            case "work.restored": return bookDockText("恢复了作品")
            case "work.deleted": return bookDockText("永久删除了作品")
            case "version.deleted": return bookDockText("删除了版本")
            case "idea.deleted": return bookDockText("删除了想法")
            case "review.deleted": return bookDockText("删除了书评")
            case "comment.deleted": return bookDockText("删除了评论")
            case "reply.deleted": return bookDockText("删除了回复")
            default: return bookDockText("管理操作")
            }
        case .other:
            return ""
        }
    }

    var body: some View {
        switch item.payload {
        case .other:
            EmptyView()
        default:
            VStack(alignment: .leading, spacing: isCompactEvent ? 8 : 10) {
                headerRow
                contentSection
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(isCompactEvent ? 12 : 14)
            .background(
                Color(.secondarySystemGroupedBackground),
                in: RoundedRectangle(cornerRadius: isCompactEvent ? 12 : 14, style: .continuous)
            )
        }
    }

    private var headerRow: some View {
        HStack(spacing: 6) {
            if scope.isLibrary {
                if item.actor.hasNavigableProfile, let actorID = item.actor.id {
                    NavigationLink {
                        AnyView(ProfileView(
                            model: model,
                            server: server,
                            userID: actorID,
                            initialAuthor: InteractionAuthor(
                                id: actorID,
                                name: item.actor.name,
                                avatarKey: item.actor.avatarKey
                            )
                        ))
                    } label: {
                        HStack(spacing: 6) {
                            UserAvatarView(
                                avatarKey: item.actor.avatarKey,
                                name: item.actor.name,
                                server: server,
                                size: 22
                            )
                            Text(item.actor.name)
                                .font(.footnote.weight(.medium))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                        }
                    }
                    .buttonStyle(.plain)
                } else {
                    Text(item.actor.name)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                Text(eventLabel)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            } else {
                Text(eventLabel)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                if item.visibility == "private" {
                    Image(systemName: "lock.fill")
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                        .accessibilityLabel(bookDockText("仅自己可见"))
                }
            }

            Spacer(minLength: 4)

            Text(RelativeTimeFormatting.relativeString(fromMs: item.occurredAt))
                .font(.caption2)
                .foregroundStyle(.tertiary)
                .lineLimit(1)
        }
    }

    @ViewBuilder
    private var contentSection: some View {
        switch item.payload {
        case let .idea(target, content):
            NavigationLink {
                AnyView(DiscussionDetailView(
                    target: .idea(id: target.ideaId, revisionID: target.revisionId),
                    model: model,
                    server: server,
                    bookContext: DiscussionBookContext(
                        bookVersionID: target.bookVersionId,
                        workTitle: content.workTitle,
                        sharedLibraryID: item.libraryId
                    ),
                    showBookSourceRow: true
                ))
            } label: {
                VStack(alignment: .leading, spacing: 6) {
                    if !content.excerpt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text(content.excerpt)
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                            .lineLimit(4)
                            .multilineTextAlignment(.leading)
                    }

                    HStack(spacing: 4) {
                        Text(content.workTitle.isEmpty ? bookDockText("来源不可用") : content.workTitle)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        if let chapter = content.chapter, !chapter.isEmpty {
                            Text("· \(chapter)")
                                .font(.caption)
                                .foregroundStyle(.tertiary)
                                .lineLimit(1)
                        }
                    }

                    if !scope.isLibrary, let libraryName = content.libraryName, !libraryName.isEmpty {
                        Text(libraryName)
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                            .lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

        case let .review(target, content):
            NavigationLink {
                AnyView(DiscussionDetailView(
                    target: .review(id: target.reviewId),
                    model: model,
                    server: server,
                    bookContext: DiscussionBookContext(
                        bookVersionID: target.bookVersionId,
                        workTitle: content.workTitle,
                        sharedLibraryID: item.libraryId,
                        sharedLibraryBookID: target.libraryBookId
                    ),
                    showBookSourceRow: true
                ))
            } label: {
                VStack(alignment: .leading, spacing: 6) {
                    if content.rating != nil || (content.title?.isEmpty == false) {
                        HStack(spacing: 8) {
                            if let rating = content.rating {
                                StarRatingView(rating: rating, starSize: 13)
                            }
                            if let title = content.title, !title.isEmpty {
                                Text(title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                            }
                        }
                    }

                    if !content.excerpt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text(content.excerpt)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(4)
                            .multilineTextAlignment(.leading)
                    }

                    HStack(spacing: 6) {
                        Text(content.workTitle.isEmpty ? bookDockText("来源不可用") : content.workTitle)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        if !scope.isLibrary, let libraryName = content.libraryName, !libraryName.isEmpty {
                            Text("· \(libraryName)")
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                                .lineLimit(1)
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

        case let .catalog(target, content):
            if let onOpenCatalogWork {
                Button {
                    onOpenCatalogWork(target.workId, content.bookVersionId, content.workTitle)
                } label: {
                    HStack(spacing: 6) {
                        catalogLabel(workTitle: content.workTitle, objectLabel: content.objectLabel)
                        Spacer(minLength: 4)
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            } else {
                catalogLabel(workTitle: content.workTitle, objectLabel: content.objectLabel)
            }

        case let .catalogGroup(count, preview):
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    countBadge(count)
                    if let first = preview.first {
                        Text(bookDockText("\(first.workTitle) 等"))
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                    }
                }
                if case let .library(filter) = scope, let libraryID = item.libraryId {
                    ActivityGroupSection(
                        libraryID: libraryID,
                        filter: filter,
                        groupEventID: item.eventId,
                        count: count,
                        server: server,
                        onOpenCatalogWork: onOpenCatalogWork,
                        previewChildren: previewGroupChildren
                    )
                }
            }

        case let .management(_, content):
            if let summary = Self.combinedLabel(workTitle: content.workTitle, objectLabel: content.objectLabel) {
                Text(summary)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }

        case let .managementGroup(count, preview):
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    countBadge(count)
                    if let first = preview.first,
                       let summary = Self.combinedLabel(workTitle: first.workTitle, objectLabel: first.objectLabel) {
                        Text(summary)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                if case let .library(filter) = scope, let libraryID = item.libraryId {
                    ActivityGroupSection(
                        libraryID: libraryID,
                        filter: filter,
                        groupEventID: item.eventId,
                        count: count,
                        server: server,
                        onOpenCatalogWork: onOpenCatalogWork,
                        previewChildren: previewGroupChildren
                    )
                }
            }

        case .other:
            EmptyView()
        }
    }

    private func catalogLabel(workTitle: String, objectLabel: String?) -> some View {
        HStack(spacing: 4) {
            Text(workTitle)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)
            if let objectLabel, !objectLabel.isEmpty {
                Text("· \(objectLabel)")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
    }

    private func countBadge(_ count: Int) -> some View {
        Text(bookDockText("\(count) 项"))
            .font(.caption2.weight(.semibold).monospacedDigit())
            .foregroundStyle(.secondary)
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
    }

    static func combinedLabel(workTitle: String?, objectLabel: String?) -> String? {
        let title = workTitle?.trimmingCharacters(in: .whitespacesAndNewlines)
        let label = objectLabel?.trimmingCharacters(in: .whitespacesAndNewlines)
        switch (title?.isEmpty == false ? title : nil, label?.isEmpty == false ? label : nil) {
        case let (t?, l?) where t != l:
            return "\(t) · \(l)"
        case let (t?, _):
            return t
        case let (nil, l?):
            return l
        default:
            return nil
        }
    }
}

private struct ActivityGroupSection: View {
    let libraryID: String
    let filter: LibraryActivityFilter
    let groupEventID: String
    let count: Int
    let server: BookDockServer?
    let onOpenCatalogWork: ((String, String?, String) -> Void)?
    let previewChildren: [ActivityItem]?

    @State private var expanded = false
    @State private var children: [ActivityItem] = []
    @State private var nextCursor: String?
    @State private var loading = false
    @State private var loadingMore = false
    @State private var loaded = false
    @State private var errorMessage: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Divider()

            Button {
                withAnimation(.easeInOut(duration: 0.18)) {
                    expanded.toggle()
                }
                if expanded && !loaded && !loading {
                    Task { await loadChildren() }
                }
            } label: {
                HStack(spacing: 4) {
                    Text(expanded ? bookDockText("收起") : bookDockText("展开本次操作（\(count) 项）"))
                        .font(.caption.weight(.medium))
                    Image(systemName: expanded ? "chevron.up" : "chevron.down")
                        .font(.caption2.weight(.semibold))
                }
                .foregroundStyle(.secondary)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if expanded {
                if loading && children.isEmpty {
                    ProgressView()
                        .controlSize(.small)
                        .accessibilityLabel(bookDockText("正在加载"))
                        .padding(.vertical, 4)
                } else if let errorMessage, children.isEmpty {
                    HStack(spacing: 8) {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Button(bookDockText("重试")) {
                            Task { await loadChildren() }
                        }
                        .font(.caption.weight(.medium))
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                    }
                    .padding(.vertical, 4)
                } else {
                    VStack(alignment: .leading, spacing: 6) {
                        ForEach(children) { child in
                            childRow(child)
                        }

                        if nextCursor != nil {
                            Button {
                                Task { await loadMoreChildren() }
                            } label: {
                                if loadingMore {
                                    ProgressView()
                                        .controlSize(.small)
                                } else {
                                    Text(bookDockText("加载更多"))
                                        .font(.caption.weight(.medium))
                                }
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.small)
                            .disabled(loadingMore)
                            .padding(.top, 2)
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func childRow(_ child: ActivityItem) -> some View {
        switch child.payload {
        case let .catalog(target, content):
            if let onOpenCatalogWork {
                Button {
                    onOpenCatalogWork(target.workId, content.bookVersionId, content.workTitle)
                } label: {
                    HStack(spacing: 6) {
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 4) {
                                Text(content.workTitle)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                if let label = content.objectLabel, !label.isEmpty {
                                    Text("· \(label)")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                            }
                            Text(formattedDateTime(child.occurredAt))
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                        }
                        Spacer(minLength: 4)
                        Image(systemName: "chevron.right")
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color(.tertiarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                }
                .buttonStyle(.plain)
            } else {
                Text(content.workTitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

        case let .management(_, content):
            HStack(spacing: 6) {
                if let summary = ActivityCardView.combinedLabel(workTitle: content.workTitle, objectLabel: content.objectLabel) {
                    Text(summary)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
                Spacer(minLength: 4)
                Text(formattedDateTime(child.occurredAt))
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                    .lineLimit(1)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(.tertiarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 8, style: .continuous))

        default:
            EmptyView()
        }
    }

    private func formattedDateTime(_ ms: Int) -> String {
        Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
            .formatted(date: .abbreviated, time: .shortened)
    }

    private func loadChildren() async {
        if let previewChildren {
            children = previewChildren
            loaded = true
            return
        }
        guard let server else { return }
        loading = true
        errorMessage = nil
        defer { loading = false }
        do {
            let page = try await server.libraryActivity(
                libraryID: libraryID,
                type: filter,
                groupEventID: groupEventID
            )
            guard !Task.isCancelled else { return }
            children = page.items
            nextCursor = page.nextCursor
            loaded = true
        } catch {
            guard !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func loadMoreChildren() async {
        guard let server, let cursor = nextCursor, !loadingMore else { return }
        loadingMore = true
        defer { loadingMore = false }
        do {
            let page = try await server.libraryActivity(
                libraryID: libraryID,
                type: filter,
                cursor: cursor,
                groupEventID: groupEventID
            )
            guard !Task.isCancelled else { return }
            let existingIDs = Set(children.map(\.id))
            let fresh = page.items.filter { !existingIDs.contains($0.id) }
            children.append(contentsOf: fresh)
            nextCursor = page.nextCursor
        } catch {
            guard !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}
