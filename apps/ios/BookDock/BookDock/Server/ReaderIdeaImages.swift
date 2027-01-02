import Foundation
import ImageIO
import UniformTypeIdentifiers

nonisolated struct ReaderContentImage: Codable, Equatable, Hashable, Identifiable, Sendable {
    static let maxBytes = 5 * 1024 * 1024
    static let maxIdeaCount = 20
    let id: String
    let kind: String
    let name: String
    let mimeType: String
    let size: Int
    let url: String?
}

struct IdeaImageAssociation: Codable {
    let files: [ReaderContentImage]
    let draftID: String?
}

struct ReadingImageStore {
    let content: ReadingContent

    var directory: URL {
        .applicationSupportDirectory.appending(path: "ReadingImages", directoryHint: .isDirectory)
            .appending(path: content.bookKey, directoryHint: .isDirectory)
    }

    func stage(_ source: URL) throws -> ReaderContentImage {
        let scoped = source.startAccessingSecurityScopedResource()
        defer { if scoped { source.stopAccessingSecurityScopedResource() } }
        let handle = try FileHandle(forReadingFrom: source)
        defer { try? handle.close() }
        let data = try handle.read(upToCount: ReaderContentImage.maxBytes + 1) ?? Data()
        guard !data.isEmpty, data.count <= ReaderContentImage.maxBytes else { throw PublicationError.size }
        guard let image = CGImageSourceCreateWithData(data as CFData, nil),
              CGImageSourceGetCount(image) == 1,
              let typeID = CGImageSourceGetType(image),
              let type = UTType(typeID as String), [.jpeg, .png, .webP].contains(type),
              let mime = type.preferredMIMEType,
              let attributes = CGImageSourceCopyPropertiesAtIndex(image, 0, nil) as NSDictionary?,
              let width = attributes[kCGImagePropertyPixelWidth] as? Int,
              let height = attributes[kCGImagePropertyPixelHeight] as? Int,
              width > 0, height > 0, width <= 40_000_000 / height,
              CGImageSourceCreateThumbnailAtIndex(image, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: 64
              ] as CFDictionary) != nil,
              CGImageSourceGetStatusAtIndex(image, 0) == .statusComplete else {
            throw ReaderServiceError.invalidInput
        }
        let staged = ReaderContentImage(id: UUID().uuidString, kind: "image", name: source.lastPathComponent,
                                       mimeType: mime, size: data.count, url: nil)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try data.write(to: file(staged), options: .atomic)
        return staged
    }

    func file(_ image: ReaderContentImage) throws -> URL {
        guard image.kind == "image", image.url == nil, let id = UUID(uuidString: image.id) else {
            throw ReaderServiceError.invalidInput
        }
        return directory.appending(component: id.uuidString)
    }

    func read(_ image: ReaderContentImage) throws -> Data {
        let data = try Data(contentsOf: file(image))
        guard data.count == image.size, data.count <= ReaderContentImage.maxBytes else { throw ReaderServiceError.invalidInput }
        return data
    }

    func remove(_ image: ReaderContentImage) {
        if let file = try? file(image) { try? FileManager.default.removeItem(at: file) }
    }
}

extension BookDockServer {
    enum ContentDraftDomain: String {
        case idea, review
    }

    func uploadContentImage(_ file: URL, name: String, mime: String, draftID: String,
                            domain: ContentDraftDomain, bookVersionID: String, targetID: String?) async throws -> ReaderContentImage {
        var query = [URLQueryItem(name: "domain", value: domain.rawValue),
                     URLQueryItem(name: "kind", value: "image"), URLQueryItem(name: "draftId", value: draftID),
                     URLQueryItem(name: "bookVersionId", value: bookVersionID)]
        if let targetID { query.append(URLQueryItem(name: "targetId", value: targetID)) }
        return try await uploadCatalogForm(["content-files"], query: query,
            files: [CatalogUploadPart(name: "file", file: file, mime: mime, filename: name)])
    }

    func cancelContentDraft(_ id: String) async throws { try await interactionDelete(["content-files", "drafts", id]) }

    func contentImageData(_ image: ReaderContentImage) async throws -> Data {
        guard account != nil else { throw ServerError.status(401) }
        guard image.kind == "image", image.url == "/api/v1/content-files/\(image.id)" else { throw ReaderServiceError.invalidInput }
        return try await contentImageData(id: image.id)
    }

    func contentImageData(id: String) async throws -> Data {
        guard let account else { throw ServerError.status(401) }
        guard id.range(of: #"^cfile_[A-Za-z0-9_-]{21}$"#, options: .regularExpression) != nil else {
            throw ReaderServiceError.invalidInput
        }
        let (data, response) = try await session.data(for: request(["content-files", id]))
        try check(response, data: data)
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        guard data.count <= ReaderContentImage.maxBytes else { throw PublicationError.size }
        return data
    }
}
