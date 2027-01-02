import SwiftUI

struct NotificationsView: View {
    @Bindable var model: AppModel
    private let previewEntries: [ReaderNotification]?

    @State private var unreadOnly = false
    @State private var entries: [ReaderNotification] = []
    @State private var page = 1
    @State private var hasMore = false
    @State private var loading = false
    @State private var loaded = false
    @State private var reloadID = UUID()
    @State private var loadingMore = false
    @State private var mutating = false
    @State private var errorMessage: String?
    @State private var unavailableAlert = false
    @State private var resolvedDestination: NotificationDestination?
    @State private var selectedAuthor: InteractionAuthor?

    init(model: AppModel, previewEntries: [ReaderNotification]? = nil) {
        self.model = model
        self.previewEntries = previewEntries
        if let previewEntries {
            _entries = State(initialValue: previewEntries)
            _loaded = State(initialValue: true)
        } else if let cached = model.server?.cachedNotifications(unreadOnly: false) {
            _entries = State(initialValue: cached.entries)
            _page = State(initialValue: cached.page)
            _hasMore = State(initialValue: cached.hasMore)
            _loaded = State(initialValue: true)
        }
    }

    private struct NotificationDestination: Identifiable, Hashable {
        let id: String
        let domain: String
        let targetID: String
        let focusCommentID: String?
        let initialTab: DiscussionDetailView.Tab
    }

    private var resolvedLoaded: Bool {
        if loaded || previewEntries != nil { return true }
        if model.server?.cachedNotifications(unreadOnly: unreadOnly) != nil { return true }
        if unreadOnly, let allCached = model.server?.cachedNotifications(unreadOnly: false), !allCached.hasMore {
            return true
        }
        return false
    }

    private var resolvedEntries: [ReaderNotification] {
        if let previewEntries {
            return unreadOnly ? previewEntries.filter { $0.readAt == nil } : previewEntries
        }
        if loaded { return entries }
        if let cached = model.server?.cachedNotifications(unreadOnly: unreadOnly) {
            return cached.entries
        }
        if unreadOnly, let allCached = model.server?.cachedNotifications(unreadOnly: false) {
            return allCached.entries.filter { $0.readAt == nil }
        }
        return entries
    }

    private var hasUnread: Bool {
        model.unreadNotificationCount > 0 || resolvedEntries.contains { $0.readAt == nil }
    }

    var body: some View {
        List {
            if !resolvedEntries.isEmpty {
                Section {
                    ForEach(resolvedEntries) { entry in
                        notificationRow(entry)
                            .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                                Button(bookDockText("删除"), role: .destructive) {
                                    deleteEntry(entry)
                                }
                                Button(entry.readAt == nil ? bookDockText("标为已读") : bookDockText("标为未读")) {
                                    toggleRead(entry)
                                }
                                .tint(.secondary)
                            }
                            .onAppear {
                                if previewEntries == nil,
                                   entry.id == resolvedEntries.last?.id,
                                   hasMore,
                                   !loadingMore {
                                    Task { await loadNextPage() }
                                }
                            }
                    }

                    if loadingMore {
                        HStack {
                            Spacer()
                            ProgressView()
                            Spacer()
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .overlay {
            if !resolvedLoaded && errorMessage == nil {
                DelayedLoadingView(active: true) {
                    ProgressView()
                }
            } else if resolvedEntries.isEmpty, let errorMessage {
                ContentUnavailableView {
                    Label(bookDockText("加载失败"), systemImage: "exclamationmark.triangle")
                } description: {
                    Text(errorMessage)
                } actions: {
                    Button(bookDockText("重试")) { Task { await reload(force: true) } }
                        .disabled(loading)
                }
            } else if resolvedLoaded && resolvedEntries.isEmpty && errorMessage == nil {
                ContentUnavailableView(
                    unreadOnly ? bookDockText("暂无未读通知") : bookDockText("暂无通知"),
                    systemImage: unreadOnly ? "tray" : "bell.slash"
                )
            }
        }
        .navigationTitle(unreadOnly ? bookDockText("未读通知") : bookDockText("通知"))
        .navigationBarTitleDisplayMode(.inline)
        .tint(.primary)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if hasUnread {
                    Button {
                        markAllRead()
                    } label: {
                        Image(systemName: "checkmark.circle")
                    }
                    .tint(.primary)
                    .disabled(mutating)
                    .accessibilityLabel(bookDockText("全部已读"))
                }

                Button {
                    toggleUnreadFilter()
                } label: {
                    Image(systemName: unreadOnly ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle")
                }
                .tint(.primary)
                .accessibilityLabel(unreadOnly ? bookDockText("显示全部通知") : bookDockText("仅看未读通知"))
            }
        }
        .navigationDestination(item: $resolvedDestination) { dest in
            DiscussionDetailView(
                target: dest.domain == "idea"
                    ? .idea(id: dest.targetID, revisionID: nil)
                    : .review(id: dest.targetID),
                model: model,
                server: model.server,
                showBookSourceRow: true,
                focusCommentID: dest.focusCommentID,
                initialTab: dest.initialTab
            )
        }
        .navigationDestination(item: $selectedAuthor) { author in
            AnyView(ProfileView(model: model, server: model.server, userID: author.id, initialAuthor: author))
        }
        .alert(bookDockText("无法打开"), isPresented: $unavailableAlert) {
            Button(bookDockText("好"), role: .cancel) {}
        } message: {
            Text(bookDockText("该内容已删除或暂时无法查看"))
        }
        .task {
            guard previewEntries == nil else { return }
            await reload()
        }
        .refreshable {
            guard previewEntries == nil else { return }
            await reload(force: true, userInitiated: true)
        }
    }

    private func toggleUnreadFilter() {
        let next = !unreadOnly
        unreadOnly = next
        guard previewEntries == nil else { return }
        if let cached = model.server?.cachedNotifications(unreadOnly: next) {
            entries = cached.entries
            page = cached.page
            hasMore = cached.hasMore
            loaded = true
        } else if next, let allCached = model.server?.cachedNotifications(unreadOnly: false) {
            entries = allCached.entries.filter { $0.readAt == nil }
            page = 1
            hasMore = allCached.hasMore
            loaded = true
        }
        Task { await reload(force: false) }
    }

    private func notificationRow(_ entry: ReaderNotification) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Button {
                selectedAuthor = entry.actor
            } label: {
                ZStack(alignment: .topTrailing) {
                    UserAvatarView(
                        avatarKey: entry.actor.avatarKey,
                        name: entry.actor.name,
                        server: model.server,
                        size: 36
                    )
                    if entry.readAt == nil {
                        Circle()
                            .fill(Color.red)
                            .frame(width: 9, height: 9)
                            .overlay(
                                Circle()
                                    .stroke(Color(.secondarySystemGroupedBackground), lineWidth: 1.5)
                            )
                            .offset(x: 2, y: -1)
                    }
                }
            }
            .buttonStyle(.plain)

            Button {
                openNotification(entry)
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(alignment: .firstTextBaseline, spacing: 4) {
                        Text(entry.actor.name)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                        Text(actionCopy(for: entry))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Spacer(minLength: 4)
                        Text(RelativeTimeFormatting.relativeString(fromMs: entry.createdAt))
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }
                    .lineLimit(2)

                    if !entry.preview.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text(entry.preview)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                            .multilineTextAlignment(.leading)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .padding(.vertical, 3)
    }

    private func actionCopy(for entry: ReaderNotification) -> String {
        let isIdea = entry.domain == "idea"
        if entry.event == "like" && entry.commentId != nil {
            return isIdea ? bookDockText("赞了你的想法评论") : bookDockText("赞了你的书评评论")
        }
        if entry.event == "reply" {
            return isIdea ? bookDockText("回复了你的想法") : bookDockText("回复了你的书评")
        }
        if entry.event == "like" {
            return isIdea ? bookDockText("赞了你的想法") : bookDockText("赞了你的书评")
        }
        return isIdea ? bookDockText("评论了你的想法") : bookDockText("评论了你的书评")
    }

    private func reload(force: Bool = false, userInitiated: Bool = false) async {
        guard let server = model.server else { return }
        let id = UUID()
        let filterUnread = unreadOnly
        reloadID = id
        loading = true
        defer { if reloadID == id { loading = false } }
        do {
            let result = try await server.notificationInbox(unreadOnly: filterUnread, force: force)
            guard reloadID == id, model.server === server, !Task.isCancelled else { return }
            entries = result.entries
            page = result.page
            hasMore = result.hasMore
            loaded = true
            errorMessage = nil
            await model.refreshUnreadNotifications()
        } catch {
            guard reloadID == id, model.server === server, !Task.isCancelled, !(error is CancellationError) else { return }
            if (error as? ServerError)?.deniesAccess == true {
                entries = []
                loaded = false
                hasMore = false
            }
            errorMessage = BookDockServer.userFacingMessage(for: error)
            if userInitiated, !resolvedEntries.isEmpty {
                model.showError(error)
            }
        }
    }

    private func loadNextPage() async {
        guard let server = model.server, hasMore, !loading, !loadingMore else { return }
        let id = reloadID
        let filterUnread = unreadOnly
        loadingMore = true
        defer { loadingMore = false }
        do {
            let result = try await server.notifications(page: page + 1, unreadOnly: filterUnread)
            guard reloadID == id, model.server === server, !Task.isCancelled else { return }
            let existingIDs = Set(entries.map(\.id))
            let fresh = result.entries.filter { !existingIDs.contains($0.id) }
            entries.append(contentsOf: fresh)
            page = result.page
            hasMore = result.hasMore
        } catch {
            guard reloadID == id, model.server === server, !Task.isCancelled else { return }
            model.showError(error)
        }
    }

    private func openNotification(_ entry: ReaderNotification) {
        guard let server = model.server, !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                let target = try await server.notificationTarget(entry.id)
                guard model.server === server else { return }
                if entry.readAt == nil {
                    let readNow = AutomaticReadingTimer.now
                    if let idx = entries.firstIndex(where: { $0.id == entry.id }) {
                        let old = entries[idx]
                        entries[idx] = ReaderNotification(
                            id: old.id, domain: old.domain, event: old.event,
                            targetId: old.targetId, commentId: old.commentId,
                            actor: old.actor, preview: old.preview,
                            createdAt: old.createdAt, readAt: readNow
                        )
                    }
                    Task {
                        if (try? await server.setNotificationRead(entry.id, read: true)) != nil {
                            await model.refreshUnreadNotifications()
                        }
                    }
                }
                guard target.available else {
                    unavailableAlert = true
                    return
                }
                let resolved = target.notification ?? entry
                let tab: DiscussionDetailView.Tab = (resolved.event == "like" && resolved.commentId == nil) ? .likes : .comments
                resolvedDestination = NotificationDestination(
                    id: resolved.id,
                    domain: resolved.domain,
                    targetID: resolved.targetId,
                    focusCommentID: resolved.commentId,
                    initialTab: tab
                )
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func toggleRead(_ entry: ReaderNotification) {
        guard let server = model.server, !mutating else { return }
        let targetRead = entry.readAt == nil
        let previousEntries = entries
        if let idx = entries.firstIndex(where: { $0.id == entry.id }) {
            let old = entries[idx]
            if unreadOnly && targetRead {
                entries.remove(at: idx)
            } else {
                entries[idx] = ReaderNotification(
                    id: old.id, domain: old.domain, event: old.event,
                    targetId: old.targetId, commentId: old.commentId,
                    actor: old.actor, preview: old.preview,
                    createdAt: old.createdAt, readAt: targetRead ? AutomaticReadingTimer.now : nil
                )
            }
        }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.setNotificationRead(entry.id, read: targetRead)
                guard model.server === server else { return }
                await model.refreshUnreadNotifications()
                await reload(force: true)
            } catch {
                entries = previousEntries
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func deleteEntry(_ entry: ReaderNotification) {
        guard let server = model.server, !mutating else { return }
        let previousEntries = entries
        entries.removeAll { $0.id == entry.id }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.deleteNotification(entry.id)
                guard model.server === server else { return }
                await model.refreshUnreadNotifications()
                await reload(force: true)
            } catch {
                entries = previousEntries
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func markAllRead() {
        guard let server = model.server, !mutating else { return }
        let previousEntries = entries
        let now = AutomaticReadingTimer.now
        if unreadOnly {
            entries = []
        } else {
            entries = entries.map { old in
                old.readAt != nil ? old : ReaderNotification(
                    id: old.id, domain: old.domain, event: old.event,
                    targetId: old.targetId, commentId: old.commentId,
                    actor: old.actor, preview: old.preview,
                    createdAt: old.createdAt, readAt: now
                )
            }
        }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.markAllNotificationsRead()
                guard model.server === server else { return }
                await model.refreshUnreadNotifications()
                await reload(force: true)
            } catch {
                entries = previousEntries
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }
}

#if DEBUG
#Preview("Notifications") {
    let now = Int(Date().timeIntervalSince1970 * 1000)
    let entries = [
        ReaderNotification(
            id: "n1",
            domain: "review",
            event: "reply",
            targetId: "r1",
            commentId: "c2",
            actor: InteractionAuthor(id: "u2", name: "周作人", avatarKey: nil),
            preview: "面壁者与破壁人的心理博弈写得太精彩了。",
            createdAt: now - 15 * 60 * 1000,
            readAt: nil
        ),
        ReaderNotification(
            id: "n2",
            domain: "idea",
            event: "like",
            targetId: "i1",
            commentId: nil,
            actor: InteractionAuthor(id: "u3", name: "鲁迅", avatarKey: nil),
            preview: "给岁月以文明，而不是给文明以岁月。",
            createdAt: now - 5 * 3600 * 1000,
            readAt: now - 4 * 3600 * 1000
        ),
    ]
    return NavigationStack {
        NotificationsView(model: .preview(), previewEntries: entries)
    }
}
#endif
