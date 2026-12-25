import SwiftUI

struct LibraryActivityView: View {
    @Bindable var model: AppModel
    let library: ServerLibrary
    private let previewPage: ActivityPage?
    private let previewError: String?

    @State private var filter: LibraryActivityFilter = .all
    @State private var items: [ActivityItem] = []
    @State private var loaded = false
    @State private var loading = false
    @State private var switchingFilter = false
    @State private var loadingMore = false
    @State private var nextCursor: String?
    @State private var canManage = false
    @State private var errorMessage: String?
    @State private var loadGeneration = UUID()
    @State private var selectedBook: LibraryBookItem?

    init(
        model: AppModel,
        library: ServerLibrary,
        previewPage: ActivityPage? = nil,
        previewError: String? = nil
    ) {
        self.model = model
        self.library = library
        self.previewPage = previewPage
        self.previewError = previewError

        if let previewPage {
            _items = State(initialValue: previewPage.items)
            _nextCursor = State(initialValue: previewPage.nextCursor)
            _canManage = State(initialValue: previewPage.canManage ?? false)
            _loaded = State(initialValue: true)
        } else if let previewError {
            _errorMessage = State(initialValue: previewError)
            _loaded = State(initialValue: true)
        } else if let cached = model.server?.cachedLibraryActivityValue(libraryID: library.id, type: .all) {
            _items = State(initialValue: cached.items)
            _nextCursor = State(initialValue: cached.nextCursor)
            _canManage = State(initialValue: cached.canManage ?? false)
            _loaded = State(initialValue: true)
        }
    }

    private var cachedPage: ActivityPage? {
        model.server?.cachedLibraryActivityValue(libraryID: library.id, type: filter)
    }

    private var resolvedItems: [ActivityItem] {
        if let previewPage { return previewPage.items }
        if loaded { return items }
        return cachedPage?.items ?? items
    }

    private var hasResolvedItems: Bool {
        previewPage != nil || previewError != nil || loaded || cachedPage != nil
    }

    private var resolvedCanManage: Bool {
        if let previewPage { return previewPage.canManage ?? false }
        if loaded { return canManage }
        return cachedPage?.canManage ?? canManage
    }

    private var availableFilters: [LibraryActivityFilter] {
        LibraryActivityFilter.available(canManage: resolvedCanManage)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                filterBar

                if (!hasResolvedItems || (resolvedItems.isEmpty && switchingFilter)) && errorMessage == nil {
                    DelayedLoadingView(active: true) {
                        skeletonList
                    }
                    .padding(.horizontal, 16)
                } else if let errorMessage, resolvedItems.isEmpty {
                    ContentUnavailableView {
                        Label(bookDockText("加载失败"), systemImage: "exclamationmark.triangle")
                    } description: {
                        Text(errorMessage)
                    } actions: {
                        Button(bookDockText("重试")) {
                            Task { await loadActivities(force: true) }
                        }
                        .buttonStyle(.bordered)
                    }
                    .padding(.top, 36)
                    .padding(.horizontal, 16)
                } else if resolvedItems.isEmpty {
                    ContentUnavailableView {
                        Label(
                            bookDockText(filter == .all ? "暂无动态" : "暂无相关动态"),
                            systemImage: "newspaper"
                        )
                    } description: {
                        Text(bookDockText(filter == .all ? "书库动态将在这里展示" : "当前筛选条件下还没有动态。"))
                    }
                    .padding(.top, 36)
                    .padding(.horizontal, 16)
                } else {
                    LazyVStack(spacing: 10) {
                        ForEach(resolvedItems) { item in
                            ActivityCardView(
                                item: item,
                                scope: .library(filter: filter),
                                model: model,
                                server: model.server,
                                onOpenCatalogWork: { workID, bookVersionID, workTitle in
                                    openCatalogWork(workID: workID, bookVersionID: bookVersionID, workTitle: workTitle)
                                }
                            )
                            .onAppear {
                                if previewPage == nil,
                                   item.id == resolvedItems.last?.id,
                                   nextCursor != nil,
                                   !loadingMore {
                                    Task { await loadMore() }
                                }
                            }
                        }

                        if loadingMore {
                            ProgressView()
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                        }
                    }
                    .padding(.horizontal, 16)
                    .opacity(switchingFilter ? 0.5 : 1)
                    .allowsHitTesting(!switchingFilter)
                    .animation(.easeInOut(duration: 0.15), value: switchingFilter)
                }
            }
            .padding(.vertical, 12)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(bookDockText("书库动态"))
        .navigationBarTitleDisplayMode(.inline)
        .minimalBackButton()
        .navigationDestination(item: $selectedBook) { book in
            BookDetailView(model: model, initialBook: book)
        }
        .task(id: "\(library.id):\(model.server?.account?.id ?? "")") {
            guard previewPage == nil, previewError == nil else { return }
            await loadActivities(force: false)
        }
        .refreshable {
            guard previewPage == nil, previewError == nil else { return }
            await loadActivities(force: true, userInitiated: true)
        }
    }

    private var filterBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(availableFilters) { candidate in
                    let selected = filter == candidate
                    Button {
                        guard filter != candidate else { return }
                        filter = candidate
                        guard previewPage == nil, previewError == nil else { return }
                        if let cached = model.server?.cachedLibraryActivityValue(libraryID: library.id, type: candidate) {
                            items = cached.items
                            nextCursor = cached.nextCursor
                            if let pageCanManage = cached.canManage {
                                canManage = pageCanManage
                            }
                            loaded = true
                            switchingFilter = false
                        } else {
                            switchingFilter = true
                        }
                        Task { await loadActivities(force: false) }
                    } label: {
                        Text(candidate.label)
                            .font(.subheadline.weight(selected ? .semibold : .medium))
                            .foregroundStyle(selected ? Color(.systemBackground) : .secondary)
                            .padding(.horizontal, 13)
                            .padding(.vertical, 7)
                            .background(
                                selected ? Color.primary : Color(.secondarySystemGroupedBackground),
                                in: Capsule()
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
            .padding(.horizontal, 16)
        }
    }

    private var skeletonList: some View {
        VStack(spacing: 10) {
            ForEach(0..<4, id: \.self) { _ in
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 8) {
                        Circle()
                            .fill(Color(.tertiarySystemFill))
                            .frame(width: 22, height: 22)
                        Text("读者昵称 发布了书评")
                            .font(.caption)
                        Spacer()
                        Text("2小时前")
                            .font(.caption2)
                    }
                    Text("共享书库动态内容占位文案，用于首次加载时的骨架占位。")
                        .font(.subheadline)
                        .lineLimit(2)
                }
                .padding(14)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
        }
        .skeletonPlaceholder()
    }

    private func openCatalogWork(workID: String, bookVersionID: String?, workTitle: String) {
        if let existing = model.visibleBooks.first(where: {
            $0.serverBook?.sharedLibraryId == library.id && $0.serverBook?.sharedLibraryBookId == workID
        }) {
            selectedBook = existing
            return
        }
        let stub = ServerBook(
            id: bookVersionID ?? workID,
            title: workTitle,
            format: "epub",
            revisionId: nil,
            size: nil,
            sharedLibraryId: library.id,
            sharedLibraryBookId: workID
        )
        selectedBook = .server(stub, downloaded: false)
    }

    private func loadActivities(force: Bool, userInitiated: Bool = false) async {
        guard let server = model.server else { return }
        let generation = UUID()
        loadGeneration = generation
        let requestedFilter = filter

        if let cached = server.cachedLibraryActivityValue(libraryID: library.id, type: requestedFilter), !force {
            items = cached.items
            nextCursor = cached.nextCursor
            if let pageCanManage = cached.canManage {
                canManage = pageCanManage
            }
            loaded = true
        }
        loading = !hasResolvedItems
        errorMessage = nil
        defer {
            if loadGeneration == generation {
                loading = false
                switchingFilter = false
            }
        }

        do {
            let page = try await server.cachedLibraryActivity(
                libraryID: library.id,
                type: requestedFilter,
                force: force
            )
            guard loadGeneration == generation, !Task.isCancelled else { return }
            let serverCanManage = page.canManage ?? false
            canManage = serverCanManage
            if requestedFilter == .management && !serverCanManage {
                filter = .all
                switchingFilter = true
                await loadActivities(force: force)
                return
            }
            items = page.items
            nextCursor = page.nextCursor
            loaded = true
            errorMessage = nil
        } catch {
            guard loadGeneration == generation, !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
            if (error as? ServerError)?.deniesAccess == true {
                server.invalidateLibraryActivityCache(discard: true)
                items = []
                nextCursor = nil
                loaded = true
            }
            errorMessage = BookDockServer.userFacingMessage(for: error)
            if userInitiated, !resolvedItems.isEmpty {
                model.showError(error)
            }
        }
    }

    private func loadMore() async {
        guard let server = model.server, let cursor = nextCursor, !loading, !loadingMore else { return }
        let generation = loadGeneration
        let requestedFilter = filter
        loadingMore = true
        defer { loadingMore = false }

        do {
            let page = try await server.libraryActivity(
                libraryID: library.id,
                type: requestedFilter,
                cursor: cursor
            )
            guard loadGeneration == generation, !Task.isCancelled else { return }
            let existingIDs = Set(items.map(\.id))
            let fresh = page.items.filter { !existingIDs.contains($0.id) }
            items.append(contentsOf: fresh)
            nextCursor = page.nextCursor
        } catch {
            guard loadGeneration == generation, !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
            model.showError(error)
        }
    }
}

#if DEBUG
#Preview("共享书库动态（混合流）") {
    let now = Int(Date().timeIntervalSince1970 * 1000)
    let library = ServerLibrary(id: "lib-1", name: "科幻书房", type: "shared", workCount: 42, relation: "owner")
    let sampleItems: [ActivityItem] = [
        ActivityItem(
            eventId: "e-review",
            kind: "review",
            eventType: "review.published",
            occurredAt: now - 18 * 60 * 1000,
            actor: .init(id: "u1", name: "林语堂", avatarKey: nil),
            visibility: "shared",
            libraryId: library.id,
            payload: .review(
                target: .init(reviewId: "r1", libraryBookId: "w1", bookVersionId: "bv1"),
                content: .init(workTitle: "三体Ⅱ·黑暗森林", libraryName: nil, title: "冷峻而宏大的宇宙史诗", excerpt: "黑暗森林法则的推演极具说服力，面壁者计划的反转非常精彩。", ratingHalves: 9)
            )
        ),
        ActivityItem(
            eventId: "e-idea",
            kind: "idea",
            eventType: "idea.published",
            occurredAt: now - 2 * 3600 * 1000,
            actor: .init(id: "u2", name: "阿西莫夫", avatarKey: nil),
            visibility: "shared",
            libraryId: library.id,
            payload: .idea(
                target: .init(ideaId: "i1", libraryBookVersionId: "lbv1", bookVersionId: "bv2", revisionId: "rev1"),
                content: .init(workTitle: "基地", libraryName: nil, excerpt: "心理史学在大尺度群体上的统计规律，像极了热力学对分子运动的抽象。", chapter: "第一部 · 心理史学家")
            )
        ),
        ActivityItem(
            eventId: "e-catalog",
            kind: "catalog",
            eventType: "work.added",
            occurredAt: now - 5 * 3600 * 1000,
            actor: .init(id: "u1", name: "林语堂", avatarKey: nil),
            visibility: nil,
            libraryId: library.id,
            payload: .catalog(
                target: .init(workId: "w3", versionId: "bv3"),
                content: .init(workTitle: "沙丘", objectLabel: "EPUB · 精校版", bookVersionId: "bv3")
            )
        ),
        ActivityItem(
            eventId: "e-group",
            kind: "catalog-group",
            eventType: "work.added",
            occurredAt: now - 24 * 3600 * 1000,
            actor: .init(id: "u1", name: "林语堂", avatarKey: nil),
            visibility: nil,
            libraryId: library.id,
            operationId: "op-1",
            payload: .catalogGroup(
                count: 4,
                preview: [
                    .init(workId: "w4", versionId: "bv4", workTitle: "银河帝国：基地前奏", objectLabel: "EPUB", bookVersionId: "bv4"),
                ]
            )
        ),
        ActivityItem(
            eventId: "e-mgmt",
            kind: "management",
            eventType: "work.trashed",
            occurredAt: now - 36 * 3600 * 1000,
            actor: .init(id: "u1", name: "林语堂", avatarKey: nil),
            visibility: nil,
            libraryId: library.id,
            payload: .management(
                target: .init(kind: "work", id: "w9", workId: "w9", versionId: nil, authorId: nil),
                content: .init(workTitle: "重复测试书目", objectLabel: nil)
            )
        ),
    ]
    NavigationStack {
        LibraryActivityView(
            model: .preview(),
            library: library,
            previewPage: ActivityPage(items: sampleItems, nextCursor: nil, canManage: true)
        )
    }
}

#Preview("共享书库动态（空态）") {
    let library = ServerLibrary(id: "lib-empty", name: "科幻书房", type: "shared", workCount: 0, relation: "member")
    NavigationStack {
        LibraryActivityView(
            model: .preview(),
            library: library,
            previewPage: ActivityPage(items: [], nextCursor: nil, canManage: false)
        )
    }
}

#Preview("共享书库动态（加载失败）") {
    let library = ServerLibrary(id: "lib-err", name: "科幻书房", type: "shared", workCount: 10, relation: "member")
    NavigationStack {
        LibraryActivityView(
            model: .preview(),
            library: library,
            previewError: "无法连接到服务器，请稍后重试。"
        )
    }
}
#endif
