import Foundation
import UniformTypeIdentifiers

struct AccountProfile: Decodable {
    struct Author: Decodable {
        let id: String
        let name: String
        let avatarKey: String?
        let bio: String?
    }
    let author: Author
}

extension BookDockServer {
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
        return result
    }

    func uploadAvatar(_ file: URL) async throws -> Account {
        let mime = UTType(filenameExtension: file.pathExtension)?.preferredMIMEType ?? "application/octet-stream"
        let result: Account = try await uploadCatalogForm(["avatars"], files: [CatalogUploadPart(name: "file", file: file, mime: mime)])
        try acceptAccount(result)
        return result
    }

    func deleteAvatar() async throws -> Account {
        try await interactionDelete(["avatars"])
        return try await currentAccount()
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
}
