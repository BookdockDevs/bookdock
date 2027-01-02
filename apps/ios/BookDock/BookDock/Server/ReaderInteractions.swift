import Foundation

nonisolated enum ReaderVisibility: String, Codable, Sendable {
    case `private`, shared
}

nonisolated struct InteractionAuthor: Decodable, Identifiable, Hashable, Sendable {
    let id: String
    let name: String
    let avatarKey: String?
}

struct InteractionComment: Decodable, Identifiable {
    let id: String
    let parentId: String?
    let replyToId: String?
    let replyToName: String?
    let author: InteractionAuthor
    let body: String?
    let createdAt: Int
    let editedAt: Int?
    let deletedAt: Int?
    let own: Bool
    let canDelete: Bool
    let liked: Bool
    let likeCount: Int
}

struct InteractionDiscussion<Subject: Decodable>: Decodable {
    let subject: Subject
    let comments: [InteractionComment]
    let likers: [InteractionAuthor]

    private enum CodingKeys: String, CodingKey { case idea, review, comments, likers }

    init(from decoder: Decoder) throws {
        let fields = try decoder.container(keyedBy: CodingKeys.self)
        subject = try fields.decode(Subject.self, forKey: fields.contains(.idea) ? .idea : .review)
        comments = try fields.decode([InteractionComment].self, forKey: .comments)
        likers = try fields.decode([InteractionAuthor].self, forKey: .likers)
    }
}

struct ReaderIdea: Decodable {
    let annotation: ReaderMark
    let author: InteractionAuthor
    let own: Bool
    let canDelete: Bool
    let liked: Bool
    let likeCount: Int
    let commentCount: Int
    let locationAvailable: Bool
}

struct IdeaComposer: Decodable {
    let eligible: Bool
    let sourceReadable: Bool
    let defaultVisibility: ReaderVisibility
    let revisionId: String?
}

nonisolated struct InteractionPage<Entry: Decodable>: Decodable {
    let entries: [Entry]
    let page: Int
    let hasMore: Bool
}

extension InteractionPage: Sendable where Entry: Sendable {}

nonisolated struct ReaderNotification: Decodable, Identifiable, Sendable {
    let id: String
    let domain: String
    let event: String
    let targetId: String
    let commentId: String?
    let actor: InteractionAuthor
    let preview: String
    let createdAt: Int
    let readAt: Int?
}

struct ReaderNotificationTarget: Decodable {
    let available: Bool
    let notification: ReaderNotification?
}

struct UnreadNotifications: Decodable {
    let count: Int
    let hasAny: Bool
}

enum DiscussionTarget {
    case idea(String), review(String)

    var route: [String] {
        switch self {
        case .idea(let id): ["ideas", id]
        case .review(let id): ["reviews", id]
        }
    }
}

extension BookDockServer {
    func interactionRead<Value: Decodable>(_ route: [String], query: [URLQueryItem] = []) async throws -> Value {
        guard let account else { throw ServerError.status(401) }
        let result: Value = try await get(route, query: query)
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    func interactionWrite<Value: Decodable>(_ method: String, _ route: [String], _ body: [String: Any]) async throws -> Value {
        guard let account else { throw ServerError.status(401) }
        let result: Value = try await readingMutation(method, route, body)
        guard self.account == account else { throw CancellationError() }
        return result
    }

    func interactionDelete(_ route: [String]) async throws {
        guard let account else { throw ServerError.status(401) }
        try await bookLifecycle("DELETE", route)
        guard self.account == account else { throw CancellationError() }
    }

    @MainActor
    func cachedIdeaComposer(for content: ReadingContent) -> IdeaComposer? {
        guard account != nil, let scope = try? readingScope(content) else { return nil }
        return ideaComposerCache.cachedValue(for: scope.book)
    }

    @MainActor
    func ideaComposer(for content: ReadingContent, force: Bool = false) async throws -> IdeaComposer {
        guard let account else { throw ServerError.status(401) }
        let scope = try readingScope(content)
        let result = try await ideaComposerCache.read(for: scope.book, force: force) {
            let result: IdeaComposer = try await self.interactionRead(["ideas", "book", scope.book, "composer"])
            guard self.account == account else { throw CancellationError() }
            return result
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    func readerIdeas(for content: ReadingContent, libraryID: String, listingID: String) async throws -> [ReaderIdea] {
        let scope = try readingScope(content)
        return try await interactionRead(["ideas", "book", scope.book], query: [
            URLQueryItem(name: "libraryId", value: libraryID), URLQueryItem(name: "listingId", value: listingID),
            URLQueryItem(name: "revisionId", value: scope.revision)
        ])
    }

    func ideaDiscussion(_ id: String, revisionID: String? = nil) async throws -> InteractionDiscussion<ReaderIdea> {
        try await interactionRead(["ideas", id], query: revisionID.map { [URLQueryItem(name: "revisionId", value: $0)] } ?? [])
    }

    func addComment(to target: DiscussionTarget, text: String, replyTo: String? = nil, requestID: String) async throws -> String {
        struct Receipt: Decodable { let id: String }
        var fields = ["requestId": requestID, "body": text]
        fields["replyToId"] = replyTo
        let result: Receipt = try await interactionWrite("POST", target.route + ["comments"], fields)
        return result.id
    }

    func editComment(_ id: String, in target: DiscussionTarget, text: String) async throws {
        let _: ServiceJSON = try await interactionWrite("PUT", target.route + ["comments", id], ["body": text])
    }

    func deleteComment(_ id: String, in target: DiscussionTarget) async throws {
        try await interactionDelete(target.route + ["comments", id])
    }

    func likers(of commentID: String, in target: DiscussionTarget) async throws -> [InteractionAuthor] {
        try await interactionRead(target.route + ["comments", commentID, "likers"])
    }

    func setLiked(_ liked: Bool, in target: DiscussionTarget, commentID: String? = nil) async throws {
        let route = target.route + (commentID.map { ["comments", $0] } ?? []) + ["like"]
        let _: ServiceJSON = try await interactionWrite("PUT", route, ["liked": liked])
    }

    func notifications(page: Int = 1, unreadOnly: Bool = false) async throws -> InteractionPage<ReaderNotification> {
        try await interactionRead(["notifications"], query: [
            URLQueryItem(name: "page", value: String(page)), URLQueryItem(name: "unread", value: String(unreadOnly))
        ])
    }

    func unreadNotifications() async throws -> UnreadNotifications {
        try await interactionRead(["notifications", "unread"])
    }

    func notificationTarget(_ id: String) async throws -> ReaderNotificationTarget {
        try await interactionRead(["notifications", id, "target"])
    }

    func setNotificationRead(_ id: String, read: Bool) async throws {
        let _: ServiceJSON = try await interactionWrite("PUT", ["notifications", id, "read"], ["read": read])
        invalidateNotificationInbox()
    }

    func markAllNotificationsRead() async throws {
        let _: ServiceJSON = try await interactionWrite("PUT", ["notifications", "read-all"], [:])
        invalidateNotificationInbox()
    }

    func deleteNotification(_ id: String) async throws {
        try await interactionDelete(["notifications", id])
        invalidateNotificationInbox()
    }
}
