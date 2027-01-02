import SwiftUI
import UIKit

struct DiscussionPreviewData {
    enum Subject {
        case review(InstanceReview)
        case idea(ReaderIdea)
    }

    let subject: Subject
    let comments: [InteractionComment]
    let likers: [InteractionAuthor]
}

struct DiscussionBookContext: Hashable {
    let bookVersionID: String?
    let workTitle: String?
    let sharedLibraryID: String?
    let sharedLibraryBookID: String?

    init(
        bookVersionID: String? = nil,
        workTitle: String? = nil,
        sharedLibraryID: String? = nil,
        sharedLibraryBookID: String? = nil
    ) {
        self.bookVersionID = bookVersionID
        self.workTitle = workTitle
        self.sharedLibraryID = sharedLibraryID
        self.sharedLibraryBookID = sharedLibraryBookID
    }
}

struct DiscussionDetailView: View {
    enum Tab: String, CaseIterable, Identifiable {
        case comments, likes
        var id: String { rawValue }
    }

    enum SubjectTarget {
        case review(id: String)
        case idea(id: String, revisionID: String?)
        case localIdea(ReaderMark)

        var discussionTarget: DiscussionTarget? {
            switch self {
            case let .review(id): return .review(id)
            case let .idea(id, _): return .idea(id)
            case .localIdea: return nil
            }
        }
    }

    let target: SubjectTarget
    let model: AppModel?
    let server: BookDockServer?
    var bookContext: DiscussionBookContext? = nil
    var showBookSourceRow: Bool = false
    var focusCommentID: String? = nil
    var initialTab: Tab = .comments
    var annotationCommands: AnnotationCommands? = nil
    var reloadToken: Int = 0
    var canJumpToSource: Bool? = nil
    var onJumpToSource: (() -> Void)? = nil
    var onBeforeNavigateAway: (() -> Void)? = nil
    var onEditIdea: (() -> Void)? = nil
    var onShareIdea: (() -> Void)? = nil
    var onDeleteIdea: (() -> Void)? = nil
    private let previewData: DiscussionPreviewData?

    @Environment(\.dismiss) private var dismiss
    @Environment(\.showBookDockToast) private var showToast
    @State private var selectedTab: Tab
    @State private var review: InstanceReview?
    @State private var idea: ReaderIdea?
    @State private var localMark: ReaderMark?
    @State private var comments: [InteractionComment] = []
    @State private var likers: [InteractionAuthor] = []
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var mutating = false
    @State private var selectedBook: LibraryBookItem?

    @State private var editingReviewTarget: ReviewEditTarget?
    @State private var confirmingDeleteReview = false
    @State private var editingIdeaTarget: IdeaEditTarget?
    @State private var sharingIdeaDraft: IdeaShareDraft?
    @State private var confirmingDeleteIdea = false

    private struct ReviewEditTarget: Identifiable {
        let id: String
        let bookVersionID: String
        let composer: InstanceReviewContext.Composer
        let existing: InstanceReview
        let server: BookDockServer
    }

    private struct IdeaEditTarget: Identifiable {
        let id: String
        let content: ReadingContent
        let mark: ArchiveMarkItem
    }

    private struct IdeaShareDraft: Identifiable {
        let id = UUID()
        let source: ReaderShareSource
    }

    @State private var inputText = ""
    @State private var replyToComment: InteractionComment?
    @State private var editingComment: InteractionComment?
    @State private var deletingComment: InteractionComment?
    @State private var pendingRequestID = UUID().uuidString
    @State private var ideaImages: [String: UIImage] = [:]
    @State private var lightboxImage: LightboxImageItem?
    @FocusState private var composerFocused: Bool

    init(
        target: SubjectTarget,
        model: AppModel? = nil,
        server: BookDockServer? = nil,
        bookContext: DiscussionBookContext? = nil,
        showBookSourceRow: Bool = false,
        focusCommentID: String? = nil,
        initialTab: Tab = .comments,
        annotationCommands: AnnotationCommands? = nil,
        reloadToken: Int = 0,
        canJumpToSource: Bool? = nil,
        onJumpToSource: (() -> Void)? = nil,
        onBeforeNavigateAway: (() -> Void)? = nil,
        onEditIdea: (() -> Void)? = nil,
        onShareIdea: (() -> Void)? = nil,
        onDeleteIdea: (() -> Void)? = nil,
        previewData: DiscussionPreviewData? = nil
    ) {
        self.target = target
        self.model = model
        self.server = server ?? model?.server
        self.bookContext = bookContext
        self.showBookSourceRow = showBookSourceRow
        self.focusCommentID = focusCommentID
        self.initialTab = initialTab
        self.annotationCommands = annotationCommands
        self.reloadToken = reloadToken
        self.canJumpToSource = canJumpToSource
        self.onJumpToSource = onJumpToSource
        self.onBeforeNavigateAway = onBeforeNavigateAway
        self.onEditIdea = onEditIdea
        self.onShareIdea = onShareIdea
        self.onDeleteIdea = onDeleteIdea
        self.previewData = previewData
        _selectedTab = State(initialValue: initialTab)
        if case let .localIdea(mark) = target {
            _localMark = State(initialValue: mark)
        }
        if let previewData {
            switch previewData.subject {
            case let .review(item): _review = State(initialValue: item)
            case let .idea(item): _idea = State(initialValue: item)
            }
            _comments = State(initialValue: previewData.comments)
            _likers = State(initialValue: previewData.likers)
        }
    }

    private var effectiveBookVersionID: String? {
        if let ideaBookID = idea?.annotation.bookId?.trimmingCharacters(in: .whitespacesAndNewlines), !ideaBookID.isEmpty {
            return ideaBookID
        }
        if let reviewBookID = review?.provenance?.bookVersionId?.trimmingCharacters(in: .whitespacesAndNewlines), !reviewBookID.isEmpty {
            return reviewBookID
        }
        if let contextBookID = bookContext?.bookVersionID?.trimmingCharacters(in: .whitespacesAndNewlines), !contextBookID.isEmpty {
            return contextBookID
        }
        return nil
    }

    private var effectiveSharedLibraryID: String? {
        review?.source?.libraryId ?? bookContext?.sharedLibraryID
    }

    private var effectiveSharedLibraryBookID: String? {
        review?.source?.libraryBookId ?? bookContext?.sharedLibraryBookID
    }

    private var resolvedBookItem: LibraryBookItem? {
        guard let model else { return nil }
        if let versionID = effectiveBookVersionID {
            if let review, let provenance = review.provenance, !provenance.available,
               bookContext?.bookVersionID == nil {
                return nil
            }
            return model.resolveServerBookItem(
                bookVersionID: versionID,
                workTitle: bookContext?.workTitle,
                sharedLibraryID: effectiveSharedLibraryID,
                sharedLibraryBookID: effectiveSharedLibraryBookID
            )
        }
        return nil
    }

    private var hasConcreteBookTitle: Bool {
        if let contextTitle = bookContext?.workTitle?.trimmingCharacters(in: .whitespacesAndNewlines), !contextTitle.isEmpty {
            return true
        }
        if let itemTitle = resolvedBookItem?.title.trimmingCharacters(in: .whitespacesAndNewlines), !itemTitle.isEmpty {
            return true
        }
        return false
    }

    private var resolvedBookSourceTitle: String? {
        guard let item = resolvedBookItem else { return nil }
        if let contextTitle = bookContext?.workTitle?.trimmingCharacters(in: .whitespacesAndNewlines), !contextTitle.isEmpty {
            return contextTitle
        }
        let itemTitle = item.title.trimmingCharacters(in: .whitespacesAndNewlines)
        if !itemTitle.isEmpty {
            return itemTitle
        }
        return bookDockText("查看书籍")
    }

    private var supportsQuoteJump: Bool {
        if onJumpToSource != nil { return true }
        return idea != nil && model != nil
    }

    private var isQuoteJumpAvailable: Bool {
        if let canJumpToSource { return canJumpToSource }
        if onJumpToSource != nil { return true }
        guard let idea, model != nil, effectiveBookVersionID != nil else { return false }
        return idea.locationAvailable && idea.annotation.navigableCFI != nil
    }

    private var hostAuthorID: String? {
        review?.author.id ?? idea?.author.id
    }

    private var commentCount: Int {
        review?.commentCount ?? idea?.commentCount ?? comments.count
    }

    private var likeCount: Int {
        review?.likeCount ?? idea?.likeCount ?? likers.count
    }

    private var isLiked: Bool {
        review?.liked ?? idea?.liked ?? false
    }

    private var isSharedSubject: Bool {
        if let review { return review.visibility == .shared }
        if let idea { return idea.annotation.visibility == .shared }
        return false
    }

    private var canEditIdeaAction: Bool {
        if onEditIdea != nil { return localMark != nil || idea?.own == true }
        return idea?.own == true && model != nil && server?.account != nil && effectiveBookVersionID != nil
    }

    private var canShareIdeaAction: Bool {
        if onShareIdea != nil { return localMark != nil || idea?.own == true }
        return idea?.own == true && model != nil
    }

    private var canDeleteIdeaAction: Bool {
        if onDeleteIdea != nil { return localMark != nil || idea?.own == true || idea?.canDelete == true }
        guard let idea, server != nil else { return false }
        return idea.own || idea.canDelete
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if let review {
                        VStack(alignment: .leading, spacing: 14) {
                            reviewSubjectHeader(review)
                            if showBookSourceRow {
                                bookSourceCard
                            }
                        }
                        .padding(.horizontal, 20)
                        .padding(.top, 14)
                        .padding(.bottom, 20)
                    } else if let idea {
                        VStack(alignment: .leading, spacing: 14) {
                            ideaSubjectHeader(idea)
                            if showBookSourceRow {
                                bookSourceCard
                            }
                        }
                        .padding(.horizontal, 20)
                        .padding(.top, 14)
                        .padding(.bottom, 20)
                    } else if let localMark {
                        localIdeaSubjectHeader(localMark)
                            .padding(.horizontal, 20)
                            .padding(.top, 14)
                            .padding(.bottom, 20)
                    } else if loading {
                        DelayedLoadingView(active: true) {
                            VStack(alignment: .leading, spacing: 18) {
                                VStack(alignment: .leading, spacing: 12) {
                                    HStack(spacing: 10) {
                                        Circle()
                                            .fill(Color(.tertiarySystemFill))
                                            .frame(width: 38, height: 38)
                                        VStack(alignment: .leading, spacing: 4) {
                                            Text("读者昵称")
                                                .font(.subheadline.weight(.semibold))
                                            Text("2小时前")
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                    }
                                    Text("讨论主题标题占位文案")
                                        .font(.headline)
                                    Text("这里是一段讨论正文占位内容，用于在首次加载讨论详情时维持稳定的卡片高度与视觉节奏。")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(3)
                                }

                                Divider()

                                ForEach(0..<3, id: \.self) { _ in
                                    HStack(alignment: .top, spacing: 10) {
                                        Circle()
                                            .fill(Color(.tertiarySystemFill))
                                            .frame(width: 28, height: 28)
                                        VStack(alignment: .leading, spacing: 5) {
                                            Text("评论用户")
                                                .font(.caption.weight(.medium))
                                            Text("这是一条评论内容的占位文案。")
                                                .font(.subheadline)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                    }
                                    .padding(.vertical, 4)
                                }
                            }
                            .padding(.horizontal, 20)
                            .padding(.vertical, 16)
                            .skeletonPlaceholder()
                        }
                    } else if let errorMessage {
                        ContentUnavailableView {
                            Label(bookDockText("加载失败"), systemImage: "exclamationmark.triangle")
                        } description: {
                            Text(errorMessage)
                        } actions: {
                            Button(bookDockText("重试")) {
                                Task { await reload() }
                            }
                            .buttonStyle(.bordered)
                        }
                        .padding(.top, 36)
                        .padding(.horizontal, 20)
                    }

                    if isSharedSubject {
                        Divider()

                        discussionTabHeader

                        if selectedTab == .comments {
                            commentsList
                        } else {
                            likesList
                        }
                    }
                }
                .padding(.bottom, 20)
            }
            .background(Color(.systemBackground))
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: comments.count) { _, _ in
                if let focusCommentID, comments.contains(where: { $0.id == focusCommentID }) {
                    withAnimation {
                        proxy.scrollTo(focusCommentID, anchor: .center)
                    }
                }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if server != nil && selectedTab == .comments && isSharedSubject {
                composerBar
            } else if let errorMessage, (review != nil || idea != nil || localMark != nil) {
                HStack(spacing: 8) {
                    Text(errorMessage)
                        .font(.caption)
                        .foregroundStyle(.red)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button {
                        self.errorMessage = nil
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(.regularMaterial)
                .overlay(alignment: .top) { Divider() }
            }
        }
        .navigationTitle(review != nil ? bookDockText("书评详情") : bookDockText("想法详情"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.hidden, for: .tabBar)
        .tint(.primary)
        .toolbar {
            if canEditIdeaAction || canShareIdeaAction || canDeleteIdeaAction {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if canEditIdeaAction {
                        Button(bookDockText("编辑")) {
                            triggerEditIdea()
                        }
                    }
                    if canShareIdeaAction || canDeleteIdeaAction {
                        Menu {
                            if canShareIdeaAction {
                                Button {
                                    triggerShareIdea()
                                } label: {
                                    Label(bookDockText("分享"), systemImage: "square.and.arrow.up")
                                }
                            }
                            if canDeleteIdeaAction {
                                Button(role: .destructive) {
                                    triggerDeleteIdea()
                                } label: {
                                    Label(bookDockText("删除"), systemImage: "trash")
                                }
                            }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                        }
                    }
                }
            } else if let review, server != nil, review.own || review.canDelete {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if review.own {
                        Button(bookDockText("编辑")) {
                            openReviewEditor(for: review)
                        }
                    }
                    if review.canDelete {
                        Menu {
                            Button(role: .destructive) {
                                confirmingDeleteReview = true
                            } label: {
                                Label(bookDockText("删除书评"), systemImage: "trash")
                            }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                        }
                    }
                }
            }
        }
        .navigationDestination(item: $selectedBook) { book in
            if let model {
                AnyView(BookDetailView(model: model, initialBook: book))
            }
        }
        .sheet(item: $editingReviewTarget) { target in
            BookReviewEditorSheet(mode: .server(
                bookVersionID: target.bookVersionID,
                composer: target.composer,
                existing: target.existing,
                server: target.server
            )) {
                target.server.invalidateReviewContextCache()
                target.server.invalidateProfileCaches()
                await reload()
            }
        }
        .alert(bookDockText("删除书评？"), isPresented: $confirmingDeleteReview) {
            Button(bookDockText("删除"), role: .destructive) {
                deleteCurrentReview()
            }
            Button(bookDockText("取消"), role: .cancel) {}
        }
        .sheet(item: $editingIdeaTarget) { target in
            if let model {
                ArchiveNoteEditSheet(model: model, content: target.content, mark: target.mark) {
                    server?.invalidateProfileCaches()
                    server?.invalidateLibraryActivityCache()
                    await reload()
                }
            }
        }
        .sheet(item: $sharingIdeaDraft) { item in
            ReaderShareSheet(source: item.source, server: server)
        }
        .alert(bookDockText("删除想法？"), isPresented: $confirmingDeleteIdea) {
            Button(bookDockText("删除"), role: .destructive) {
                deleteCurrentIdea()
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(bookDockText("删除后将同时移除相关图片与讨论，且无法撤销。"))
        }
        .task(id: reloadToken) {
            guard previewData == nil else { return }
            if case let .localIdea(mark) = target {
                localMark = mark
                return
            }
            await reload()
        }
        .fullScreenCover(item: $lightboxImage) { item in
            ContentImageLightboxView(image: item.image)
        }
        .alert(
            bookDockText("删除评论？"),
            isPresented: Binding(
                get: { deletingComment != nil },
                set: { if !$0 { deletingComment = nil } }
            )
        ) {
            Button(bookDockText("删除"), role: .destructive) {
                if let targetComment = deletingComment {
                    deletingComment = nil
                    deleteComment(targetComment)
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                deletingComment = nil
            }
        }
    }

    private func reviewSubjectHeader(_ item: InstanceReview) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(alignment: .center, spacing: 11) {
                NavigationLink {
                    AnyView(ProfileView(model: model, server: server, userID: item.author.id, initialAuthor: item.author))
                } label: {
                    HStack(alignment: .center, spacing: 11) {
                        UserAvatarView(
                            avatarKey: item.author.avatarKey,
                            name: item.author.name,
                            server: server,
                            size: 38
                        )
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(item.author.name)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                if item.own {
                                    badgeText(bookDockText("我"))
                                }
                                if item.visibility == .private {
                                    Image(systemName: "lock.fill")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            timestampLine(createdAt: item.createdAt, editedAt: item.editedAt)
                        }
                    }
                }
                .buttonStyle(.plain)

                Spacer(minLength: 6)

                if let rating = item.rating {
                    StarRatingView(rating: rating, starSize: 14)
                }
            }

            if let title = item.title, !title.isEmpty {
                Text(title)
                    .font(.title3.weight(.bold))
                    .foregroundStyle(.primary)
            }

            if let body = item.body, !body.isEmpty {
                renderedMarkdown(body, format: item.bodyFormat)
                    .textSelection(.enabled)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func localIdeaSubjectHeader(_ mark: ReaderMark) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            if let createdAt = mark.createdAt {
                timestampLine(createdAt: createdAt, editedAt: mark.updatedAt)
            }
            ideaAnnotationBody(mark)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func ideaSubjectHeader(_ item: ReaderIdea) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(alignment: .center, spacing: 11) {
                NavigationLink {
                    AnyView(ProfileView(model: model, server: server, userID: item.author.id, initialAuthor: item.author))
                } label: {
                    HStack(alignment: .center, spacing: 11) {
                        UserAvatarView(
                            avatarKey: item.author.avatarKey,
                            name: item.author.name,
                            server: server,
                            size: 38
                        )
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(item.author.name)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                if item.own {
                                    badgeText(bookDockText("我"))
                                }
                                if item.annotation.visibility == .private {
                                    Image(systemName: "lock.fill")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            if let createdAt = item.annotation.createdAt {
                                timestampLine(createdAt: createdAt, editedAt: item.annotation.updatedAt)
                            }
                        }
                    }
                }
                .buttonStyle(.plain)

                Spacer(minLength: 0)
            }

            ideaAnnotationBody(item.annotation)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func ideaAnnotationBody(_ mark: ReaderMark) -> some View {
        if let note = mark.note?.trimmingCharacters(in: .whitespacesAndNewlines), !note.isEmpty {
            Text(note)
                .font(.body)
                .foregroundStyle(.primary)
                .lineSpacing(5.5)
                .textSelection(.enabled)
        }

        if let imgs = mark.images, !imgs.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(imgs) { img in
                        Button {
                            if let uiImage = ideaImages[img.id] {
                                lightboxImage = LightboxImageItem(id: img.id, image: uiImage)
                            }
                        } label: {
                            Group {
                                if let uiImage = ideaImages[img.id] {
                                    Image(uiImage: uiImage)
                                        .resizable()
                                        .scaledToFill()
                                } else {
                                    ZStack {
                                        Color(.secondarySystemBackground)
                                        ProgressView().controlSize(.small)
                                    }
                                }
                            }
                            .frame(width: 74, height: 74)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .task(id: img.id) {
                            await loadIdeaImage(img)
                        }
                    }
                }
            }
        }

        let trimmedText = mark.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedText.isEmpty {
            ideaQuoteBlock(trimmedText: trimmedText, chapter: mark.chapter)
        }
    }

    @ViewBuilder
    private func ideaQuoteBlock(trimmedText: String, chapter: String?) -> some View {
        let cleanChapter = chapter?.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasChapter = cleanChapter?.isEmpty == false
        let cardContent = VStack(alignment: .leading, spacing: 8) {
            Text(trimmedText)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .lineSpacing(4)
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)

            if hasChapter || supportsQuoteJump {
                HStack(spacing: 8) {
                    if let cleanChapter, !cleanChapter.isEmpty {
                        Text(cleanChapter)
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 6)
                    if supportsQuoteJump {
                        if isQuoteJumpAvailable {
                            HStack(spacing: 2) {
                                Text(bookDockText("原文"))
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.secondary)
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 9.5, weight: .semibold))
                                    .foregroundStyle(.tertiary)
                            }
                        } else {
                            Text(bookDockText("原位置不可用"))
                                .font(.caption)
                                .foregroundStyle(.tertiary)
                        }
                    }
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .opacity(supportsQuoteJump && !isQuoteJumpAvailable ? 0.68 : 1)

        if supportsQuoteJump {
            Button {
                handleJumpToSource()
            } label: {
                cardContent
                    .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(bookDockText("跳转原文"))
        } else {
            cardContent
        }
    }

    @ViewBuilder
    private var bookSourceCard: some View {
        if let bookItem = resolvedBookItem, let title = resolvedBookSourceTitle {
            let displayAuthor = bookItem.author?.trimmingCharacters(in: .whitespacesAndNewlines)
            Button {
                selectedBook = bookItem
            } label: {
                HStack(spacing: 12) {
                    if hasConcreteBookTitle {
                        BookCoverView(book: bookItem, server: server, compact: true)
                            .frame(width: 28, height: 38)
                            .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                            .shadow(color: .black.opacity(0.10), radius: 3, y: 1)
                    } else {
                        Image(systemName: "book.closed")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                            .frame(width: 28, height: 28)
                            .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                    }

                    VStack(alignment: .leading, spacing: 2) {
                        Text(title)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        if let displayAuthor, !displayAuthor.isEmpty {
                            Text(displayAuthor)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }

                    Spacer(minLength: 6)

                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.tertiary)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .buttonStyle(.plain)
        }
    }

    private func timestampLine(createdAt: Int, editedAt: Int?) -> some View {
        HStack(spacing: 4) {
            Text(formatTimestamp(createdAt))
                .font(.caption)
                .foregroundStyle(.tertiary)
            if let editedAt, editedAt != createdAt {
                Text("· \(bookDockText("已编辑"))")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            }
        }
    }

    private func handleJumpToSource() {
        guard isQuoteJumpAvailable else {
            showToast(.info, bookDockText("当前版本无法定位到原文位置"))
            return
        }
        if let onJumpToSource {
            onJumpToSource()
            return
        }
        guard let model, let versionID = effectiveBookVersionID, let idea else {
            showToast(.info, bookDockText("当前版本无法定位到原文位置"))
            return
        }
        onBeforeNavigateAway?()
        model.openServerBook(
            bookVersionID: versionID,
            workTitle: bookContext?.workTitle,
            sharedLibraryID: effectiveSharedLibraryID,
            sharedLibraryBookID: effectiveSharedLibraryBookID,
            mark: idea.annotation
        )
    }

    private var discussionTabHeader: some View {
        HStack(alignment: .center, spacing: 20) {
            discussionTabButton(.comments, title: bookDockText("评论"), count: commentCount)
            discussionTabButton(.likes, title: bookDockText("赞"), count: likeCount)

            Spacer()

            Button {
                toggleSubjectLike()
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: isLiked ? "heart.fill" : "heart")
                        .font(.footnote)
                        .foregroundStyle(isLiked ? .red : .secondary)
                    if likeCount > 0 {
                        Text("\(likeCount)")
                            .font(.footnote.weight(.medium).monospacedDigit())
                            .foregroundStyle(isLiked ? .red : .secondary)
                    } else {
                        Text(bookDockText("赞"))
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.horizontal, 11)
                .padding(.vertical, 5)
                .background(
                    isLiked ? Color.red.opacity(0.10) : Color(.secondarySystemBackground),
                    in: Capsule()
                )
            }
            .buttonStyle(.plain)
            .disabled(server == nil || mutating)
        }
        .padding(.horizontal, 20)
        .padding(.top, 14)
        .padding(.bottom, 8)
    }

    private func discussionTabButton(_ tab: Tab, title: String, count: Int) -> some View {
        let isSelected = selectedTab == tab
        return Button {
            withAnimation(.easeInOut(duration: 0.16)) {
                selectedTab = tab
            }
        } label: {
            VStack(spacing: 6) {
                HStack(spacing: 4) {
                    Text(title)
                        .font(.subheadline.weight(isSelected ? .semibold : .medium))
                        .foregroundStyle(isSelected ? .primary : .secondary)
                    if count > 0 {
                        Text("\(count)")
                            .font(.caption.weight(isSelected ? .semibold : .regular).monospacedDigit())
                            .foregroundStyle(isSelected ? .secondary : .tertiary)
                    }
                }
                Capsule()
                    .fill(isSelected ? Color.primary : Color.clear)
                    .frame(width: 18, height: 2.5)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private var commentsList: some View {
        if comments.isEmpty {
            Text(bookDockText("还没有评论"))
                .font(.subheadline)
                .foregroundStyle(.tertiary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 40)
        } else {
            LazyVStack(spacing: 0) {
                ForEach(Array(comments.enumerated()), id: \.element.id) { index, comment in
                    if index > 0 {
                        Divider()
                            .padding(.leading, comment.parentId != nil ? 86 : 58)
                            .padding(.trailing, 20)
                    }
                    commentRow(comment)
                        .id(comment.id)
                }
            }
        }
    }

    private func commentRow(_ comment: InteractionComment) -> some View {
        let isFocused = focusCommentID == comment.id
        let isReply = comment.parentId != nil
        let avatarSize: CGFloat = isReply ? 24 : 28
        return HStack(alignment: .top, spacing: 10) {
            NavigationLink {
                AnyView(ProfileView(model: model, server: server, userID: comment.author.id, initialAuthor: comment.author))
            } label: {
                UserAvatarView(
                    avatarKey: comment.author.avatarKey,
                    name: comment.author.name,
                    server: server,
                    size: avatarSize
                )
            }
            .buttonStyle(.plain)
            .padding(.top, 1)

            VStack(alignment: .leading, spacing: 5) {
                HStack(alignment: .center, spacing: 6) {
                    NavigationLink {
                        AnyView(ProfileView(model: model, server: server, userID: comment.author.id, initialAuthor: comment.author))
                    } label: {
                        Text(comment.author.name)
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                    }
                    .buttonStyle(.plain)

                    if comment.author.id == hostAuthorID {
                        badgeText(bookDockText("作者"))
                    }

                    Spacer(minLength: 4)

                    if comment.deletedAt == nil {
                        Button {
                            toggleCommentLike(comment)
                        } label: {
                            HStack(spacing: 3) {
                                Image(systemName: comment.liked ? "heart.fill" : "heart")
                                    .font(.caption)
                                    .foregroundStyle(comment.liked ? Color.red : Color(.tertiaryLabel))
                                if comment.likeCount > 0 {
                                    Text("\(comment.likeCount)")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(comment.liked ? Color.red : Color.secondary)
                                }
                            }
                            .padding(.vertical, 2)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(server == nil || mutating)
                    }
                }

                if comment.deletedAt != nil {
                    Text(bookDockText("评论已删除"))
                        .font(.subheadline)
                        .foregroundStyle(.tertiary)
                        .italic()
                } else {
                    VStack(alignment: .leading, spacing: 3) {
                        if let replyToName = comment.replyToName, !replyToName.isEmpty {
                            Text("\(bookDockText("回复")) @\(replyToName)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Text(comment.body ?? "")
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                            .lineSpacing(3.5)
                            .textSelection(.enabled)
                    }
                }

                HStack(spacing: 10) {
                    Text(formatTimestamp(comment.createdAt))
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                    if comment.editedAt != nil {
                        Text("· \(bookDockText("已编辑"))")
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }
                    if comment.deletedAt == nil, server != nil {
                        Button {
                            editingComment = nil
                            replyToComment = comment
                            pendingRequestID = UUID().uuidString
                            composerFocused = true
                        } label: {
                            Text(bookDockText("回复"))
                                .font(.caption2.weight(.medium))
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.top, 1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.leading, isReply ? 52 : 20)
        .padding(.trailing, 20)
        .padding(.vertical, 12)
        .background(isFocused ? Color.primary.opacity(0.05) : Color.clear)
        .contentShape(Rectangle())
        .contextMenu {
            if comment.deletedAt == nil {
                if server != nil {
                    Button {
                        editingComment = nil
                        replyToComment = comment
                        pendingRequestID = UUID().uuidString
                        composerFocused = true
                    } label: {
                        Label(bookDockText("回复"), systemImage: "arrowshape.turn.up.left")
                    }
                }

                if let body = comment.body, !body.isEmpty {
                    Button {
                        UIPasteboard.general.string = body
                    } label: {
                        Label(bookDockText("复制"), systemImage: "doc.on.doc")
                    }
                }

                if comment.own, server != nil {
                    Button {
                        replyToComment = nil
                        editingComment = comment
                        inputText = comment.body ?? ""
                        composerFocused = true
                    } label: {
                        Label(bookDockText("编辑"), systemImage: "pencil")
                    }
                }

                if comment.canDelete, server != nil {
                    Divider()
                    Button(role: .destructive) {
                        deletingComment = comment
                    } label: {
                        Label(bookDockText("删除"), systemImage: "trash")
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var likesList: some View {
        if likers.isEmpty {
            Text(bookDockText("还没有人点赞"))
                .font(.subheadline)
                .foregroundStyle(.tertiary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 40)
        } else {
            LazyVStack(spacing: 0) {
                ForEach(Array(likers.enumerated()), id: \.element.id) { index, liker in
                    if index > 0 {
                        Divider()
                            .padding(.leading, 64)
                            .padding(.trailing, 20)
                    }
                    NavigationLink {
                        AnyView(ProfileView(model: model, server: server, userID: liker.id, initialAuthor: liker))
                    } label: {
                        HStack(spacing: 12) {
                            UserAvatarView(
                                avatarKey: liker.avatarKey,
                                name: liker.name,
                                server: server,
                                size: 32
                            )
                            Text(liker.name)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.primary)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                        .padding(.horizontal, 20)
                        .padding(.vertical, 11)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private var composerBar: some View {
        VStack(alignment: .leading, spacing: 6) {
            Divider()

            if let editingComment {
                HStack {
                    Text("\(bookDockText("编辑评论"))：\(editingComment.body ?? "")")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                    Button {
                        self.editingComment = nil
                        inputText = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)
            } else if let replyToComment {
                HStack {
                    Text("\(bookDockText("回复")) @\(replyToComment.author.name)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                    Button {
                        self.replyToComment = nil
                        pendingRequestID = UUID().uuidString
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)
            }

            if let errorMessage {
                Text(errorMessage)
                    .font(.caption)
                    .foregroundStyle(.red)
                    .padding(.horizontal, 16)
            }

            HStack(alignment: .bottom, spacing: 8) {
                TextField(bookDockText("写评论…"), text: $inputText, axis: .vertical)
                    .focused($composerFocused)
                    .lineLimit(1...4)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))

                Button {
                    submitComment()
                } label: {
                    Image(systemName: editingComment != nil ? "checkmark.circle.fill" : "arrow.up.circle.fill")
                        .font(.title2)
                        .foregroundStyle(inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || mutating ? Color.secondary.opacity(0.4) : Color.primary)
                        .frame(width: 34, height: 34)
                }
                .disabled(inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || mutating)
                .accessibilityLabel(editingComment != nil ? bookDockText("保存") : bookDockText("发送"))
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 10)
        }
        .background(.regularMaterial)
    }

    private func badgeText(_ text: String) -> some View {
        Text(text)
            .font(.caption2)
            .foregroundStyle(.secondary)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(Color(.tertiarySystemFill), in: Capsule())
    }

    @ViewBuilder
    private func renderedMarkdown(_ body: String, format: ReviewBodyFormat) -> some View {
        if format == .markdown {
            MarkdownBlockView(content: body, bodyFont: .body, server: server)
        } else {
            Text(body)
                .font(.body)
                .foregroundStyle(.primary)
                .lineSpacing(5)
        }
    }

    private func formatTimestamp(_ ms: Int) -> String {
        RelativeTimeFormatting.relativeString(fromMs: ms)
    }

    private func reload() async {
        guard let server else { return }
        loading = true
        errorMessage = nil
        defer { loading = false }

        do {
            switch target {
            case let .review(id):
                let result = try await server.reviewDiscussion(id)
                review = result.subject
                comments = result.comments
                likers = result.likers
            case let .idea(id, revisionID):
                let result = try await server.ideaDiscussion(id, revisionID: revisionID)
                idea = result.subject
                comments = result.comments
                likers = result.likers
            case .localIdea:
                return
            }
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func loadIdeaImage(_ img: ReaderContentImage) async {
        guard ideaImages[img.id] == nil else { return }
        if let annotationCommands,
           let data = try? await annotationCommands.imageData(img, server: server),
           let uiImage = await DiskImageCache.decodeThumbnailAsync(data: data, maxPixelSize: 1200) {
            ideaImages[img.id] = uiImage
            return
        }
        if let server,
           let data = try? await server.contentImageData(img),
           let uiImage = await DiskImageCache.decodeThumbnailAsync(data: data, maxPixelSize: 1200) {
            ideaImages[img.id] = uiImage
        }
    }

    private func openReviewEditor(for item: InstanceReview) {
        guard let server else { return }
        let versionID = item.provenance?.bookVersionId ?? ""
        let canShare = item.source != nil
        let composer = InstanceReviewContext.Composer(
            anchor: canShare ? "source" : "private",
            eligible: true,
            sourceReadable: item.provenance?.available ?? false,
            canPublishShared: canShare,
            defaultVisibility: item.visibility,
            existing: item,
            bookVersionId: versionID.isEmpty ? nil : versionID
        )
        editingReviewTarget = ReviewEditTarget(
            id: item.id,
            bookVersionID: versionID,
            composer: composer,
            existing: item,
            server: server
        )
    }

    private func triggerEditIdea() {
        if let onEditIdea {
            onEditIdea()
            return
        }
        guard let idea, idea.own, let account = server?.account, let bookID = effectiveBookVersionID else { return }
        let content = ReadingContent.server(
            instance: account.instance,
            accountID: account.id,
            bookVersionID: bookID,
            revisionID: idea.annotation.revisionId ?? ""
        )
        editingIdeaTarget = IdeaEditTarget(
            id: idea.annotation.id,
            content: content,
            mark: ArchiveMarkItem(from: idea.annotation)
        )
    }

    private func triggerShareIdea() {
        if let onShareIdea {
            onShareIdea()
            return
        }
        guard let idea, let model else { return }
        let mark = idea.annotation
        let title = hasConcreteBookTitle ? (resolvedBookSourceTitle ?? "") : ""
        let author = resolvedBookItem?.author?.trimmingCharacters(in: .whitespacesAndNewlines)
        sharingIdeaDraft = IdeaShareDraft(source: ReaderShareSource(
            title: title,
            author: author?.isEmpty == false ? author : nil,
            chapter: mark.chapter,
            excerpt: mark.text,
            note: mark.note,
            identity: model.shareAuthorIdentity,
            createdAt: mark.createdAt ?? mark.updatedAt
        ))
    }

    private func triggerDeleteIdea() {
        if let onDeleteIdea {
            onDeleteIdea()
            return
        }
        confirmingDeleteIdea = true
    }

    private func deleteCurrentIdea() {
        guard let server, let idea, (idea.own || idea.canDelete), !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.deleteRemoteAnnotation(idea.annotation.id)
                server.invalidateProfileCaches()
                server.invalidateLibraryActivityCache()
                server.invalidateNotificationInbox()
                dismiss()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func deleteCurrentReview() {
        guard let server, let review, !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.deleteReview(review.id)
                server.invalidateReviewContextCache()
                server.invalidateProfileCaches()
                dismiss()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func toggleSubjectLike() {
        guard let server, let discussionTarget = target.discussionTarget, !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.setLiked(!isLiked, in: discussionTarget)
                await reload()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func toggleCommentLike(_ comment: InteractionComment) {
        guard let server, let discussionTarget = target.discussionTarget, !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.setLiked(!comment.liked, in: discussionTarget, commentID: comment.id)
                await reload()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func submitComment() {
        let trimmed = inputText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let server, let discussionTarget = target.discussionTarget, !trimmed.isEmpty, !mutating else { return }
        let previousInput = inputText
        inputText = ""
        mutating = true
        errorMessage = nil
        Task { @MainActor in
            defer { mutating = false }
            do {
                if let editingComment {
                    try await server.editComment(editingComment.id, in: discussionTarget, text: trimmed)
                    self.editingComment = nil
                } else {
                    _ = try await server.addComment(
                        to: discussionTarget,
                        text: trimmed,
                        replyTo: replyToComment?.id,
                        requestID: pendingRequestID
                    )
                    replyToComment = nil
                    pendingRequestID = UUID().uuidString
                }
                await reload()
            } catch {
                if inputText.isEmpty { inputText = previousInput }
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func deleteComment(_ comment: InteractionComment) {
        guard let server, let discussionTarget = target.discussionTarget, !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.deleteComment(comment.id, in: discussionTarget)
                await reload()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

private struct LightboxImageItem: Identifiable {
    let id: String
    let image: UIImage
}

#Preview("Discussion Detail - Review") {
    let author = InteractionAuthor(id: "u1", name: "林语堂", avatarKey: nil)
    let reader = InteractionAuthor(id: "u2", name: "周作人", avatarKey: nil)
    let review = InstanceReview(
        id: "r1",
        rating: 4.5,
        title: "黑暗森林的冷峻推演",
        body: "从社会学公理出发推导出的**宇宙生存法则**令人震撼，第二部后半程张力极强。",
        bodyFormat: .markdown,
        visibility: .shared,
        source: nil,
        privateLibraryBookId: nil,
        provenance: nil,
        author: author,
        own: true,
        canDelete: true,
        likeCount: 12,
        liked: true,
        commentCount: 2,
        createdAt: 1_700_000_000_000,
        updatedAt: 1_700_000_000_000,
        editedAt: nil,
        files: nil
    )
    let comments = [
        InteractionComment(
            id: "c1",
            parentId: nil,
            replyToId: nil,
            replyToName: nil,
            author: reader,
            body: "面壁者与破壁人的心理博弈写得太精彩了。",
            createdAt: 1_700_001_000_000,
            editedAt: nil,
            deletedAt: nil,
            own: false,
            canDelete: false,
            liked: true,
            likeCount: 3
        ),
        InteractionComment(
            id: "c2",
            parentId: "c1",
            replyToId: "c1",
            replyToName: "周作人",
            author: author,
            body: "是的，罗辑从逃避到承担的转变是全书的高光。",
            createdAt: 1_700_002_000_000,
            editedAt: nil,
            deletedAt: nil,
            own: true,
            canDelete: true,
            liked: false,
            likeCount: 1
        ),
    ]
    return NavigationStack {
        DiscussionDetailView(
            target: .review(id: "r1"),
            server: nil,
            previewData: DiscussionPreviewData(
                subject: .review(review),
                comments: comments,
                likers: [author, reader]
            )
        )
    }
}

#Preview("Discussion Detail - Idea") {
    let author = InteractionAuthor(id: "u1", name: "鲁迅", avatarKey: nil)
    let reader = InteractionAuthor(id: "u2", name: "周作人", avatarKey: nil)
    let idea = ReaderIdea(
        annotation: ReaderMark(
            id: "i1",
            type: .note,
            cfiRange: "epubcfi(/6/4!/4/2/1:0)",
            cfiAnchor: nil,
            text: "弱小和无知不是生存的障碍，傲慢才是。",
            note: "这一句放在全书第三部回头看，几乎是整部三体文明兴衰的总注脚。",
            chapter: "第三部 · 死神永生",
            style: "highlight",
            color: "amber",
            revisionId: nil,
            locationAvailable: true,
            createdAt: 1_700_000_000_000,
            updatedAt: 1_700_000_000_000,
            visibility: .shared,
            bookId: "b1"
        ),
        author: author,
        own: true,
        canDelete: true,
        liked: true,
        likeCount: 8,
        commentCount: 1,
        locationAvailable: true
    )
    let comments = [
        InteractionComment(
            id: "c1",
            parentId: nil,
            replyToId: nil,
            replyToName: nil,
            author: reader,
            body: "同感，掩体纪元那段把这种傲慢写透了。",
            createdAt: 1_700_001_000_000,
            editedAt: nil,
            deletedAt: nil,
            own: false,
            canDelete: false,
            liked: true,
            likeCount: 2
        ),
    ]
    return NavigationStack {
        DiscussionDetailView(
            target: .idea(id: "i1", revisionID: nil),
            model: .preview(),
            server: nil,
            bookContext: DiscussionBookContext(bookVersionID: "b1", workTitle: "三体Ⅲ·死神永生"),
            showBookSourceRow: true,
            previewData: DiscussionPreviewData(
                subject: .idea(idea),
                comments: comments,
                likers: [author, reader]
            )
        )
    }
}
