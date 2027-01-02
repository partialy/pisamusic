import Foundation
import Security

/// 凭据与私钥按构建环境隔离保存在设备 Keychain，不进入偏好项、普通缓存或日志。
nonisolated struct CredentialVault: Sendable {
    let service: String

    init(environment: APIEnvironment) {
        service = "cn.partialy.PisaMusic.credentials.\(environment.rawValue)"
    }

    func load<Value: Decodable>(_ type: Value.Type, for name: String) throws -> Value? {
        var query = itemQuery(name)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = item as? Data else { throw APIError.storage }
        do { return try JSONDecoder().decode(type, from: data) }
        catch { throw APIError.storage }
    }

    func save<Value: Encodable>(_ value: Value, for name: String) throws {
        let data = try JSONEncoder().encode(value)
        let query = itemQuery(name)
        let changes = [kSecValueData as String: data]
        let updateStatus = SecItemUpdate(query as CFDictionary, changes as CFDictionary)
        if updateStatus == errSecSuccess { return }
        guard updateStatus == errSecItemNotFound else { throw APIError.storage }
        var item = query
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(item as CFDictionary, nil)
        if status == errSecDuplicateItem {
            guard SecItemUpdate(query as CFDictionary, changes as CFDictionary) == errSecSuccess else { throw APIError.storage }
        } else if status != errSecSuccess {
            throw APIError.storage
        }
    }

    func remove(_ name: String) throws {
        let status = SecItemDelete(itemQuery(name) as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw APIError.storage }
    }

    private func itemQuery(_ name: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: name,
            kSecAttrSynchronizable as String: false
        ]
    }
}
