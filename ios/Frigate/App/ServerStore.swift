import Foundation
import Security
import SwiftUI

/// A saved Frigate server. The password lives in the Keychain.
struct ServerConfig: Codable, Identifiable, Hashable {
    var id: UUID = UUID()
    var name: String
    var url: String
    var remoteURL: String?
    var username: String?
    /// Signs in at a proxy in front of Frigate (Authentik, nginx basic auth) instead of at Frigate:
    /// the username and password go with every request as `Authorization: Basic` (`ProxyHeaders`)
    /// and the app does not log in to Frigate itself.
    var basicAuth: Bool?
    /// Signs in on the login page of a proxy in front of Frigate (Authentik, Authelia, Cloudflare
    /// Access) in the app; its cookies go with every request (`ProxyLogin`) and the app does not log
    /// in to Frigate itself.
    var webLogin: Bool?
    var tintIndex: Int = 0
    /// SHA-256 fingerprints of the server certificates the user trusted for this server (`ServerTrust`).
    var trustedCertificates: [String]?

    /// The app logs in to Frigate itself, not at a proxy in front of it.
    var signsInAtFrigate: Bool { basicAuth != true }

    var initial: String { String(name.trimmingCharacters(in: .whitespaces).first ?? "F").uppercased() }
    var tint: Color { Theme.tint(tintIndex) }

    var password: String? {
        get { Keychain.read(account: id.uuidString) }
        nonmutating set {
            if let newValue, !newValue.isEmpty { Keychain.write(newValue, account: id.uuidString) }
            else { Keychain.delete(account: id.uuidString) }
        }
    }

    /// Display form of the URL without scheme.
    static func displayAddress(_ raw: String) -> String {
        raw.replacingOccurrences(of: "https://", with: "")
            .replacingOccurrences(of: "http://", with: "")
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
    }

    /// Accepts "host:port" or a full URL and returns a URL.
    /// The best guess; `ServerAddress` has the others to try.
    static func normalizedURL(_ raw: String) -> URL? {
        ServerAddress.candidates(raw).first
    }
}

enum Keychain {
    private static let service = "nl.wiebenieuwenhuis.frigate.servers"

    @discardableResult
    static func write(_ value: String, account: String, accessible: CFString = kSecAttrAccessibleAfterFirstUnlock) -> OSStatus {
        delete(account: account)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecValueData as String: Data(value.utf8),
            kSecAttrAccessible as String: accessible,
        ]
        return SecItemAdd(query as CFDictionary, nil)
    }

    /// Replaces the item in one step (or adds it), so a failure leaves the old value in place.
    static func replace(_ data: Data, account: String, accessible: CFString) -> OSStatus {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        let update: [String: Any] = [kSecValueData as String: data, kSecAttrAccessible as String: accessible]
        let status = SecItemUpdate(query as CFDictionary, update as CFDictionary)
        guard status == errSecItemNotFound else { return status }
        return SecItemAdd(query.merging(update) { $1 } as CFDictionary, nil)
    }

    static func readData(account: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var out: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess else { return nil }
        return out as? Data
    }

    static func read(account: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var out: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func delete(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
}
