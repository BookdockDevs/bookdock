import Foundation
import JavaScriptCore

nonisolated final class NativeDomain: @unchecked Sendable {
    enum Failure: Error {
        case unavailable
        case invalidResult
    }

    struct Limits: Decodable {
        let legadoEntryBytes: Int
        let reviewTitle: Int
        let reviewBody: Int
        let transferImages: Int
        let transferImagesPerNote: Int
        let transferPayloadBytes: Int
    }

    static let shared = NativeDomain()
    static let limits: Limits = shared.required("limits")
    private let lock = NSLock()
    private var context: JSContext?

    func call<T: Decodable>(_ name: String, _ arguments: [Any] = []) throws -> T {
        try JSONDecoder().decode(T.self, from: callData(name, arguments))
    }

    func callData(_ name: String, _ arguments: [Any]) throws -> Data {
        lock.lock()
        defer { lock.unlock() }
        let context = try loadContext()
        context.exception = nil
        guard let domain = context.objectForKeyedSubscript("BookDockDomain"),
              let value = domain.invokeMethod(name, withArguments: arguments),
              context.exception == nil, !value.isUndefined,
              let json = context.objectForKeyedSubscript("JSON")?.invokeMethod("stringify", withArguments: [value]),
              !json.isUndefined, let encoded = json.toString() else {
            throw Failure.invalidResult
        }
        return Data(encoded.utf8)
    }

    func required<T: Decodable>(_ name: String, _ arguments: [Any] = []) -> T {
        do { return try call(name, arguments) }
        catch { preconditionFailure("Invalid bundled domain operation: \(name)") }
    }

    private func loadContext() throws -> JSContext {
        if let context { return context }
        guard let url = Bundle.main.url(forResource: "native-domain", withExtension: "js"),
              let context = JSContext() else { throw Failure.unavailable }
        context.evaluateScript(try String(contentsOf: url, encoding: .utf8), withSourceURL: url)
        guard context.exception == nil else { throw Failure.unavailable }
        self.context = context
        return context
    }
}
