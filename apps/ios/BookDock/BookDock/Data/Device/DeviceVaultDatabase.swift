import Foundation
import SQLite3

nonisolated final class DeviceVaultDatabase: @unchecked Sendable {
    static let shared = DeviceVaultDatabase(root: .applicationSupportDirectory)

    struct ReadingRows {
        let state: Data
        let split: Bool
        var marks: [Data] = []
        var sessions: [Data] = []
    }

    private enum StorageError: LocalizedError {
        case sqlite(Int32)
        case unsupportedVersion(Int64)
        case importConflict

        var errorDescription: String? {
            switch self {
            case .sqlite:
                return bookDockText("无法访问本机书库数据库。请稍后重试。")
            case .unsupportedVersion:
                return bookDockText("本机书库由较新版本创建，请更新 BookDock。")
            case .importConflict:
                return bookDockText("无法保存导入书籍，请重新导入。")
            }
        }
    }

    let library: URL
    private let file: URL
    private let retiredRecordsDirectory: URL
    private let lock = NSLock()
    // Both the connection and import recovery state are confined to the lock.
    private var connection: Connection?
    private var needsImportRecovery = true

    init(root: URL) {
        library = root.appending(component: "Books", directoryHint: .isDirectory)
        file = root.appending(component: "DeviceVault.sqlite")
        retiredRecordsDirectory = root.appending(component: "ReadingRecords", directoryHint: .isDirectory)
    }

    func prepare() throws {
        try withConnection { _ in }
    }

    func bookDirectory(for id: UUID) -> URL {
        library.appending(component: id.uuidString, directoryHint: .isDirectory)
    }

    func stagingDirectory(for id: UUID) -> URL {
        library.appending(component: ".import-\(id.uuidString)", directoryHint: .isDirectory)
    }

    func book(_ id: UUID) throws -> DeviceBook {
        try withConnection { db in
            let rows = try db.query("SELECT payload FROM books WHERE id = ? AND pending_import = 0", [.text(id.uuidString)]) {
                try JSONDecoder().decode(DeviceBook.self, from: $0.blob(at: 0))
            }
            guard let book = rows.first else { throw CocoaError(.fileNoSuchFile) }
            return book
        }
    }

    func books(deleted: Bool, includeRemoved: Bool) throws -> [DeviceBook] {
        try withConnection { db in
            try db.query("""
                SELECT payload FROM books WHERE pending_import = 0
                AND ((removed = 0 AND trashed = ?) OR (removed = 1 AND ? = 1))
                """, [.integer(deleted ? 1 : 0), .integer(includeRemoved ? 1 : 0)]) {
                try JSONDecoder().decode(DeviceBook.self, from: $0.blob(at: 0))
            }
        }
    }

    func updateBook(_ book: DeviceBook) throws {
        let data = try JSONEncoder().encode(book)
        try withConnection { db in
            try db.run("""
                UPDATE books SET payload = ?, trashed = ?, removed = ?
                WHERE id = ? AND pending_import = 0
                """, bookValues(book, payload: data) + [.text(book.id.uuidString)])
            guard sqlite3_changes(db.handle) == 1 else { throw CocoaError(.fileNoSuchFile) }
            try? FileManager.default.removeItem(at: bookDirectory(for: book.id).appending(component: "book.json"))
        }
    }

    func publish(_ book: DeviceBook, stagedAt stage: URL) throws {
        let data = try JSONEncoder().encode(book)
        try withConnection { db in
            let destination = bookDirectory(for: book.id)
            guard stage.standardizedFileURL == stagingDirectory(for: book.id).standardizedFileURL,
                  !FileManager.default.fileExists(atPath: destination.path) else { throw StorageError.importConflict }
            try db.run("""
                INSERT INTO books (id, payload, trashed, removed, pending_import) VALUES (?, ?, ?, ?, 1)
                """, [.text(book.id.uuidString)] + bookValues(book, payload: data))
            needsImportRecovery = true
            do {
                try FileManager.default.moveItem(at: stage, to: destination)
            } catch {
                try db.run("DELETE FROM books WHERE id = ? AND pending_import = 1", [.text(book.id.uuidString)])
                throw error
            }
            try finishImport(book.id, in: db)
            needsImportRecovery = false
        }
    }

    func removeBook(_ id: UUID) throws {
        try withConnection { db in
            try db.run("DELETE FROM books WHERE id = ? AND pending_import = 0", [.text(id.uuidString)])
        }
    }

    func readCatalog() throws -> Data? {
        try withConnection { db in
            try db.query("SELECT payload FROM catalog WHERE id = 1") { $0.blob(at: 0) }.first
        }
    }

    func writeCatalog(_ data: Data) throws {
        try withConnection { db in
            try db.run("""
                INSERT INTO catalog (id, payload) VALUES (1, ?)
                ON CONFLICT(id) DO UPDATE SET payload = excluded.payload
                """, [.blob(data)])
            try? FileManager.default.removeItem(at: library.appending(component: ".catalog.json"))
        }
    }

    func readReading(_ id: UUID) throws -> ReadingRows? {
        try withConnection { db in
            let key = Binding.text(id.uuidString)
            guard var rows = try db.query("SELECT payload, split FROM reading_records WHERE book_id = ?", [key], row: {
                ReadingRows(state: $0.blob(at: 0), split: $0.integer(at: 1) == 1)
            }).first else { return nil }
            if rows.split {
                let items = try db.query("""
                    SELECT kind, payload FROM reading_items WHERE book_id = ? ORDER BY kind, ordinal
                    """, [key]) { ($0.integer(at: 0), $0.blob(at: 1)) }
                for (kind, data) in items {
                    if kind == ItemKind.mark.rawValue { rows.marks.append(data) }
                    else { rows.sessions.append(data) }
                }
            }
            return rows
        }
    }

    func writeReading(_ id: UUID, state: Data, marks: [Data]?, sessions: [Data]?) throws {
        try withConnection { db in
            try db.transaction {
                let key = Binding.text(id.uuidString)
                try db.run("""
                    INSERT INTO reading_records (book_id, payload, split) VALUES (?, ?, 1)
                    ON CONFLICT(book_id) DO UPDATE SET payload = excluded.payload, split = 1
                    """, [key, .blob(state)])
                if let marks { try writeItems(marks, kind: .mark, book: key, in: db) }
                if let sessions { try writeItems(sessions, kind: .session, book: key, in: db) }
            }
            removeRetiredReadingFile(id)
        }
    }

    func removeReading(_ id: UUID) throws {
        try withConnection { db in
            try db.run("DELETE FROM reading_records WHERE book_id = ?", [.text(id.uuidString)])
            removeRetiredReadingFile(id)
        }
    }

    private func removeRetiredReadingFile(_ id: UUID) {
        let file = retiredRecordsDirectory.appending(component: "reader.device.\(id.uuidString).json")
        try? FileManager.default.removeItem(at: file)
    }

    private enum ItemKind: Int64 { case mark, session }

    private func writeItems(_ values: [Data], kind: ItemKind, book: Binding, in db: Connection) throws {
        let key = [book, .integer(kind.rawValue)]
        try db.run("DELETE FROM reading_items WHERE book_id = ? AND kind = ?", key)
        try db.statement("INSERT INTO reading_items (book_id, kind, ordinal, payload) VALUES (?, ?, ?, ?)") { statement in
            for (index, data) in values.enumerated() {
                try statement.bind(key + [.integer(Int64(index)), .blob(data)])
                try statement.finish()
                try db.check(sqlite3_reset(statement.handle), expecting: SQLITE_OK)
            }
        }
    }

    private func bookValues(_ book: DeviceBook, payload: Data) -> [Binding] {
        [.blob(payload), .integer(book.deletedAt == nil ? 0 : 1), .integer(book.catalogRemoved == true ? 1 : 0)]
    }

    private func finishImport(_ id: UUID, in db: Connection) throws {
        try db.run("UPDATE books SET pending_import = 0 WHERE id = ?", [.text(id.uuidString)])
    }

    private func recoverImports(in db: Connection) throws {
        let pending = try db.query("SELECT id FROM books WHERE pending_import = 1") { statement in
            guard let id = UUID(uuidString: statement.text(at: 0)) else { throw CocoaError(.fileReadCorruptFile) }
            return id
        }
        for id in pending {
            let destination = bookDirectory(for: id)
            let stage = stagingDirectory(for: id)
            if !FileManager.default.fileExists(atPath: destination.path) {
                do {
                    try FileManager.default.moveItem(at: stage, to: destination)
                } catch let error as CocoaError where error.code == .fileNoSuchFile || error.code == .fileReadNoSuchFile {
                    if !FileManager.default.fileExists(atPath: stage.path) {
                        try db.run("DELETE FROM books WHERE id = ? AND pending_import = 1", [.text(id.uuidString)])
                        continue
                    }
                    throw error
                }
            }
            try finishImport(id, in: db)
        }
    }

    private func withConnection<Result>(_ work: (Connection) throws -> Result) throws -> Result {
        try lock.withLock {
            let db: Connection
            if let connection {
                db = connection
            } else {
                try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
                db = try Connection(file: file)
                try initializeSchema(db)
                connection = db
            }
            if needsImportRecovery {
                try recoverImports(in: db)
                needsImportRecovery = false
            }
            return try work(db)
        }
    }

    private func initializeSchema(_ db: Connection) throws {
        try db.transaction {
            let version = try db.query("PRAGMA user_version") { $0.integer(at: 0) }.first
            switch version {
            case 1: return
            case 0: break
            default: throw StorageError.unsupportedVersion(version ?? -1)
            }
            try db.execute("""
                CREATE TABLE books (
                    id TEXT PRIMARY KEY NOT NULL,
                    payload BLOB NOT NULL,
                    trashed INTEGER NOT NULL,
                    removed INTEGER NOT NULL,
                    pending_import INTEGER NOT NULL
                );
                CREATE TABLE catalog (
                    id INTEGER PRIMARY KEY CHECK (id = 1),
                    payload BLOB NOT NULL
                );
                CREATE TABLE reading_records (
                    book_id TEXT PRIMARY KEY NOT NULL,
                    payload BLOB NOT NULL,
                    split INTEGER NOT NULL CHECK (split IN (0, 1))
                );
                CREATE TABLE reading_items (
                    book_id TEXT NOT NULL REFERENCES reading_records(book_id) ON DELETE CASCADE,
                    kind INTEGER NOT NULL CHECK (kind IN (0, 1)),
                    ordinal INTEGER NOT NULL,
                    payload BLOB NOT NULL,
                    PRIMARY KEY (book_id, kind, ordinal)
                );
                PRAGMA user_version = 1;
                """)
        }
    }

    private enum Binding {
        case text(String), integer(Int64), blob(Data)
    }

    private final class Connection {
        let handle: OpaquePointer

        init(file: URL) throws {
            var handle: OpaquePointer?
            let result = sqlite3_open_v2(file.path, &handle, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE, nil)
            guard result == SQLITE_OK, let handle else {
                sqlite3_close(handle)
                throw StorageError.sqlite(result)
            }
            self.handle = handle
            try check(sqlite3_busy_timeout(handle, 5_000), expecting: SQLITE_OK)
            try execute("PRAGMA foreign_keys = ON")
        }

        deinit { sqlite3_close(handle) }

        func check(_ code: Int32, expecting expected: Int32) throws {
            guard code == expected else { throw StorageError.sqlite(code) }
        }

        func execute(_ sql: String) throws {
            try check(sqlite3_exec(handle, sql, nil, nil, nil), expecting: SQLITE_OK)
        }

        func transaction<Result>(_ work: () throws -> Result) throws -> Result {
            try execute("BEGIN IMMEDIATE")
            do {
                let value = try work()
                try execute("COMMIT")
                return value
            } catch {
                try? execute("ROLLBACK")
                throw error
            }
        }

        func statement<Result>(_ sql: String, work: (Statement) throws -> Result) throws -> Result {
            var handle: OpaquePointer?
            try check(sqlite3_prepare_v2(self.handle, sql, -1, &handle, nil), expecting: SQLITE_OK)
            guard let handle else { throw StorageError.sqlite(SQLITE_MISUSE) }
            defer { sqlite3_finalize(handle) }
            return try work(Statement(handle: handle))
        }

        func run(_ sql: String, _ bindings: [Binding]) throws {
            try statement(sql) {
                try $0.bind(bindings)
                try $0.finish()
            }
        }

        func query<Row>(_ sql: String, _ bindings: [Binding] = [], row: (Statement) throws -> Row) throws -> [Row] {
            try statement(sql) { statement in
                try statement.bind(bindings)
                var rows: [Row] = []
                var code = sqlite3_step(statement.handle)
                while code == SQLITE_ROW {
                    rows.append(try row(statement))
                    code = sqlite3_step(statement.handle)
                }
                try check(code, expecting: SQLITE_DONE)
                return rows
            }
        }
    }

    private struct Statement {
        private static let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
        let handle: OpaquePointer

        func bind(_ bindings: [Binding]) throws {
            for (index, binding) in bindings.enumerated() {
                let parameter = Int32(index + 1)
                let result: Int32
                switch binding {
                case .text(let value):
                    result = sqlite3_bind_text(handle, parameter, value, -1, Self.transient)
                case .integer(let value):
                    result = sqlite3_bind_int64(handle, parameter, value)
                case .blob(let value):
                    result = value.withUnsafeBytes { bytes in
                        guard !bytes.isEmpty else { return sqlite3_bind_zeroblob(handle, parameter, 0) }
                        return sqlite3_bind_blob64(handle, parameter, bytes.baseAddress, UInt64(bytes.count), Self.transient)
                    }
                }
                guard result == SQLITE_OK else { throw StorageError.sqlite(result) }
            }
        }

        func finish() throws {
            let code = sqlite3_step(handle)
            guard code == SQLITE_DONE else { throw StorageError.sqlite(code) }
        }

        func integer(at index: Int32) -> Int64 { sqlite3_column_int64(handle, index) }

        func text(at index: Int32) -> String {
            String(cString: sqlite3_column_text(handle, index))
        }

        func blob(at index: Int32) -> Data {
            guard let bytes = sqlite3_column_blob(handle, index) else { return Data() }
            return Data(bytes: bytes, count: Int(sqlite3_column_bytes(handle, index)))
        }
    }
}
