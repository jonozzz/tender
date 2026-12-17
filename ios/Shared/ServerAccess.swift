import CryptoKit
import Foundation
import Security

/// What an extension needs to reach a Frigate server the way the app does: its addresses, the
/// sign-in cookie, a proxy's headers, a client certificate and the server certificates the user
/// trusted. Extensions run in their own process, without the app's Keychain items or its session
/// delegate.
protocol ServerAccess {
    /// The server's addresses, local first.
    var urls: [String] { get }
    /// Frigate's sign-in cookie, when the server has auth on.
    var authToken: String? { get }
    /// Extra headers for a proxy in front of the server, and its sign-in cookies.
    var headers: [String: String]? { get }
    var clientCertificate: Data? { get }
    var clientCertificatePassword: String? { get }
    /// SHA-256 fingerprints of the server certificates trusted in the app.
    var trustedCertificates: [String]? { get }
}

extension PushShared.Subscription: ServerAccess {}

/// A URL session for one server, tried address by address.
final class ServerSession: @unchecked Sendable {
    let session: URLSession
    private let urls: [String]

    init(_ server: ServerAccess, timeout: TimeInterval = 5) {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = timeout
        var headers = server.headers ?? [:]
        // Frigate's sign-in, next to a proxy's sign-in cookies from the app.
        if let token = server.authToken {
            headers["Cookie"] = [headers["Cookie"], "frigate_token=\(token)"].compactMap { $0 }.joined(separator: "; ")
        }
        if !headers.isEmpty { config.httpAdditionalHeaders = headers }
        session = URLSession(configuration: config, delegate: ServerTLSDelegate(server), delegateQueue: nil)
        urls = server.urls
    }

    deinit { session.finishTasksAndInvalidate() }

    /// From the first of the server's addresses that answers. Throws `ServerSession.Failure`.
    func data(_ path: String, query: [String: String] = [:]) async throws -> Data {
        var failure = Failure.unreachable
        for base in urls {
            try Task.checkCancellation()
            guard var url = URL(string: base) else { continue }
            url.append(path: path.hasPrefix("/") ? String(path.dropFirst()) : path)
            if !query.isEmpty {
                url.append(queryItems: query.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) })
            }
            do {
                let (data, response) = try await session.data(from: url)
                let status = (response as? HTTPURLResponse)?.statusCode ?? 0
                if status == 200 { return data }
                // The server answered: another address gives the same answer.
                if status == 401 || status == 403 { throw Failure.signIn }
                failure = .http(status)
            } catch let error as Failure {
                throw error
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                continue
            }
        }
        throw failure
    }

    enum Failure: Error, Equatable {
        /// No address answered.
        case unreachable
        /// The sign-in has run out: the app signs in again when it opens.
        case signIn
        case http(Int)
    }
}

/// Answers the TLS challenges the app answers for this server: its client certificate for a proxy
/// that asks for one (the app's `ClientCertificate`), and a server certificate the user trusted in
/// the app, such as the one Frigate makes itself for port 8971 (`ServerTrust`). Only for the
/// server's own addresses; everything else gets the system's handling.
final class ServerTLSDelegate: NSObject, URLSessionDelegate, @unchecked Sendable {
    private let certificate: Data?
    private let password: String?
    private let trusted: [String]
    private let hosts: Set<String>
    /// Read once, on the session's serial delegate queue.
    private lazy var identity: SecIdentity? = importIdentity()

    init(_ server: ServerAccess) {
        certificate = server.clientCertificate
        password = server.clientCertificatePassword
        trusted = server.trustedCertificates ?? []
        hosts = Set(server.urls.compactMap { URL(string: $0)?.host?.lowercased() })
    }

    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        let space = challenge.protectionSpace
        guard hosts.contains(space.host.lowercased()) else { return completionHandler(.performDefaultHandling, nil) }
        switch space.authenticationMethod {
        case NSURLAuthenticationMethodClientCertificate:
            guard let identity else { return completionHandler(.performDefaultHandling, nil) }
            completionHandler(.useCredential, URLCredential(identity: identity, certificates: nil, persistence: .forSession))
        case NSURLAuthenticationMethodServerTrust:
            if let trust = space.serverTrust, trusts(trust) {
                completionHandler(.useCredential, URLCredential(trust: trust))
            } else {
                completionHandler(.performDefaultHandling, nil)
            }
        default:
            completionHandler(.performDefaultHandling, nil)
        }
    }

    /// A certificate the system does not trust, but whose fingerprint the user trusted in the app.
    private func trusts(_ trust: SecTrust) -> Bool {
        guard !trusted.isEmpty, !SecTrustEvaluateWithError(trust, nil),
              let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first else { return false }
        let fingerprint = SHA256.hash(data: SecCertificateCopyData(leaf) as Data).map { String(format: "%02x", $0) }.joined()
        return trusted.contains(fingerprint)
    }

    private func importIdentity() -> SecIdentity? {
        guard let p12 = certificate else { return nil }
        var options: [String: Any] = [kSecImportExportPassphrase as String: password ?? ""]
        if #available(iOS 18.0, macCatalyst 18.0, *) { options[kSecImportToMemoryOnly as String] = true }
        var items: CFArray?
        guard SecPKCS12Import(p12 as CFData, options as CFDictionary, &items) == errSecSuccess,
              let ref = (items as? [[String: Any]])?.first?[kSecImportItemIdentity as String] else { return nil }
        return (ref as! SecIdentity)
    }
}

/// The servers and cameras the widgets can show, written by the app to the keychain it shares
/// with its extensions.
enum WidgetShared {
    private static let account = "widget-servers"

    struct Camera: Codable, Hashable {
        /// Frigate's name, as in the API.
        var name: String
        /// The name the app shows (Frigate's friendly name, or the name tidied up).
        var title: String
    }

    struct Server: Codable, Hashable, Identifiable, ServerAccess {
        var id: UUID
        var name: String
        var urls: [String]
        /// In the app's order, only those the user may see.
        var cameras: [Camera]
        var authToken: String?
        var headers: [String: String]?
        var clientCertificate: Data?
        var clientCertificatePassword: String?
        var trustedCertificates: [String]?
    }

    private static var query: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "nl.wiebenieuwenhuis.frigate.push",
            kSecAttrAccount as String: account,
            kSecAttrAccessGroup as String: PushShared.keychainGroup,
        ]
    }

    static func load() -> [Server] {
        var q = query
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return [] }
        return (try? JSONDecoder().decode([Server].self, from: data)) ?? []
    }

    /// Saves the servers; false when they were already saved this way.
    @discardableResult
    static func save(_ servers: [Server]) -> Bool {
        guard servers != load(), let data = try? JSONEncoder().encode(servers) else { return false }
        if servers.isEmpty {
            SecItemDelete(query as CFDictionary)
            return true
        }
        // Readable by the widgets after the first unlock, so they refresh on a locked phone.
        let update: [String: Any] = [kSecValueData as String: data,
                                     kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
        if SecItemUpdate(query as CFDictionary, update as CFDictionary) == errSecItemNotFound {
            SecItemAdd(query.merging(update) { $1 } as CFDictionary, nil)
        }
        return true
    }
}
