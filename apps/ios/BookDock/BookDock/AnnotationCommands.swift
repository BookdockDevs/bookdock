import Foundation

struct AnnotationCommands {
    enum UndoAvailability {
        case afterDeletion, beforeSubmission
    }

    enum Deletion {
        case device(bookKey: String, revision: String, id: String)
        case queued(bookKey: String, revision: String, id: String)
    }

    let content: ReadingContent
    var remote: RemoteReadingStore? = nil

    func undoAvailability(for mark: ReaderMark) -> UndoAvailability {
        if case .server = content, mark.type == .note { return .beforeSubmission }
        return .afterDeletion
    }

    private func remoteStore() throws -> RemoteReadingStore {
        guard let remote, case let .server(instance, userID, _, _) = content,
              remote.account == ServerAccount(instance: instance, id: userID), remote.isActive else {
            throw ServerError.status(403)
        }
        return remote
    }

    func stageImage(_ file: URL) throws -> ReaderContentImage {
        switch content {
        case .device(let id, _):
            let book = try DeviceLibrary.book(id)
            guard book.deletedAt == nil, book.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        case .server:
            _ = try remoteStore()
        }
        return try ReadingImageStore(content: content).stage(file)
    }

    func imageData(_ image: ReaderContentImage, server: BookDockServer? = nil) async throws -> Data {
        if case .server = content {
            _ = try remoteStore()
            if image.url != nil {
                guard let server else { throw ServerError.status(401) }
                _ = try server.readingScope(content)
                return try await server.contentImageData(image)
            }
        }
        return try ReadingImageStore(content: content).read(image)
    }

    func discardStagedImage(_ image: ReaderContentImage) throws {
        guard image.url == nil else { throw ReaderServiceError.invalidInput }
        if case .server = content {
            try remoteStore().discardStagedImage(image, for: content)
        } else {
            let records = try DeviceReadingRecords(content: content).load()
            let marks = records.marks + (records.deletedMarks ?? [:]).values.map(\.mark)
            guard !marks.contains(where: { $0.images?.contains(where: { $0.id == image.id }) == true }) else {
                throw ReaderServiceError.unavailable
            }
            ReadingImageStore(content: content).remove(image)
        }
    }

    func saveIdea(_ mark: ReaderMark, creating: Bool, images: [ReaderContentImage]? = nil) throws {
        guard mark.type == .note else { throw ReaderServiceError.invalidInput }
        if case .server = content {
            try remoteStore().saveIdea(mark, creating: creating, images: images, for: content)
        } else {
            let device = DeviceReadingRecords(content: content)
            let current = try device.load().marks.first { $0.id == mark.id }
            guard creating == (current == nil) else { throw ReaderServiceError.unavailable }
            var value = mark
            value.images = images ?? current?.images
            guard value.note?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ||
                    value.images?.isEmpty == false else { throw ReaderServiceError.invalidInput }
            _ = try device.apply(creating ? .create(value) : .edit(value))
        }
    }

    func saveMark(_ mark: ReaderMark, creating: Bool, images: [ReaderContentImage]? = nil) throws {
        if mark.type == .note {
            try saveIdea(mark, creating: creating, images: images)
        } else {
            guard images == nil else { throw ReaderServiceError.invalidInput }
            if case .server = content {
                try remoteStore().enqueue(creating ? .create(mark) : .edit(mark), for: content)
            } else {
                _ = try DeviceReadingRecords(content: content).apply(creating ? .create(mark) : .edit(mark))
            }
        }
    }

    func delete(_ id: String) throws -> Deletion {
        if case .server = content {
            let receipt = try remoteStore().deleteAnnotation(id, for: content)
            return .queued(bookKey: content.bookKey, revision: content.revisionID, id: receipt)
        }
        let receipt = UUID().uuidString
        _ = try DeviceReadingRecords(content: content).apply(.deleteWithUndo(markID: id, receiptID: receipt))
        return .device(bookKey: content.bookKey, revision: content.revisionID, id: receipt)
    }

    func undo(_ deletion: Deletion) throws {
        switch deletion {
        case let .device(key, revision, id):
            guard case .device = content, key == content.bookKey, revision == content.revisionID else {
                throw ReaderServiceError.unavailable
            }
            _ = try DeviceReadingRecords(content: content).apply(.undoMark(id))
        case let .queued(key, revision, id):
            guard key == content.bookKey, revision == content.revisionID else { throw ReaderServiceError.unavailable }
            try remoteStore().undoAnnotationDeletion(id, for: content)
        }
    }
}
