import SwiftUI

struct ResourceOrderDraft {
    private var ids: [String]?
    private var scope: String?

    func arranged<Item: Identifiable>(_ items: [Item], scope: String) -> [Item] where Item.ID == String {
        guard self.scope == scope, let ids else { return items }
        let byID = Dictionary(items.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return Self.reordered(items.map(\.id), using: ids).compactMap { byID[$0] }
    }

    mutating func move(_ current: [String], from source: IndexSet, to destination: Int, scope: String) {
        var reordered = current
        reordered.move(fromOffsets: source, toOffset: destination)
        ids = reordered
        self.scope = scope
    }

    mutating func finish(_ current: [String], scope: String) -> [String]? {
        defer { self = Self() }
        guard self.scope == scope, let ids else { return nil }
        let reordered = Self.reordered(current, using: ids)
        return reordered == current ? nil : reordered
    }

    static func reordered(_ current: [String], using preference: [String]) -> [String] {
        var unplaced = Set(current)
        let ordered = preference.filter { unplaced.remove($0) != nil }
        let moved = Set(ordered)
        var remaining = ordered.makeIterator()
        return current.map { moved.contains($0) ? remaining.next() ?? $0 : $0 }
    }
}

@Observable
final class ReadingOrderSync {
    static let shared = ReadingOrderSync()
    private static let storageKey = "bookdock.reader.pendingOrders"

    private(set) var pending = UserDefaults.standard.dictionary(forKey: storageKey) as? [String: [String]] ?? [:]
    private(set) var errors: [String: String] = [:]
    private(set) var receipts: [String: Int] = [:]
    private var running: Set<String> = []
    @ObservationIgnored private var writers: [String: ([String]) async throws -> Void] = [:]
    @ObservationIgnored private var automaticRetry: [String: Retry] = [:]

    private struct Retry {
        let delay: Duration
        let after: ContinuousClock.Instant?
    }

    private init() {}

    static func key(_ scope: String, _ resource: String) -> String {
        scope + "." + resource
    }

    func enqueue(_ ids: [String], key: String, write: @escaping ([String]) async throws -> Void) {
        pending[key] = ids
        automaticRetry[key] = nil
        persist()
        retry(key, write: write)
    }

    func retry(_ key: String, write: @escaping ([String]) async throws -> Void) {
        start(key, manually: true, write: write)
    }

    func resume(on server: BookDockServer, immediately: Bool = false) {
        guard let account = server.account else { return }
        let scope = ReaderTheme.scope(for: account)
        func resume(_ resource: String, write: @escaping ([String]) async throws -> Void) {
            let key = Self.key(scope, resource)
            if let retry = automaticRetry[key] {
                guard let after = retry.after, immediately || .now >= after else { return }
            }
            start(key, manually: false, write: write)
        }
        resume("fonts") { try await server.updateReaderFontOrder($0, account: account) }
        for kind in ReaderThemeTransfer.kinds.keys {
            resume(kind) { try await server.updateThemeOrder(kind, ids: $0, account: account) }
        }
        for resource in [BookDockServer.RuleResource.toc, .replacements] {
            resume(resource.rawValue) { try await server.updateRuleOrder(resource, ids: $0, account: account) }
        }
    }

    private func start(_ key: String, manually: Bool, write: @escaping ([String]) async throws -> Void) {
        guard pending[key] != nil else { return }
        writers[key] = write
        guard running.insert(key).inserted else { return }
        if manually { errors[key] = nil }
        Task {
            defer {
                running.remove(key)
                writers[key] = nil
            }
            while let ids = pending[key], let writer = writers[key] {
                do {
                    try await writer(ids)
                    receipts[key, default: 0] += 1
                    errors[key] = nil
                    automaticRetry[key] = nil
                    if pending[key] == ids {
                        pending[key] = nil
                        persist()
                    }
                } catch {
                    if pending[key] != ids { continue }
                    let delay = min((automaticRetry[key]?.delay ?? .seconds(4)) * 2, .seconds(60))
                    let status = (error as? ServerError)?.httpStatus
                    let cancelled = error is CancellationError || (error as? URLError)?.code == .cancelled
                    if !cancelled { errors[key] = BookDockServer.userFacingMessage(for: error) }
                    let transient = BookDockServer.isTransportFailure(error) || cancelled
                        || status == 401 || status == 409 || status == 429 || (status ?? 0) >= 500
                    automaticRetry[key] = Retry(delay: delay, after: transient ? .now.advanced(by: delay) : nil)
                    return
                }
            }
        }
    }

    private func persist() {
        UserDefaults.standard.set(pending, forKey: Self.storageKey)
    }
}

struct ResourceOrderRetry: View {
    let orderKey: String
    let write: ([String]) async throws -> Void

    var body: some View {
        if let message = ReadingOrderSync.shared.errors[orderKey] {
            VStack(alignment: .leading, spacing: 4) {
                Button {
                    ReadingOrderSync.shared.retry(orderKey, write: write)
                } label: {
                    Label(bookDockText("重试同步排序"), systemImage: "arrow.clockwise")
                }
                Text(message).font(.footnote).foregroundStyle(.secondary)
            }
        }
    }
}

struct ResourceOrderEditButton: View {
    @Binding var editMode: EditMode
    let finish: () -> Void

    var body: some View {
        Button(bookDockText(editMode.isEditing ? "完成" : "编辑")) {
            if editMode.isEditing {
                editMode = .inactive
                finish()
            } else {
                editMode = .active
            }
        }
    }
}
