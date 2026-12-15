import CryptoKit
import Security
import UIKit
import UniformTypeIdentifiers
import UserNotifications

/// Decrypts a Frigate notification that came through the Tender relay, writes its text in the
/// user's language from the review, groups it per camera, replaces an earlier notification of the
/// same review, and adds the thumbnail.
final class NotificationService: UNNotificationServiceExtension {
    private var contentHandler: ((UNNotificationContent) -> Void)?
    private var content: UNMutableNotificationContent?
    private var task: Task<Void, Never>?

    override func didReceive(_ request: UNNotificationRequest, withContentHandler contentHandler: @escaping (UNNotificationContent) -> Void) {
        self.contentHandler = contentHandler
        let content = (request.content.mutableCopy() as? UNMutableNotificationContent) ?? UNMutableNotificationContent()
        self.content = content
        // The sound chosen in the app's push settings; an update of the same review stays quiet.
        content.sound = switch PushShared.sound {
        case .standard: .default
        case .none: nil
        case let sound: sound.file.map { UNNotificationSound(named: UNNotificationSoundName($0)) }
        }
        let info = request.content.userInfo
        let subs = PushShared.load()
        guard let id = info["s"] as? String, let encoded = info["p"] as? String, let body = Data(base64Encoded: encoded),
              let sub = subs.first(where: { $0.id == id }),
              let key = try? P256.KeyAgreement.PrivateKey(rawRepresentation: sub.privateKey),
              let plain = try? WebPushDecryption.decrypt(body, privateKey: key, auth: sub.auth),
              let message = try? JSONDecoder().decode(PushShared.Message.self, from: plain)
        else {
            // The fallback text the relay sent.
            contentHandler(content)
            return
        }

        // Frigate's own text, until the review gives a better one.
        content.title = message.title ?? ""
        content.body = message.message ?? ""
        if subs.count > 1 { content.subtitle = sub.serverName }
        let reviewID = message.id.flatMap { $0.isEmpty ? nil : $0 }
        let isReview = reviewID != nil && message.type != "test"
        let camera = message.image.flatMap { Self.camera(fromThumbnail: $0, reviewID: reviewID) }
        content.threadIdentifier = sub.serverID.uuidString + (camera.map { "/" + $0 } ?? "")
        var link = URLComponents()
        link.scheme = "frigate"
        if isReview, let reviewID {
            link.host = "event"
            link.path = "/" + reviewID
        } else {
            link.host = "review"
        }
        link.queryItems = [URLQueryItem(name: "server", value: sub.serverName)]
        var userInfo: [String: Any] = ["url": link.url?.absoluteString ?? "frigate://review"]
        if isReview, let reviewID {
            userInfo["review"] = sub.serverID.uuidString + "/" + reviewID
            // "Mark reviewed" as on Frigate's own notifications, and for admins its camera menu's pause.
            userInfo["server"] = sub.serverID.uuidString
            content.categoryIdentifier = PushShared.reviewCategory
            if let camera {
                userInfo["camera"] = camera
                if sub.canPause == true { content.categoryIdentifier = PushShared.pauseCategory }
            }
        }
        content.userInfo = userInfo

        task = Task { [weak self] in
            let session = Self.session(sub)
            defer { session.finishTasksAndInvalidate() }
            if isReview, let reviewID {
                await Self.replaceEarlier(content)
                if let review = await Self.review(reviewID, sub: sub, session: session) {
                    Self.describe(review, sub: sub, into: content)
                }
            }
            if let image = message.image, !image.isEmpty, !Task.isCancelled,
               let attachment = await Self.thumbnail(path: image, sub: sub, session: session) {
                content.attachments = [attachment]
            }
            self?.finish()
        }
    }

    override func serviceExtensionTimeWillExpire() {
        task?.cancel()
        finish()
    }

    private func finish() {
        guard let handler = contentHandler, let content else { return }
        contentHandler = nil
        handler(content)
    }

    // MARK: Text

    /// Camera and what it saw, like Review: "Voordeur" / "Persoon (Alice) · Oprit". A GenAI
    /// title keeps Frigate's own text, which already is that summary.
    private static func describe(_ review: [String: Any], sub: PushShared.Subscription, into content: UNMutableNotificationContent) {
        let data = review["data"] as? [String: Any] ?? [:]
        if let metadata = data["metadata"] as? [String: Any], let title = metadata["title"] as? String, !title.isEmpty { return }
        guard let camera = review["camera"] as? String else { return }
        let strings = { (key: String) in (data[key] as? [Any] ?? []).compactMap { $0 as? String } }
        let labels = unique(strings("objects").map { $0.replacingOccurrences(of: "-verified", with: "") } + strings("audio"))
        var text = labels.map(FrigateNames.label).joined(separator: ", ")
        if text.isEmpty { text = (review["severity"] as? String) == "detection" ? String(localized: "Detection") : String(localized: "Alert") }
        let subLabels = unique(strings("sub_labels"))
        if !subLabels.isEmpty { text += " (\(subLabels.joined(separator: ", ")))" }
        let zones = unique(strings("zones")).map(FrigateNames.pretty)
        if !zones.isEmpty { text += " · " + zones.joined(separator: ", ") }
        content.title = sub.cameraNames?[camera] ?? FrigateNames.pretty(camera)
        content.body = text
    }

    private static func unique(_ values: [String]) -> [String] {
        var seen = Set<String>()
        return values.filter { !$0.isEmpty && seen.insert($0).inserted }
    }

    /// The camera from Frigate's thumbnail path: ".../review/thumb-<camera>-<review id>.webp".
    private static func camera(fromThumbnail path: String, reviewID: String?) -> String? {
        let file = (path as NSString).lastPathComponent
        guard file.hasPrefix("thumb-") else { return nil }
        var name = String(file.dropFirst("thumb-".count))
        name = (name as NSString).deletingPathExtension
        if let reviewID, name.hasSuffix("-" + reviewID) { name = String(name.dropLast(reviewID.count + 1)) }
        return name.isEmpty ? nil : name
    }

    /// Frigate sends a notification again when a review changes (more objects, a zone, a GenAI
    /// summary): the new one takes the old one's place, quietly.
    private static func replaceEarlier(_ content: UNMutableNotificationContent) async {
        guard let review = content.userInfo["review"] as? String else { return }
        let center = UNUserNotificationCenter.current()
        let earlier = await center.deliveredNotifications()
            .filter { $0.request.content.userInfo["review"] as? String == review }
            .map(\.request.identifier)
        guard !earlier.isEmpty else { return }
        center.removeDeliveredNotifications(withIdentifiers: earlier)
        content.sound = nil
    }

    // MARK: Frigate

    private static func session(_ sub: PushShared.Subscription) -> URLSession {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 5
        var headers = sub.headers ?? [:]
        // Frigate's sign-in, next to a proxy's sign-in cookies from the app.
        if let token = sub.authToken { headers["Cookie"] = [headers["Cookie"], "frigate_token=\(token)"].compactMap { $0 }.joined(separator: "; ") }
        if !headers.isEmpty { config.httpAdditionalHeaders = headers }
        return URLSession(configuration: config, delegate: TLSDelegate(sub), delegateQueue: nil)
    }

    /// From the first of the server's addresses that answers.
    private static func fetch(_ path: String, sub: PushShared.Subscription, session: URLSession) async -> Data? {
        for base in sub.urls {
            guard !Task.isCancelled, var url = URL(string: base) else { continue }
            url.append(path: path.hasPrefix("/") ? String(path.dropFirst()) : path)
            if let (data, response) = try? await session.data(from: url), (response as? HTTPURLResponse)?.statusCode == 200 {
                return data
            }
        }
        return nil
    }

    private static func review(_ id: String, sub: PushShared.Subscription, session: URLSession) async -> [String: Any]? {
        guard let data = await fetch("api/review/\(id)", sub: sub, session: session) else { return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }

    /// As JPEG: notifications show no WebP.
    private static func thumbnail(path: String, sub: PushShared.Subscription, session: URLSession) async -> UNNotificationAttachment? {
        guard let data = await fetch(path, sub: sub, session: session),
              let jpeg = UIImage(data: data)?.jpegData(compressionQuality: 0.85) else { return nil }
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".jpg")
        guard (try? jpeg.write(to: file)) != nil else { return nil }
        return try? UNNotificationAttachment(identifier: "thumbnail", url: file,
                                             options: [UNNotificationAttachmentOptionsTypeHintKey: UTType.jpeg.identifier])
    }
}

/// Answers the TLS challenges the app answers for this server: its client certificate for a proxy
/// that asks for one (the app's `ClientCertificate`), and a server certificate the user trusted in
/// the app, such as the one Frigate makes itself for port 8971 (`ServerTrust`). Only for the
/// server's own addresses; everything else gets the system's handling.
private final class TLSDelegate: NSObject, URLSessionDelegate, @unchecked Sendable {
    private let sub: PushShared.Subscription
    private let hosts: Set<String>
    /// Read once, on the session's serial delegate queue.
    private lazy var identity: SecIdentity? = Self.importIdentity(sub)

    init(_ sub: PushShared.Subscription) {
        self.sub = sub
        hosts = Set(sub.urls.compactMap { URL(string: $0)?.host?.lowercased() })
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
        guard let trusted = sub.trustedCertificates, !trusted.isEmpty,
              !SecTrustEvaluateWithError(trust, nil),
              let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first else { return false }
        let fingerprint = SHA256.hash(data: SecCertificateCopyData(leaf) as Data).map { String(format: "%02x", $0) }.joined()
        return trusted.contains(fingerprint)
    }

    private static func importIdentity(_ sub: PushShared.Subscription) -> SecIdentity? {
        guard let p12 = sub.clientCertificate else { return nil }
        var options: [String: Any] = [kSecImportExportPassphrase as String: sub.clientCertificatePassword ?? ""]
        if #available(iOS 18.0, macCatalyst 18.0, *) { options[kSecImportToMemoryOnly as String] = true }
        var items: CFArray?
        guard SecPKCS12Import(p12 as CFData, options as CFDictionary, &items) == errSecSuccess,
              let ref = (items as? [[String: Any]])?.first?[kSecImportItemIdentity as String] else { return nil }
        return (ref as! SecIdentity)
    }
}
