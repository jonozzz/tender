import CryptoKit
import Foundation
import Security

/// Push notifications through the Tender relay, shared by the app and its notification
/// service extension.
///
/// Frigate sends its notifications as Web Push, encrypted for a key that only this device has
/// (RFC 8291). The relay passes the encrypted message to Apple unread; the extension decrypts it
/// with the subscription's key from the shared keychain.
enum PushShared {
    /// The keychain group the app and its extension share (in both entitlements).
    static let keychainGroup = "EBTM3728EJ.nl.wiebenieuwenhuis.frigate.push"
    private static let keychainAccount = "push-subscriptions"

    /// One server's subscription on this device.
    struct Subscription: Codable, Identifiable, Equatable {
        /// The relay's id, also in every push (`s`).
        var id: String
        /// Proves to the relay that this device made the subscription.
        var secret: String
        var relay: String
        var endpoint: String
        var serverID: UUID
        var serverName: String
        /// The server's addresses, local first, for the thumbnail.
        var urls: [String]
        /// The P-256 private key (raw) and the auth secret Frigate encrypts for.
        var privateKey: Data
        var auth: Data
        /// The device token the relay has.
        var token: String
        var environment: String
        var created: Date = Date()
        /// Camera names as the app shows them (Frigate's friendly name, or the name tidied up).
        var cameraNames: [String: String]? = nil
        /// Zone names as the app shows them, per camera: Frigate's friendly name, or the name tidied up.
        var zoneNames: [String: [String: String]]? = nil
        /// Frigate's sign-in cookie, for the review and thumbnail when the server has auth on.
        var authToken: String? = nil
        /// Extra headers for a proxy in front of the server (the app's `ProxyHeaders`).
        var headers: [String: String]? = nil
        /// The server's client certificate (the .p12 and its password), for a proxy that asks for
        /// one (the app's `ClientCertificate`).
        var clientCertificate: Data? = nil
        var clientCertificatePassword: String? = nil
        /// Fingerprints of the server certificates trusted in the app (`ServerTrust`).
        var trustedCertificates: [String]? = nil
        /// The app signs in as an admin: Frigate takes the pause command only from admins, so
        /// only then does a notification offer it.
        var canPause: Bool? = nil
        /// When Frigate was given this subscription: it reads its list only at its next start.
        var registeredAt: Date? = nil
    }

    /// The categories of a review's notification (the app's `NotificationActions`): "Mark
    /// reviewed", and for admins also "Pause for …" its camera, and how long those pause.
    static let reviewCategory = "review"
    static let pauseCategory = "camera-pause"
    static let pauseMinutes = [30, 60, 480]

    private static func query(_ account: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "nl.wiebenieuwenhuis.frigate.push",
            kSecAttrAccount as String: account,
            kSecAttrAccessGroup as String: keychainGroup,
        ]
    }

    private static func read(_ account: String) -> Data? {
        var q = query(account)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess else { return nil }
        return out as? Data
    }

    private static func write(_ data: Data, _ account: String) {
        // Readable by the extension after the first unlock, when pushes arrive on a locked phone.
        let update: [String: Any] = [kSecValueData as String: data,
                                     kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
        if SecItemUpdate(query(account) as CFDictionary, update as CFDictionary) == errSecItemNotFound {
            SecItemAdd(query(account).merging(update) { $1 } as CFDictionary, nil)
        }
    }

    static func load() -> [Subscription] {
        guard let data = read(keychainAccount) else { return [] }
        return (try? JSONDecoder().decode([Subscription].self, from: data)) ?? []
    }

    static func save(_ subs: [Subscription]) {
        guard let data = try? JSONEncoder().encode(subs) else { return }
        write(data, keychainAccount)
    }

    /// The sound Frigate's notifications play on this device. The files are in the app
    /// (Resources/Sounds, from scripts/notification-sounds.py), where iOS finds them for the
    /// extension too.
    enum Sound: String, CaseIterable {
        case standard = "default", soft, chime, doorbell, ping, pulse, siren, none

        /// The sound file, for the ones that are not the system's.
        var file: String? {
            switch self {
            case .standard, .none: nil
            default: rawValue + ".caf"
            }
        }
    }

    /// Kept with the subscriptions, in the keychain the extension shares.
    static var sound: Sound {
        get { read("push-sound").flatMap { Sound(rawValue: String(decoding: $0, as: UTF8.self)) } ?? .standard }
        set { write(Data(newValue.rawValue.utf8), "push-sound") }
    }

    /// What Frigate puts in a notification.
    struct Message: Decodable {
        var title: String?
        var message: String?
        var direct_url: String?
        var image: String?
        var id: String?
        var type: String?
    }
}

/// Decrypts a Web Push message (RFC 8188 "aes128gcm" with the keys of RFC 8291).
enum WebPushDecryption {
    enum Failure: Error { case malformed, keyAgreement, decrypt }

    static func decrypt(_ body: Data, privateKey: P256.KeyAgreement.PrivateKey, auth: Data) throws -> Data {
        let bytes = [UInt8](body)
        // Header: salt (16), record size (4), key id length (1), key id (the sender's public key).
        guard bytes.count > 21 else { throw Failure.malformed }
        let salt = Data(bytes[0..<16])
        let recordSize = bytes[16..<20].reduce(0) { $0 << 8 | Int($1) }
        let idLength = Int(bytes[20])
        guard idLength == 65, bytes.count > 21 + idLength + 16, recordSize > 17 else { throw Failure.malformed }
        let senderKey = Data(bytes[21..<(21 + idLength)])
        let records = Data(bytes[(21 + idLength)...])

        let sender: P256.KeyAgreement.PublicKey
        let shared: SharedSecret
        do {
            sender = try P256.KeyAgreement.PublicKey(x963Representation: senderKey)
            shared = try privateKey.sharedSecretFromKeyAgreement(with: sender)
        } catch { throw Failure.keyAgreement }

        // IKM = HKDF(auth, ECDH, "WebPush: info" 0 ua_public as_public)
        var keyInfo = Data("WebPush: info".utf8)
        keyInfo.append(0)
        keyInfo.append(privateKey.publicKey.x963Representation)
        keyInfo.append(senderKey)
        let ikm = shared.hkdfDerivedSymmetricKey(using: SHA256.self, salt: auth, sharedInfo: keyInfo, outputByteCount: 32)
        let prk = HKDF<SHA256>.extract(inputKeyMaterial: ikm, salt: salt)
        let cek = HKDF<SHA256>.expand(pseudoRandomKey: prk, info: Data("Content-Encoding: aes128gcm\0".utf8), outputByteCount: 16)
        let baseNonce = HKDF<SHA256>.expand(pseudoRandomKey: prk, info: Data("Content-Encoding: nonce\0".utf8), outputByteCount: 12)
            .withUnsafeBytes { [UInt8]($0) }

        var plain = Data()
        var offset = records.startIndex
        var sequence: UInt64 = 0
        while offset < records.endIndex {
            let end = min(offset + recordSize, records.endIndex)
            let record = records[offset..<end]
            guard record.count > 16 else { throw Failure.malformed }
            var nonce = baseNonce
            for i in 0..<8 { nonce[11 - i] ^= UInt8((sequence >> (8 * UInt64(i))) & 0xFF) }
            let box: AES.GCM.SealedBox
            do {
                box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: nonce),
                                            ciphertext: record.dropLast(16), tag: record.suffix(16))
            } catch { throw Failure.malformed }
            guard var chunk = try? AES.GCM.open(box, using: cek) else { throw Failure.decrypt }
            // Padding: zeros after a delimiter (2 in the last record, 1 before).
            while chunk.last == 0 { chunk.removeLast() }
            guard let delimiter = chunk.last, delimiter == 1 || delimiter == 2 else { throw Failure.malformed }
            chunk.removeLast()
            plain.append(chunk)
            if delimiter == 2 { break }
            offset = end
            sequence += 1
        }
        return plain
    }
}
