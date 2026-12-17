import AppIntents
import Foundation
import WidgetKit

/// Keeps what the widgets need current: the servers with their addresses, sign-in and
/// certificates, and the cameras the user may see. The widgets run in their own process and read
/// it from the keychain the app shares with its extensions (`WidgetShared`).
@MainActor
enum WidgetSync {
    private static var shortcutsUpdated = false

    static func update(_ model: AppModel) {
        let saved = Dictionary(WidgetShared.load().map { ($0.id, $0) }) { a, _ in a }
        let servers = model.orderedConnections.map { conn -> WidgetShared.Server in
            let server = conn.server
            var cameras = conn.cameras.map { WidgetShared.Camera(name: $0.name, title: $0.displayName) }
            // Not connected yet: the cameras from before.
            if cameras.isEmpty { cameras = saved[server.id]?.cameras ?? [] }
            let certificate = ClientCertificate.p12(for: server.id)
            let trusted = server.trustedCertificates ?? []
            return WidgetShared.Server(
                id: server.id, name: server.name, urls: PushManager.urls(server), cameras: cameras,
                authToken: PushManager.authToken(server) ?? saved[server.id]?.authToken,
                headers: PushManager.headers(server),
                clientCertificate: certificate?.data, clientCertificatePassword: certificate?.password,
                trustedCertificates: trusted.isEmpty ? nil : trusted)
        }
        let changed = WidgetShared.save(servers)
        if changed { WidgetCenter.shared.reloadAllTimelines() }
        // Siri and Shortcuts offer the cameras by name ("Open Garden in Tender"); after an update of
        // the app iOS asks for them again, so once per launch as well.
        if changed || !shortcutsUpdated, !servers.isEmpty {
            shortcutsUpdated = true
            TenderShortcuts.updateAppShortcutParameters()
        }
    }

    /// After marking items reviewed: the widgets count what is left to review.
    static func reviewsChanged() {
        WidgetCenter.shared.reloadTimelines(ofKind: "nl.wiebenieuwenhuis.frigate.review")
        WidgetCenter.shared.reloadTimelines(ofKind: "nl.wiebenieuwenhuis.frigate.latest-alert")
    }
}
