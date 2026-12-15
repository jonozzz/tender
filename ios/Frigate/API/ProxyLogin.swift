import Foundation
import Security
import WebKit

/// Sign-in on the login page of a proxy in front of Frigate (Authentik, Authelia, oauth2-proxy,
/// Pomerium, Cloudflare Access): the page opens in the app (`ProxyLoginView`), and the cookies the
/// proxy sets for the server's address go into the app's cookie store, where every request, image,
/// video and web view of the app picks them up. Kept in the Keychain too, so a restart does not
/// sign out (the system drops cookies without an expiry date when the app quits).
enum ProxyLogin {
    /// Frigate's own sign-in cookie, which is not the proxy's.
    private static let frigateCookie = "frigate_token"

    private static func account(_ id: UUID) -> String { id.uuidString + ".proxyCookies" }

    /// The hosts (lowercased) of the server's addresses.
    static func hosts(_ server: ServerConfig) -> [String] {
        [server.url, server.remoteURL].compactMap { $0.flatMap(ServerConfig.normalizedURL)?.host?.lowercased() }
    }

    /// True when the cookie goes with requests to `host` (the cookie domain rules).
    static func matches(_ cookie: HTTPCookie, host: String) -> Bool {
        let domain = (cookie.domain.hasPrefix(".") ? String(cookie.domain.dropFirst()) : cookie.domain).lowercased()
        return host == domain || host.hasSuffix("." + domain)
    }

    private static func isLive(_ cookie: HTTPCookie) -> Bool {
        cookie.name != frigateCookie && (cookie.expiresDate.map { $0 > Date() } ?? true)
    }

    /// The proxy's cookies for `hosts` in the app's cookie store.
    static func cookies(hosts: [String]) -> [HTTPCookie] {
        (HTTPCookieStorage.shared.cookies ?? []).filter { c in isLive(c) && hosts.contains { matches(c, host: $0) } }
    }

    static func cookies(for server: ServerConfig) -> [HTTPCookie] { cookies(hosts: hosts(server)) }

    /// True when the app holds a sign-in for the server. Whether the proxy still takes it shows on
    /// the next request (`FrigateError.proxyLogin`).
    static func isSignedIn(_ server: ServerConfig) -> Bool {
        server.webLogin == true && !cookies(for: server).isEmpty
    }

    /// A Cookie header with the proxy's cookies, for the notification extension's requests.
    static func header(for server: ServerConfig) -> String? {
        guard server.webLogin == true else { return nil }
        let list = cookies(for: server)
        return list.isEmpty ? nil : list.map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
    }

    /// Takes the cookies a login page set for `hosts` from its web view into the app's store.
    static func adopt(_ cookies: [HTTPCookie], hosts: [String]) {
        for cookie in cookies where isLive(cookie) && hosts.contains(where: { matches(cookie, host: $0) }) {
            HTTPCookieStorage.shared.setCookie(cookie)
        }
    }

    /// Call when the servers change (`ClientCertificate.update` does).
    static func update(servers: [ServerConfig]) {
        restore(servers)
    }

    // MARK: Kept past a restart

    /// Saves the server's cookies as they are now (a proxy may have renewed them since the login).
    static func save(_ server: ServerConfig) {
        guard server.webLogin == true else { return }
        let list = cookies(for: server).compactMap { cookie -> [String: Any]? in
            guard let props = cookie.properties else { return nil }
            return Dictionary(uniqueKeysWithValues: props.map { ($0.key.rawValue, $0.value) })
        }
        guard !list.isEmpty, let data = try? PropertyListSerialization.data(fromPropertyList: list, format: .binary, options: 0) else { return }
        // This device only, like the password and the headers: not carried over in a backup.
        _ = Keychain.replace(data, account: account(server.id), accessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
    }

    static func saveAll(_ servers: [ServerConfig]) {
        for server in servers where server.webLogin == true { save(server) }
    }

    /// Puts saved cookies back in the app's store where it has none of that name: at launch, after
    /// the system dropped the ones without an expiry date.
    static func restore(_ servers: [ServerConfig]) {
        let present = Set((HTTPCookieStorage.shared.cookies ?? []).map { "\($0.domain)|\($0.path)|\($0.name)" })
        for server in servers where server.webLogin == true {
            guard let data = Keychain.readData(account: account(server.id)),
                  let list = try? PropertyListSerialization.propertyList(from: data, format: nil) as? [[String: Any]] else { continue }
            for props in list {
                let keyed = Dictionary(uniqueKeysWithValues: props.map { (HTTPCookiePropertyKey($0.key), $0.value) })
                guard let cookie = HTTPCookie(properties: keyed), isLive(cookie),
                      !present.contains("\(cookie.domain)|\(cookie.path)|\(cookie.name)") else { continue }
                HTTPCookieStorage.shared.setCookie(cookie)
            }
        }
    }

    // MARK: Signing out

    /// The login page's own store per server: the identity provider's session stays there, so
    /// signing in again is often one tap, and signing out forgets it too.
    @MainActor
    static func dataStore(for id: UUID) -> WKWebsiteDataStore { WKWebsiteDataStore(forIdentifier: id) }

    /// Forgets the sign-in: the proxy's cookies, the saved copy and the login page's store.
    @MainActor
    static func signOut(_ server: ServerConfig) async {
        for cookie in cookies(hosts: hosts(server)) { HTTPCookieStorage.shared.deleteCookie(cookie) }
        Keychain.delete(account: account(server.id))
        await clearStore(server.id)
    }

    /// Empties the login page's store. Not `WKWebsiteDataStore.remove(forIdentifier:)`: that
    /// crashes inside WebKit when no web view was opened since the app started.
    @MainActor
    static func clearStore(_ id: UUID) async {
        let store = dataStore(for: id)
        await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast)
    }
}
