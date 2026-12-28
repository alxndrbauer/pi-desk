import Foundation
import os
import Security

/// Wrapper around macOS Keychain for SSH passwords, key passphrases, sudo passwords,
/// and TOFU SSH host-key fingerprints.
enum KeychainStore {
    private static let logger = Logger(subsystem: "dev.pidesk.app", category: "KeychainStore")
    private static var service: String { AppEnvironment.keychainService }

    static func saveSecret(_ secret: String, for account: String) {
        guard let data = secret.data(using: .utf8) else { return }
        let baseQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]

        var addAttrs = baseQuery
        addAttrs[kSecValueData as String] = data
        addAttrs[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        var status = SecItemAdd(addAttrs as CFDictionary, nil)

        if status == errSecDuplicateItem {
            let updateAttrs: [String: Any] = [
                kSecValueData as String: data,
                kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly
            ]
            status = SecItemUpdate(baseQuery as CFDictionary, updateAttrs as CFDictionary)
            if status != errSecSuccess {
                SecItemDelete(baseQuery as CFDictionary)
                status = SecItemAdd(addAttrs as CFDictionary, nil)
            }
        }
        if status != errSecSuccess {
            logger.error("Failed to save Keychain item (OSStatus \(status))")
        }
    }

    static func loadSecret(for account: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func deleteSecret(for account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
    }
}
