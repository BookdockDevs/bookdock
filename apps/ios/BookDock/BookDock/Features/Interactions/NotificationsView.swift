import SwiftUI

struct NotificationsView: View {
    @Bindable var model: AppModel
    private let previewEntries: [ReaderNotification]?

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

    init(model: AppModel, previewEntries: [ReaderNotification]? = nil) {
        self.model = model
        self.previewEntries = previewEntries
        if let previewEntries {
            _entries = State(initialValue: previewEntries)
            _loaded = State(initialValue: true)
        } else if let cached = model.server?.cachedNotifications {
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
        loaded || (previewEntries == nil && model.server?.cachedNotifications != nil)
    }

    private var resolvedEntries: [ReaderNotification] {
        if loaded || previewEntries != nil { return entries }
        return model.server?.cachedNotifications?.entries ?? entries
    }

    private var hasUnread: Bool {
        model.unreadNotificationCount > 0 || resolvedEntries.contains { $0.readAt == nil }
    }

    var body: some View {
        Group {
            if !resolvedLoaded && errorMessage == nil {
                DelayedLoadingView(active: true) {
                    List {
                        Section {
                            ForEach(0..<6, id: \.self) { _ in
                                VStack(alignment: .leading, spacing: 6) {
                                    HStack {
                                        Text("读者昵称 回复了你的想法")
                                            .font(.subheadline.weight(.medium))
                                        Spacer()
                                        Text("刚刚")
                                            .font(.caption2)
                                            .foregroundStyle(.tertiary)
                                    }
                                    Text("这里是一条互动通知的正文内容占位文案。")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(2)
                                }
                                .padding(.vertical, 4)
                            }
                        }
                    }
                    .listStyle(.insetGrouped)
                    .skeletonPlaceholder()
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if resolvedLoaded && resolvedEntries.isEmpty && errorMessage == nil {
                ContentUnavailableView(
                    bookDockText("暂无消息通知"),
                    systemImage: "bell.slash"
                )
            } else {
                List {
                    if !resolvedEntries.isEmpty {
                        Section {
                            ForEach(resolvedEntries) { entry in
                                Button {
                                    openNotification(entry)
                                } label: {
                                    notificationRow(entry)
                                }
                                .buttonStyle(.plain)
                                .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                                    Button(bookDockText("删除"), role: .destructive) {
                                        deleteEntry(entry)
                                    }
                                    Button(entry.readAt == nil ? bookDockText("标为已读") : bookDockText("标为未读")) {
                                        toggleRead(entry)
                                    }
                                    .tint(.secondary)
                                }
                            }

                            if hasMore {
                                Button {
                                    Task { await loadNextPage() }
                                } label: {
                                    HStack {
                                        Spacer()
                                        if loadingMore {
                                            ProgressView()
                                        } else {
                                            Text(bookDockText("加载更多"))
                                        }
                                        Spacer()
                                    }
                                }
                                .disabled(loadingMore)
                            }
                        }
                    }

                    if let errorMessage {
                        Section {
                            Text(errorMessage)
                                .font(.footnote)
                                .foregroundStyle(.red)
                            Button(bookDockText("重试")) { Task { await reload(force: true) } }
                                .disabled(loading)
                        }
                    }
                }
                .listStyle(.insetGrouped)
            }
        }
        .navigationTitle(bookDockText("消息通知"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(bookDockText("全部已读")) {
                    markAllRead()
                }
                .disabled(!hasUnread || mutating)
            }
        }
        .navigationDestination(item: $resolvedDestination) { dest in
            DiscussionDetailView(
                target: dest.domain == "idea"
                    ? .idea(id: dest.targetID, revisionID: nil)
                    : .review(id: dest.targetID),
                server: model.server,
                focusCommentID: dest.focusCommentID,
                initialTab: dest.initialTab
            )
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
            await reload(force: true)
        }
    }

    private func notificationRow(_ entry: ReaderNotification) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Circle()
                .fill(entry.readAt == nil ? Color.blue : Color.clear)
                .frame(width: 8, height: 8)
                .padding(.top, 6)

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 4) {
                    Text(entry.actor.name)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Text(actionCopy(for: entry))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .lineLimit(2)

                if !entry.preview.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Text(entry.preview)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }

                Text(formatTimestamp(entry.createdAt))
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
            }

            Spacer()
        }
        .padding(.vertical, 3)
        .contentShape(Rectangle())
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

    private func formatTimestamp(_ ms: Int) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
        var components = Locale.Components(locale: .current)
        components.hourCycle = .zeroToTwentyThree
        return date.formatted(
            Date.FormatStyle(locale: Locale(components: components))
                .month().day().hour(.twoDigits(amPM: .omitted)).minute()
        )
    }

    private func reload(force: Bool = false) async {
        guard let server = model.server else { return }
        let id = UUID()
        reloadID = id
        loading = true
        defer { if reloadID == id { loading = false } }
        do {
            let result = try await server.notificationInbox(force: force)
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
        }
    }

    private func loadNextPage() async {
        guard let server = model.server, hasMore, !loading, !loadingMore else { return }
        let id = reloadID
        loadingMore = true
        defer { loadingMore = false }
        do {
            let result = try await server.notifications(page: page + 1, unreadOnly: false)
            guard reloadID == id, model.server === server, !Task.isCancelled else { return }
            entries.append(contentsOf: result.entries)
            page = result.page
            hasMore = result.hasMore
        } catch {
            guard reloadID == id, model.server === server, !Task.isCancelled else { return }
            errorMessage = BookDockServer.userFacingMessage(for: error)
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
            entries[idx] = ReaderNotification(
                id: old.id, domain: old.domain, event: old.event,
                targetId: old.targetId, commentId: old.commentId,
                actor: old.actor, preview: old.preview,
                createdAt: old.createdAt, readAt: targetRead ? AutomaticReadingTimer.now : nil
            )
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
        entries = entries.map { old in
            old.readAt != nil ? old : ReaderNotification(
                id: old.id, domain: old.domain, event: old.event,
                targetId: old.targetId, commentId: old.commentId,
                actor: old.actor, preview: old.preview,
                createdAt: old.createdAt, readAt: now
            )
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
    let entries = [
        ReaderNotification(
            id: "n1",
            domain: "review",
            event: "reply",
            targetId: "r1",
            commentId: "c2",
            actor: InteractionAuthor(id: "u2", name: "周作人", avatarKey: nil),
            preview: "面壁者与破壁人的心理博弈写得太精彩了。",
            createdAt: 1_700_002_000_000,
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
            createdAt: 1_700_001_000_000,
            readAt: 1_700_001_500_000
        ),
    ]
    return NavigationStack {
        NotificationsView(model: .preview(), previewEntries: entries)
    }
}
#endif
