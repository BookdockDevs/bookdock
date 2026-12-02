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

    func read(force: Bool = false, fetch: @escaping @MainActor () async throws -> Value) async throws -> Value {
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
