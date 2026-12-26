import CryptoKit
import Security
import UIKit
import UniformTypeIdentifiers
import UserNotifications
import WidgetKit

/// Decrypts a Frigate notification that came through the Tender relay, writes its text in the
/// user's language from the review, groups it per camera, replaces an earlier notification of the
/// same review, and adds the thumbnail.
final class NotificationService: UNNotificationServiceExtension {
    private var contentHandler: ((UNNotificationContent) -> Void)?
    private var content: UNMutableNotificationContent?
    private var task: Task<Void, Never>?
    /// This notification's request, and its review ("<server id>/<review id>") while it holds a
    /// turn in `ReviewTurns`.
    private var requestID = ""
    private var turn: String?

    override func didReceive(_ request: UNNotificationRequest, withContentHandler contentHandler: @escaping (UNNotificationContent) -> Void) {
        self.contentHandler = contentHandler
        requestID = request.identifier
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
        // In order of arrival, before any waiting.
        let review = userInfo["review"] as? String
        if let review {
            turn = review
            ReviewTurns.shared.enter(review, request.identifier)
        }

        task = Task { [weak self, requestID] in
            let session = ServerSession(sub)
            if let review, let reviewID {
                // The widgets show the latest alert and the counts to review.
                WidgetCenter.shared.reloadAllTimelines()
                let handed = await ReviewTurns.shared.wait(review, requestID)
                await Self.replaceEarlier(content, request: requestID, handed: handed)
                if let review = await Self.review(reviewID, sub: sub, session: session) {
                    Self.describe(review, sub: sub, into: content)
                }
            }
            if let image = message.image, !image.isEmpty, !Task.isCancelled,
               let attachment = await Self.thumbnail(path: image, sub: sub, session: session) {
                content.attachments = [attachment]
            }
            // One of this review that arrived while this one was loading (in another process of
            // the extension, which `ReviewTurns` does not see).
            if review != nil, !Task.isCancelled { await Self.replaceEarlier(content, request: requestID, handed: nil) }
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
        if let turn {
            self.turn = nil
            ReviewTurns.shared.leave(turn, requestID)
        }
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
        let zones = unique(strings("zones")).map { sub.zoneNames?[camera]?[$0] ?? FrigateNames.pretty($0) }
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
    /// summary) and when it ends: the new one takes the old one's place, quietly, without a sound
    /// or a banner. Also when the earlier one was already opened or swiped away: only a review's
    /// first notification gets a banner. `handed`: the review's previous notification, just handed
    /// to iOS by this process, which may not be listed as delivered yet.
    private static func replaceEarlier(_ content: UNMutableNotificationContent, request: String, handed: String?) async {
        guard let review = content.userInfo["review"] as? String else { return }
        let center = UNUserNotificationCenter.current()
        func delivered() async -> Set<String> {
            Set(await center.deliveredNotifications()
                .filter { $0.request.content.userInfo["review"] as? String == review }
                .map(\.request.identifier))
        }
        var earlier = await delivered()
        if let handed, !earlier.contains(handed) {
            for _ in 0..<10 {
                try? await Task.sleep(for: .milliseconds(100))
                earlier.formUnion(await delivered())
                if earlier.contains(handed) { break }
            }
            earlier.insert(handed)
        }
        let alertedBefore = AlertedReviews.first(review, request: request) != request
        guard !earlier.isEmpty || alertedBefore else { return }
        if !earlier.isEmpty { center.removeDeliveredNotifications(withIdentifiers: Array(earlier)) }
        content.sound = nil
        content.interruptionLevel = .passive
    }

    // MARK: Frigate

    private static func review(_ id: String, sub: PushShared.Subscription, session: ServerSession) async -> [String: Any]? {
        guard let data = try? await session.data("api/review/\(id)") else { return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }

    /// As JPEG: notifications show no WebP.
    private static func thumbnail(path: String, sub: PushShared.Subscription, session: ServerSession) async -> UNNotificationAttachment? {
        guard let data = try? await session.data(path),
              let jpeg = UIImage(data: data)?.jpegData(compressionQuality: 0.85) else { return nil }
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".jpg")
        guard (try? jpeg.write(to: file)) != nil else { return nil }
        return try? UNNotificationAttachment(identifier: "thumbnail", url: file,
                                             options: [UNNotificationAttachmentOptionsTypeHintKey: UTType.jpeg.identifier])
    }
}

/// The notifications of one review, handled one after the other.
///
/// Frigate sends a review again when it changes, and with its cooldown at 0 the "new" and the
/// "update" (a second object, a zone) or the "end" arrive seconds apart. The later one replaced
/// the earlier one only if iOS already listed that one as delivered. It may not yet, when the
/// earlier one was handed over just now (iOS usually gives the extension one push at a time,
/// the next right after), or is still loading its review and thumbnail; then both stayed.
/// Now a later one waits until the earlier one was handed to iOS (at most 12 seconds), and
/// removes it by its identifier, after giving iOS up to a second to list it.
final class ReviewTurns: @unchecked Sendable {
    static let shared = ReviewTurns()

    private let lock = NSLock()
    /// Per review, its notifications being handled here, in order of arrival.
    private var queues: [String: [String]] = [:]
    /// Per review, the last notification handed to iOS, and when.
    private var handed: [String: (id: String, at: Date)] = [:]

    func enter(_ review: String, _ request: String) {
        lock.withLock { queues[review, default: []].append(request) }
    }

    /// Waits until the review's earlier notifications were handed to iOS; returns the last of
    /// them when that was just now.
    func wait(_ review: String, _ request: String) async -> String? {
        let deadline = Date().addingTimeInterval(12)
        while lock.withLock({ queues[review]?.first != request }), Date() < deadline, !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(100))
        }
        return lock.withLock {
            handed[review].flatMap { $0.id != request && Date().timeIntervalSince($0.at) < 30 ? $0.id : nil }
        }
    }

    func leave(_ review: String, _ request: String) {
        lock.withLock {
            queues[review]?.removeAll { $0 == request }
            if queues[review]?.isEmpty == true { queues[review] = nil }
            let now = Date()
            handed = handed.filter { now.timeIntervalSince($0.value.at) < 60 }
            handed[review] = (request, now)
        }
    }
}

/// The notification that announced each review, kept for an hour in the extension's own defaults
/// (shared by its processes), so that the review's later notifications stay quiet.
enum AlertedReviews {
    private static let key = "alertedReviews"
    private static let lock = NSLock()

    /// The review's first notification; `request` becomes it when the review has none yet.
    static func first(_ review: String, request: String) -> String {
        lock.withLock {
            let defaults = UserDefaults.standard
            let now = Date().timeIntervalSince1970
            var all = (defaults.dictionary(forKey: key) as? [String: [String: Any]] ?? [:])
                .filter { now - (($0.value["at"] as? Double) ?? 0) < 3600 }
            if let id = all[review]?["id"] as? String { return id }
            all[review] = ["id": request, "at": now]
            defaults.set(all, forKey: key)
            return request
        }
    }
}
