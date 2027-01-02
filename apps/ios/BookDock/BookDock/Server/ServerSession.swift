import Foundation
import Security

nonisolated struct ServerAccount: Codable, Equatable, Sendable {
    let instance: URL
    let id: String
}

struct ServerSession: Codable {
    let account: ServerAccount
    let token: String
    let expires: Date?

    private static let key: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "BookDock.server-session",
        kSecAttrAccount as String: "active"
    ]

    static func load() throws -> Self? {
        var query = key
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess else { throw NSError(domain: NSOSStatusErrorDomain, code: Int(status)) }
        guard let data = result as? Data else { throw CocoaError(.fileReadCorruptFile) }
        return try JSONDecoder().decode(Self.self, from: data)
    }

    func save() throws {
        let value = [kSecValueData as String: try JSONEncoder().encode(self)]
        let result = SecItemUpdate(Self.key as CFDictionary, value as CFDictionary)
        if result == errSecItemNotFound {
            var item = Self.key.merging(value) { _, new in new }
            item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            let inserted = SecItemAdd(item as CFDictionary, nil)
            guard inserted == errSecSuccess else { throw NSError(domain: NSOSStatusErrorDomain, code: Int(inserted)) }
        } else if result != errSecSuccess {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(result))
        }
    }

    static func clear() throws {
        let result = SecItemDelete(key as CFDictionary)
        guard result == errSecSuccess || result == errSecItemNotFound else { throw NSError(domain: NSOSStatusErrorDomain, code: Int(result)) }
    }
}
