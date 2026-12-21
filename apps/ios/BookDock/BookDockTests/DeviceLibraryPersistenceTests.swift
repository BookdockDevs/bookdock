import Foundation
import SQLite3
import XCTest

@testable import BookDock

final class DeviceLibraryPersistenceTests: XCTestCase {
    @MainActor
    func testUpdatingMigratedBookKeepsItsReadingHistory() async throws {
        let legacyRecords = """
        {
            "status": "reading",
            "fraction": 0.25,
            "marks": [{
                "id": "legacy-note",
                "type": "note",
                "cfiRange": "epubcfi(/6/2!/4/2,/1:0,/1:5)",
                "text": "An excerpt",
                "note": "Original note",
                "style": "background",
                "color": "yellow",
                "createdAt": 1735689600000
            }],
            "sessions": [{
                "id": "legacy-session",
                "durationSeconds": 90,
                "date": "2025-01-01"
            }],
            "rounds": [{
                "status": "finished",
                "endedAt": 1735689690000
            }],
            "mountedArchiveDurations": {"old-archive": 120}
        }
        """

        try withVault { root, database in
            let id = try publishBook(in: database)
            try seedMigratedRecord(Data(legacyRecords.utf8), for: id, under: root)
            try database.writeCatalog(Data("""
            {
                "organization":{"version":3,"shelves":[],"valueState":[]},
                "membership":{"\(id.uuidString)":{"categoryPath":["Fiction"],"tags":["Sample"]}}
            }
            """.utf8))
            let trashed = try publishBook(in: database, deletedAt: 1_735_689_600_000)

            var book = try DeviceLibrary.book(id, database: database)
            XCTAssertEqual(book.content.revisionID, "initial")
            XCTAssertEqual(try DeviceBook.list(database: database).map(\.id), [id])
            XCTAssertEqual(try DeviceBook.list(deleted: true, database: database).map(\.id), [trashed])
            let catalog = try DeviceCatalogStore(database: database).load()
            XCTAssertEqual(catalog.organization.version, 3)
            XCTAssertEqual(catalog.membership[id.uuidString]?.categoryPath, ["Fiction"])
            XCTAssertEqual(catalog.membership[id.uuidString]?.tags, ["Sample"])

            book.title = "Updated title"
            book.authors = ["Example Author"]
            try DeviceLibrary.save(book, database: database)

            let store = DeviceReadingRecords(content: book.content, database: database)
            let legacy = try store.load()
            XCTAssertEqual(legacy.fraction, 0.25)
            var note = try XCTUnwrap(legacy.marks.first)
            XCTAssertEqual(note.note, "Original note")
            note.note = "Revised note"
            _ = try store.apply(.edit(note))
            _ = try store.apply(.position(0.5))

            let reopenedDatabase = DeviceVaultDatabase(root: root)
            let reloadedBook = try DeviceLibrary.book(id, database: reopenedDatabase)
            XCTAssertEqual(reloadedBook.title, "Updated title")
            XCTAssertEqual(reloadedBook.authors, ["Example Author"])
            XCTAssertEqual(reloadedBook.fileName, "sample.epub")
            XCTAssertEqual(try DeviceCatalogStore(database: reopenedDatabase).load().membership[id.uuidString]?.tags, ["Sample"])
            let reopened = try DeviceReadingRecords(content: reloadedBook.content, database: reopenedDatabase).load()
            XCTAssertEqual(reopened.fraction, 0.5)
            XCTAssertEqual(reopened.status, .reading)
            XCTAssertEqual(reopened.marks.map(\.id), ["legacy-note"])
            XCTAssertEqual(reopened.marks.first?.note, "Revised note")
            XCTAssertEqual(reopened.marks.first?.createdAt, 1_735_689_600_000)
            XCTAssertEqual(reopened.marks.first?.navigation(in: "initial"), "epubcfi(/6/2!/4/2,/1:0,/1:5)")
            XCTAssertEqual(reopened.sessions.map(\.id), ["legacy-session"])
            XCTAssertEqual(reopened.sessions.first?.durationSeconds, 90)
            XCTAssertEqual(reopened.completions?.map(\.completedAt), [1_735_689_690_000])
            XCTAssertEqual(reopened.undatedSeconds, 120)
        }
    }

    @MainActor
    func testProgressWriteLeavesUnreadableRecordsIntact() async throws {
        try withVault { root, database in
            let id = try publishBook(in: database)
            let unreadableRecords = Data()
            try seedMigratedRecord(unreadableRecords, for: id, under: root)
            let book = try DeviceLibrary.book(id, database: database)
            let store = DeviceReadingRecords(content: book.content, database: database)
            XCTAssertThrowsError(try store.apply(.position(0.5))) { error in
                XCTAssertTrue(error is DecodingError)
            }
            XCTAssertEqual(try database.readReading(id)?.state, unreadableRecords)
        }
    }

    @MainActor
    func testFreshDatabaseIgnoresLeftoverJSON() async throws {
        try withVault { _, database in
            let directory = database.bookDirectory(for: UUID())
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            let oldFile = directory.appending(component: "book.json")
            let unreadableBook = Data("{".utf8)
            try unreadableBook.write(to: oldFile)

            XCTAssertTrue(try DeviceBook.list(database: database).isEmpty)
            XCTAssertEqual(try Data(contentsOf: oldFile), unreadableBook)
        }
    }

    @MainActor
    func testInterruptedImportFinishesPublishingOnReopen() async throws {
        try withVault { root, database in
            let book = DeviceBook(id: UUID(), title: "Imported book", fileName: "sample.epub", format: "epub")
            let stage = database.stagingDirectory(for: book.id)
            let destination = database.bookDirectory(for: book.id)
            try FileManager.default.createDirectory(at: stage, withIntermediateDirectories: true)
            let publication = Data("publication".utf8)
            try publication.write(to: stage.appending(component: "book.epub"))

            try database.publish(book, stagedAt: stage)
            XCTAssertEqual(try DeviceBook.list(database: database).map(\.id), [book.id])
            XCTAssertFalse(FileManager.default.fileExists(atPath: destination.appending(component: "book.json").path))

            // Recreate the durable intent and staging folder as if the app quit before moving the files.
            try executeSQL("UPDATE books SET pending_import = 1", under: root)
            try FileManager.default.moveItem(at: destination, to: stage)

            let reopened = DeviceVaultDatabase(root: root)
            XCTAssertEqual(try DeviceBook.list(database: reopened).map(\.id), [book.id])
            XCTAssertEqual(try Data(contentsOf: destination.appending(component: "book.epub")), publication)
            XCTAssertFalse(FileManager.default.fileExists(atPath: stage.path))
        }
    }

    @MainActor
    private func withVault(run: (URL, DeviceVaultDatabase) throws -> Void) throws {
        let root = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: false)
        defer { try? FileManager.default.removeItem(at: root) }
        try run(root, DeviceVaultDatabase(root: root))
    }

    private func publishBook(in database: DeviceVaultDatabase, deletedAt: Int? = nil) throws -> UUID {
        let book = DeviceBook(id: UUID(), title: "Sample book", fileName: "sample.epub", format: "epub", deletedAt: deletedAt)
        let stage = database.stagingDirectory(for: book.id)
        try FileManager.default.createDirectory(at: stage, withIntermediateDirectories: true)
        try Data("publication".utf8).write(to: stage.appending(component: "book.epub"))
        try database.publish(book, stagedAt: stage)
        return book.id
    }

    private func seedMigratedRecord(_ data: Data, for id: UUID, under root: URL) throws {
        let hex = data.map { String(format: "%02x", $0) }.joined()
        try executeSQL("""
            INSERT INTO reading_records (book_id, payload, split) VALUES ('\(id.uuidString)', X'\(hex)', 0)
            """, under: root)
    }

    private func executeSQL(_ sql: String, under root: URL) throws {
        var handle: OpaquePointer?
        defer { sqlite3_close(handle) }
        let file = root.appending(component: "DeviceVault.sqlite")
        guard sqlite3_open_v2(file.path, &handle, SQLITE_OPEN_READWRITE, nil) == SQLITE_OK,
              sqlite3_exec(handle, sql, nil, nil, nil) == SQLITE_OK else {
            XCTFail("Could not update the SQLite fixture")
            throw CocoaError(.fileWriteUnknown)
        }
    }
}
