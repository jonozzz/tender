import CryptoKit
import Foundation
import Security

/// Server certificates the user chose to trust. Frigate serves port 8971 over https with a
/// certificate it makes itself, which no device trusts. The connect screen shows that
/// certificate's fingerprint and, once the user trusts it, the server keeps exactly that
/// certificate: its hosts are accepted with it and with nothing else, until the user trusts
/// another. Certificates the system trusts need nothing from here.
enum ServerTrust {
    /// A certificate a server presented that the system does not trust.
    struct Certificate: Equatable, Sendable {
        /// SHA-256 of the certificate (DER), lowercase hex without separators.
        let fingerprint: String
        /// Its name (common name), as the system summarises it.
        let name: String

        /// "AB:CD:…", as browsers show a fingerprint.
        var displayFingerprint: String {
            stride(from: 0, to: fingerprint.count, by: 2).map { i -> String in
                let start = fingerprint.index(fingerprint.startIndex, offsetBy: i)
                return fingerprint[start..<fingerprint.index(start, offsetBy: 2)].uppercased()
            }.joined(separator: ":")
        }
    }

    /// Host (lowercased) → the fingerprints trusted for it, for the saved servers.
    private static let byHost = Locked<[String: Set<String>]>([:])

    /// The last certificate each host presented that was not trusted, in this run: what the
    /// connect screen offers to trust, and how an error tells a certificate problem apart.
    private static let refused = Locked<[String: Certificate]>([:])

    /// Call when the servers change.
    static func update(servers: [ServerConfig]) -> Bool {
        var map: [String: Set<String>] = [:]
        for server in servers {
            guard let trusted = server.trustedCertificates, !trusted.isEmpty else { continue }
            for raw in [server.url, server.remoteURL] {
                guard let host = raw.flatMap(ServerConfig.normalizedURL)?.host?.lowercased() else { continue }
                map[host, default: []].formUnion(trusted)
            }
        }
        return byHost.withLock { old in
            defer { old = map }
            return old != map
        }
    }

    /// True when requests to `url` may meet a certificate trusted here, which AVFoundation
    /// cannot accept itself.
    static func applies(to url: URL) -> Bool {
        guard url.scheme?.lowercased() == "https", let host = url.host?.lowercased() else { return false }
        return byHost.withLock { $0[host] != nil }
    }

    /// The certificate `host` last presented that was not trusted, if any.
    static func refusedCertificate(host: String) -> Certificate? {
        refused.withLock { $0[host.lowercased()] }
    }

    /// True when `error` is a request to `url` that failed on a certificate the system does not trust.
    static func isUntrusted(_ error: Error, url: URL?) -> Bool {
        guard let host = url?.host ?? (error as? URLError)?.failingURL?.host else { return false }
        let code = (error as? URLError)?.code
        let tlsCodes: Set<URLError.Code> = [.serverCertificateUntrusted, .serverCertificateHasUnknownRoot,
                                            .serverCertificateHasBadDate, .serverCertificateNotYetValid,
                                            .secureConnectionFailed]
        guard let code, tlsCodes.contains(code) else { return false }
        return refusedCertificate(host: host) != nil
    }

    /// The answer to a server-trust challenge. `trusted`: the connect screen's choice for the
    /// hosts it tests; nil uses the saved servers'.
    static func answer(_ challenge: URLAuthenticationChallenge, trusted: Set<String>?) -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        guard let trust = challenge.protectionSpace.serverTrust else { return (.performDefaultHandling, nil) }
        let host = challenge.protectionSpace.host.lowercased()
        if SecTrustEvaluateWithError(trust, nil) {
            refused.withLock { $0[host] = nil }
            return (.performDefaultHandling, nil)
        }
        guard let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first else {
            return (.performDefaultHandling, nil)
        }
        let der = SecCertificateCopyData(leaf) as Data
        let fingerprint = SHA256.hash(data: der).map { String(format: "%02x", $0) }.joined()
        let accepted = trusted ?? byHost.withLock { $0[host] ?? [] }
        if accepted.contains(fingerprint) {
            refused.withLock { $0[host] = nil }
            return (.useCredential, URLCredential(trust: trust))
        }
        let name = SecCertificateCopySubjectSummary(leaf) as String? ?? host
        refused.withLock { $0[host] = Certificate(fingerprint: fingerprint, name: name) }
        return (.performDefaultHandling, nil)
    }
}
