import Foundation

@MainActor
final class SessionReadCache<Value: Sendable> {
    private let maxAge: Duration
    private var updatedAt: ContinuousClock.Instant?
    private var pending: Task<Value, Error>?
    private var generation = UUID()
    private(set) var value: Value?

    nonisolated init(maxAge: Duration) {
        self.maxAge = maxAge
    }

    @inline(never)
    deinit {}

    func invalidate(discard: Bool = false) {
        generation = UUID()
        pending?.cancel()
        pending = nil
        updatedAt = nil
        if discard { value = nil }
    }

    func store(_ value: Value) {
        invalidate()
        self.value = value
        updatedAt = .now
    }

    func read(force: Bool = false, fetch: @escaping @MainActor () async throws -> Value) async throws -> Value {
        if force, pending != nil { invalidate() }
        if pending == nil, !force, let value, let updatedAt, updatedAt.duration(to: .now) < maxAge {
            return value
        }

        let generation = self.generation
        let request: Task<Value, Error>
        if let pending {
            request = pending
        } else {
            request = Task {
                defer {
                    if self.generation == generation { self.pending = nil }
                }
                do {
                    let result = try await fetch()
                    try Task.checkCancellation()
                    guard self.generation == generation else { throw CancellationError() }
                    value = result
                    updatedAt = .now
                    return result
                } catch {
                    guard self.generation == generation else { throw CancellationError() }
                    if (error as? ServerError)?.deniesAccess == true {
                        value = nil
                        updatedAt = nil
                    }
                    throw error
                }
            }
            pending = request
        }
        let result = try await request.value
        guard self.generation == generation else { throw CancellationError() }
        return result
    }
}

/// Bounded per-key in-memory read cache for session-scoped resources (such as book details,
/// shared works, and review contexts). Coalesces concurrent reads, evicts oldest entries
/// beyond `limit`, and clears values on access-denied responses or session changes.
@MainActor
final class KeyedSessionCache<Key: Hashable, Value> {
    private struct Entry {
        var value: Value?
        var updatedAt: ContinuousClock.Instant?
        var pending: Task<Value, Error>?
        var generation = UUID()
    }

    private let maxAge: Duration
    private let limit: Int
    private var entries: [Key: Entry] = [:]
    private var order: [Key] = []

    nonisolated init(maxAge: Duration, limit: Int = 32) {
        self.maxAge = maxAge
        self.limit = max(1, limit)
    }

    // Work around the Swift optimizer crash in swiftlang/swift#90385.
    @inline(never)
    deinit {}

    func cachedValue(for key: Key) -> Value? {
        entries[key]?.value
    }

    func store(_ value: Value, for key: Key) {
        var entry = entries[key] ?? Entry()
        entry.generation = UUID()
        entry.pending?.cancel()
        entry.pending = nil
        entry.value = value
        entry.updatedAt = .now
        entries[key] = entry
        touch(key)
        evictIfNeeded()
    }

    func invalidate(for key: Key, discard: Bool = false) {
        guard var entry = entries[key] else { return }
        entry.generation = UUID()
        entry.pending?.cancel()
        entry.pending = nil
        entry.updatedAt = nil
        if discard {
            entries.removeValue(forKey: key)
            order.removeAll { $0 == key }
        } else {
            entries[key] = entry
        }
    }

    func invalidateAll(discard: Bool = false) {
        for key in Array(entries.keys) {
            invalidate(for: key, discard: discard)
        }
    }

    func read(for key: Key, force: Bool = false, fetch: @escaping @MainActor () async throws -> Value) async throws -> Value {
        if force, entries[key]?.pending != nil { invalidate(for: key) }
        if let entry = entries[key],
           entry.pending == nil,
           !force,
           let value = entry.value,
           let updatedAt = entry.updatedAt,
           updatedAt.duration(to: .now) < maxAge {
            touch(key)
            return value
        }

        var entry = entries[key] ?? Entry()
        let generation = entry.generation
        let request: Task<Value, Error>
        if let pending = entry.pending {
            request = pending
        } else {
            request = Task {
                defer {
                    if self.entries[key]?.generation == generation {
                        self.entries[key]?.pending = nil
                    }
                }
                do {
                    let result = try await fetch()
                    try Task.checkCancellation()
                    guard self.entries[key]?.generation == generation else { throw CancellationError() }
                    self.entries[key]?.value = result
                    self.entries[key]?.updatedAt = .now
                    self.touch(key)
                    self.evictIfNeeded()
                    return result
                } catch {
                    guard self.entries[key]?.generation == generation else { throw CancellationError() }
                    if let serverError = error as? ServerError,
                       serverError.deniesAccess || serverError.httpStatus == 404 {
                        self.entries.removeValue(forKey: key)
                        self.order.removeAll { $0 == key }
                    }
                    throw error
                }
            }
            entry.pending = request
            entries[key] = entry
            touch(key)
        }

        let result = try await request.value
        guard entries[key]?.generation == generation else { throw CancellationError() }
        return result
    }

    private func touch(_ key: Key) {
        order.removeAll { $0 == key }
        order.append(key)
    }

    private func evictIfNeeded() {
        while order.count > limit {
            let oldest = order.removeFirst()
            if entries[oldest]?.pending == nil {
                entries.removeValue(forKey: oldest)
            }
        }
    }
}
