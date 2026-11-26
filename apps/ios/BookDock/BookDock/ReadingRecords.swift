import Foundation

struct ReaderAnchor: Codable, Equatable {
    let cfi: String
    var text: String? = nil
    var chapter: String? = nil
    var fraction: Double? = nil
}

struct ReaderProgress: Codable {
    struct PositionAnchor: Codable {
        let revisionId: String
        let cfi: String?
    }

    let locationAvailable: Bool?
    let progressRevisionId: String?
    let cfi: String?
    let contentCfi: String?
    let positionAnchor: PositionAnchor?
    let percent: Double?
    let fraction: Double?
    let updatedAt: Int?
}

enum ReaderMarkType: String, Codable {
    case bookmark, highlight, note

    var label: String {
        switch self {
        case .bookmark: return bookDockText("书签")
        case .highlight: return bookDockText("划线")
        case .note: return bookDockText("想法")
        }
    }
}

struct ReaderMark: Codable, Identifiable, Equatable {
    var id: String
    let type: ReaderMarkType
    let cfiRange: String?
    let cfiAnchor: String?
    var text: String
    var note: String?
    let chapter: String?
    let style: String
    let color: String
    let revisionId: String?
    let locationAvailable: Bool?

    func navigation(in revision: String) -> String? {
        guard locationAvailable != false, revisionId == nil || revisionId == revision else { return nil }
        return [cfiRange, cfiAnchor].compactMap { $0 }.first { $0.hasPrefix("epubcfi(") }
    }
}

enum ReaderReadStatus: String, Codable, CaseIterable {
    case wishlist, idle, reading, finished, abandoned

    var label: String {
        switch self {
        case .wishlist: return bookDockText("想读")
        case .idle: return bookDockText("闲置")
        case .reading: return bookDockText("在读")
        case .finished: return bookDockText("读完")
        case .abandoned: return bookDockText("弃读")
        }
    }
}

struct ReaderTime: Codable, Identifiable {
    let id: String
    let startedAt: Int?
    let endedAt: Int?
    let durationSeconds: Int
    let date: String
    var timezone: String? = nil
}

struct ReaderAppearance: Codable, Equatable {
    enum Palette: String, CaseIterable, Identifiable, Codable {
        case system, paper, cream, sepia, night
        var id: String { rawValue }
        var label: String {
            switch self {
            case .system: return bookDockText("跟随系统")
            case .paper: return bookDockText("白纸")
            case .cream: return bookDockText("米黄")
            case .sepia: return bookDockText("护眼")
            case .night: return bookDockText("夜间")
            }
        }

        init(from decoder: Decoder) throws {
            let raw = try decoder.singleValueContainer().decode(String.self)
            if raw == "dark" {
                self = .night
            } else {
                self = Palette(rawValue: raw) ?? .system
            }
        }
    }

    var fontSize = 18
    var lineHeight = 1.6
    var scrolling = false
    var palette: Palette = .system
    var systemDark = false
    var reduceMotion: Bool? = nil
    var marginalsVisible: Bool? = nil
    var overrides: Set<String>? = nil
}

struct ReaderDeviceRecords: Codable {
    var marks: [ReaderMark] = []
    var sessions: [ReaderTime] = []
    var status: ReaderReadStatus = .idle
    var lastReadAt: Int? = nil
    var fraction: Double? = nil

    mutating func putMark(_ mark: ReaderMark) {
        marks.removeAll {
            $0.id == mark.id || (mark.type != .note && $0.type == mark.type && $0.cfiRange == mark.cfiRange &&
                                  $0.revisionId == mark.revisionId)
        }
        marks.insert(mark, at: 0)
    }
}

struct DeviceReadingRecords {
    enum Change {
        case create(ReaderMark), edit(ReaderMark), delete(String), time(ReaderTime), status(ReaderReadStatus)
        case position(Double?)
    }

    let content: ReadingContent

    private func file() throws -> URL {
        guard case .device = content else { throw CocoaError(.fileWriteNoPermission) }
        return FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("ReadingRecords", isDirectory: true)
            .appendingPathComponent(content.bookKey + ".json")
    }

    func load() throws -> ReaderDeviceRecords {
        let url = try file()
        do { return try JSONDecoder().decode(ReaderDeviceRecords.self, from: Data(contentsOf: url)) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { return ReaderDeviceRecords() }
    }

    func remove() throws {
        let url = try file()
        if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
    }

    func apply(_ change: Change) throws -> ReaderDeviceRecords {
        let url = try file()
        guard case let .device(id, _) = content else { throw CocoaError(.fileWriteNoPermission) }
        let book = try DeviceLibrary.book(id)
        guard book.deletedAt == nil, book.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        var records = try load()
        switch change {
        case .create(let mark): records.putMark(mark)
        case .edit(let mark):
            if let index = records.marks.firstIndex(where: { $0.id == mark.id }) { records.marks[index] = mark }
        case .delete(let id): records.marks.removeAll { $0.id == id }
        case .time(let time): records.sessions.insert(time, at: 0)
        case .status(let status): records.status = status
        case .position(let fraction):
            if records.status == .idle || records.status == .wishlist { records.status = .reading }
            records.lastReadAt = Int(Date().timeIntervalSince1970 * 1000)
            if let fraction { records.fraction = fraction }
        }
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(records).write(to: url, options: .atomic)
        return records
    }
}
