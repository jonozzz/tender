import Foundation
import Security

/// One extra HTTP header for a server.
struct ProxyHeader: Codable, Hashable, Identifiable {
    var id = UUID()
    var name: String
    var value: String
}

/// Extra HTTP headers per server, for a proxy or tunnel in front of Frigate that lets a request
/// through only with them: Pangolin's header authentication (`Authorization: Basic …`), Cloudflare
/// Access service tokens (`CF-Access-Client-Id` and `CF-Access-Client-Secret`), and the like.
/// Kept in the Keychain next to the password, and sent with every request to that server's
/// addresses (its address and its remote address) and to no other host. Frigate itself reads
/// only a `Bearer` token from `Authorization`, so a proxy's `Basic` header does not get in its way.
enum ProxyHeaders {
    /// Headers the system sets itself, or that would break the connection or Frigate's sign-in.
    private static let reserved: Set<String> = [
        "host", "content-length", "content-type", "connection", "transfer-encoding", "upgrade", "cookie",
        "keep-alive", "te", "trailer", "expect", "proxy-connection",
        "sec-websocket-key", "sec-websocket-version", "sec-websocket-extensions", "sec-websocket-protocol",
    ]

    /// True for a name that can be sent: letters, digits and the few marks HTTP allows, and not one
    /// the system sets itself.
    static func isValidName(_ name: String) -> Bool {
        let allowed = CharacterSet(charactersIn: "!#$%&'*+-.^_`|~0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ")
        return !name.isEmpty && name.unicodeScalars.allSatisfy(allowed.contains) && !reserved.contains(name.lowercased())
    }

    /// True for a value without line breaks, which would end the header.
    static func isValidValue(_ value: String) -> Bool {
        !value.contains { $0 == "\n" || $0 == "\r" }
    }

    /// The headers as a request sends them; empty names are left out.
    static func dictionary(_ headers: [ProxyHeader]) -> [String: String] {
        var out: [String: String] = [:]
        for h in headers {
            let name = h.name.trimmingCharacters(in: .whitespaces)
            guard !name.isEmpty else { continue }
            out[name] = h.value.trimmingCharacters(in: .whitespaces)
        }
        return out
    }

    // MARK: Stored per server

    private static func account(_ id: UUID) -> String { id.uuidString + ".headers" }

    static func stored(for id: UUID) -> [ProxyHeader] {
        guard let data = Keychain.readData(account: account(id)) else { return [] }
        return (try? JSONDecoder().decode([ProxyHeader].self, from: data)) ?? []
    }

    /// An empty list removes them.
    static func save(_ headers: [ProxyHeader], for id: UUID) {
        let kept = headers.filter { !$0.name.trimmingCharacters(in: .whitespaces).isEmpty }
        guard !kept.isEmpty, let data = try? JSONEncoder().encode(kept) else { remove(for: id); return }
        // This device only, like the client certificate: not carried over in a backup.
        _ = Keychain.replace(data, account: account(id), accessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
    }

    static func remove(for id: UUID) {
        Keychain.delete(account: account(id))
    }

    // MARK: Which host gets which headers

    /// Host (lowercased) → headers, for the saved servers.
    private static let byHost = Locked<[String: [String: String]]>([:])

    /// Call when the servers change (`ClientCertificate.update` does).
    static func update(servers: [ServerConfig]) {
        var map: [String: [String: String]] = [:]
        for server in servers {
            let headers = dictionary(stored(for: server.id))
            guard !headers.isEmpty else { continue }
            for raw in [server.url, server.remoteURL] {
                guard let host = raw.flatMap(ServerConfig.normalizedURL)?.host?.lowercased() else { continue }
                map[host] = headers
            }
        }
        byHost.withLock { $0 = map }
    }

    /// The headers for requests to `host`: the connect screen's while it tests that host, else the saved server's.
    static func forHost(_ host: String?, choice: ClientCertificate.Choice? = nil) -> [String: String] {
        guard let host = host?.lowercased() else { return [:] }
        if let choice, choice.hosts.contains(host) { return choice.headers }
        return byHost.withLock { $0[host] } ?? [:]
    }

    static func forURL(_ url: URL?) -> [String: String] { forHost(url?.host) }

    /// True when requests to `url` carry extra headers.
    static func applies(to url: URL) -> Bool { !forURL(url).isEmpty }

    /// Adds the headers for the request's host. Ones the request sets itself stay as they are.
    static func apply(to request: inout URLRequest, choice: ClientCertificate.Choice? = nil) {
        for (name, value) in forHost(request.url?.host, choice: choice) where request.value(forHTTPHeaderField: name) == nil {
            request.setValue(value, forHTTPHeaderField: name)
        }
    }

    /// `request` with the headers for its host.
    static func applied(_ request: URLRequest) -> URLRequest {
        var copy = request
        apply(to: &copy)
        return copy
    }
}
