import Foundation

enum PersonalActivityFilter: String, CaseIterable, Identifiable, Hashable {
    case all
    case idea
    case review

    var id: String { rawValue }

    var label: String {
        switch self {
        case .all: return bookDockText("全部")
        case .idea: return bookDockText("想法")
        case .review: return bookDockText("书评")
        }
    }
}

struct ActivityActor: Decodable, Sendable {
    let id: String?
    let name: String
    let avatarKey: String?
}

struct ActivityItem: Decodable, Identifiable, Sendable {
    struct IdeaTarget: Decodable, Sendable {
        let ideaId: String
        let libraryBookVersionId: String?
        let bookVersionId: String?
        let revisionId: String?
    }

    struct IdeaContent: Decodable, Sendable {
        let workTitle: String
        let libraryName: String?
        let excerpt: String
        let chapter: String?
    }

    struct ReviewTarget: Decodable, Sendable {
        let reviewId: String
        let libraryBookId: String?
        let bookVersionId: String?
    }

    struct ReviewContent: Decodable, Sendable {
        let workTitle: String
        let libraryName: String?
        let title: String?
        let excerpt: String
        let ratingHalves: Int?

        var rating: Double? { ratingHalves.map { Double($0) / 2.0 } }
    }

    enum Payload: Sendable {
        case idea(target: IdeaTarget, content: IdeaContent)
        case review(target: ReviewTarget, content: ReviewContent)
        case other
    }

    let eventId: String
    let kind: String
    let eventType: String
    let occurredAt: Int
    let actor: ActivityActor
    let visibility: String?
    let libraryId: String?
    let payload: Payload

    var id: String { eventId }

    private enum CodingKeys: String, CodingKey {
        case eventId, kind, eventType, occurredAt, actor, visibility, libraryId, target, content
    }

    init(
        eventId: String,
        kind: String,
        eventType: String,
        occurredAt: Int,
        actor: ActivityActor,
        visibility: String?,
        libraryId: String?,
        payload: Payload
    ) {
        self.eventId = eventId
        self.kind = kind
        self.eventType = eventType
        self.occurredAt = occurredAt
        self.actor = actor
        self.visibility = visibility
        self.libraryId = libraryId
        self.payload = payload
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        eventId = try c.decode(String.self, forKey: .eventId)
        kind = try c.decode(String.self, forKey: .kind)
        eventType = try c.decode(String.self, forKey: .eventType)
        occurredAt = try c.decode(Int.self, forKey: .occurredAt)
        actor = try c.decode(ActivityActor.self, forKey: .actor)
        visibility = try c.decodeIfPresent(String.self, forKey: .visibility)
        libraryId = try c.decodeIfPresent(String.self, forKey: .libraryId)
        switch kind {
        case "idea":
            let target = try c.decode(IdeaTarget.self, forKey: .target)
            let content = try c.decode(IdeaContent.self, forKey: .content)
            payload = .idea(target: target, content: content)
        case "review":
            let target = try c.decode(ReviewTarget.self, forKey: .target)
            let content = try c.decode(ReviewContent.self, forKey: .content)
            payload = .review(target: target, content: content)
        default:
            payload = .other
        }
    }
}

struct ActivityPage: Decodable, Sendable {
    let items: [ActivityItem]
    let nextCursor: String?
    let canManage: Bool?
}

extension BookDockServer {
    func personalActivity(
        userID: String?,
        type: PersonalActivityFilter = .all,
        cursor: String? = nil,
        limit: Int = 20
    ) async throws -> ActivityPage {
        var query = [
            URLQueryItem(name: "scope", value: "personal"),
            URLQueryItem(name: "type", value: type.rawValue),
            URLQueryItem(name: "limit", value: String(limit)),
        ]
        if let userID, !userID.isEmpty {
            query.append(URLQueryItem(name: "userId", value: userID))
        }
        if let cursor, !cursor.isEmpty {
            query.append(URLQueryItem(name: "cursor", value: cursor))
        }
        return try await interactionRead(["activity"], query: query)
    }
}
