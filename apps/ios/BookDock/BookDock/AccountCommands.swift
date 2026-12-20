import Foundation
import UniformTypeIdentifiers

struct ProfileReadingSummary: Decodable, Sendable {
    let totalSeconds: Int
    let totalWordsRead: Int
    let totalBooks: Int
    let finishedBooks: Int
    let totalDays: Int
    let currentStreak: Int
    let longestStreak: Int

    private enum CodingKeys: String, CodingKey {
        case totalSeconds, totalWordsRead, totalBooks, finishedBooks, totalDays, currentStreak, longestStreak
    }

    init(
        totalSeconds: Int,
        totalWordsRead: Int,
        totalBooks: Int,
        finishedBooks: Int,
        totalDays: Int,
        currentStreak: Int,
        longestStreak: Int
    ) {
        self.totalSeconds = totalSeconds
        self.totalWordsRead = totalWordsRead
        self.totalBooks = totalBooks
        self.finishedBooks = finishedBooks
        self.totalDays = totalDays
        self.currentStreak = currentStreak
        self.longestStreak = longestStreak
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let rawSeconds = try c.decodeIfPresent(Double.self, forKey: .totalSeconds) ?? 0
        let rawWords = try c.decodeIfPresent(Double.self, forKey: .totalWordsRead) ?? 0
        totalSeconds = Int(rawSeconds.rounded())
        totalWordsRead = Int(rawWords.rounded())
        totalBooks = try c.decodeIfPresent(Int.self, forKey: .totalBooks) ?? 0
        finishedBooks = try c.decodeIfPresent(Int.self, forKey: .finishedBooks) ?? 0
        totalDays = try c.decodeIfPresent(Int.self, forKey: .totalDays) ?? 0
        currentStreak = try c.decodeIfPresent(Int.self, forKey: .currentStreak) ?? 0
        longestStreak = try c.decodeIfPresent(Int.self, forKey: .longestStreak) ?? 0
    }
}

struct ProfileReadingBook: Decodable, Identifiable, Sendable {
    let id: String
    let title: String
    let author: String?
    let format: String
    let coverKey: String?
    let progress: Double
}

struct ReaderProfile: Decodable {
    struct Author: Decodable, Sendable {
        let id: String
        let name: String
        let avatarKey: String?
        let bio: String?
        let createdAt: Int?
    }

    let author: Author
    let isOwner: Bool?
    let visibility: String?
    let showStats: Bool?
    let showShowcase: Bool?
    let showPublicActivity: Bool?
    let summary: ProfileReadingSummary?
    let currentlyReading: [ProfileReadingBook]?
    let reviews: InteractionPage<MyInstanceReview>?
}

struct AccountProfile: Decodable {
    struct Author: Decodable {
        let id: String
        let name: String
        let avatarKey: String?
        let bio: String?
        let createdAt: Int?
    }
    let author: Author
}

extension BookDockServer {
    func readerProfile(userID: String, page: Int = 1, pageSize: Int = 20) async throws -> ReaderProfile {
        guard account != nil else { throw ServerError.status(401) }
        let today = Self.localDateString(Date())
        return try await interactionRead(["reviews", "author", userID], query: [
            URLQueryItem(name: "profile", value: "1"),
            URLQueryItem(name: "page", value: String(page)),
            URLQueryItem(name: "pageSize", value: String(pageSize)),
            URLQueryItem(name: "today", value: today),
        ])
    }

    func accountProfile() async throws -> AccountProfile.Author {
        guard let account else { throw ServerError.status(401) }
        let profile: AccountProfile = try await interactionRead(["reviews", "author", account.id],
            query: [URLQueryItem(name: "profile", value: "1"), URLQueryItem(name: "pageSize", value: "1")])
        return profile.author
    }

    func updateProfile(username: String? = nil, bio: String? = nil) async throws -> Account {
        var fields: [String: Any] = [:]
        fields["username"] = username
        fields["bio"] = bio
        guard !fields.isEmpty else { throw ReaderServiceError.invalidInput }
        let result: Account = try await interactionWrite("PATCH", ["auth", "me"], fields)
        try acceptAccount(result)
        await MainActor.run { self.invalidateProfileCaches() }
        return result
    }

    func uploadAvatar(_ file: URL) async throws -> Account {
        let mime = UTType(filenameExtension: file.pathExtension)?.preferredMIMEType ?? "application/octet-stream"
        let result: Account = try await uploadCatalogForm(["avatars"], files: [CatalogUploadPart(name: "file", file: file, mime: mime)])
        try acceptAccount(result)
        await MainActor.run { self.invalidateProfileCaches() }
        return result
    }

    func deleteAvatar() async throws -> Account {
        try await interactionDelete(["avatars"])
        let result = try await currentAccount()
        await MainActor.run { self.invalidateProfileCaches() }
        return result
    }

    func avatarData(key: String, still: Bool = true) async throws -> Data {
        let parts = key.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
        guard parts.count == 2, parts[0].count == 2, !parts[1].isEmpty else { throw ReaderServiceError.invalidInput }
        var request = try request(["avatars"] + parts, query: [URLQueryItem(name: "size", value: still ? "static" : "original")])
        request.cachePolicy = .reloadIgnoringLocalCacheData
        let (data, response) = try await session.data(for: request)
        try check(response, data: data)
        return data
    }

    private static func localDateString(_ date: Date) -> String {
        let comps = Calendar.current.dateComponents([.year, .month, .day], from: date)
        let y = comps.year ?? 2026
        let m = comps.month ?? 1
        let d = comps.day ?? 1
        return String(format: "%04d-%02d-%02d", y, m, d)
    }
}
