import AppIntents
import UIKit
import WidgetKit

// MARK: Configuration

/// A server the widgets can show, from the list the app shares (`WidgetShared`).
struct ServerEntity: AppEntity {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Server"
    static let defaultQuery = ServerQuery()

    var id: String
    var name: String

    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)") }

    init(_ server: WidgetShared.Server) {
        id = server.id.uuidString
        name = server.name
    }
}

struct ServerQuery: EntityQuery {
    func entities(for identifiers: [String]) async throws -> [ServerEntity] {
        WidgetShared.load().filter { identifiers.contains($0.id.uuidString) }.map(ServerEntity.init)
    }

    func suggestedEntities() async throws -> [ServerEntity] { WidgetShared.load().map(ServerEntity.init) }

    func defaultResult() async -> ServerEntity? { WidgetShared.load().first.map(ServerEntity.init) }
}

struct CameraIntent: WidgetConfigurationIntent {
    static let title: LocalizedStringResource = "Camera"
    static let description = IntentDescription("The latest picture of a camera.")

    @Parameter(title: "Camera")
    var camera: CameraEntity?
}

struct CamerasIntent: WidgetConfigurationIntent {
    static let title: LocalizedStringResource = "Cameras"
    static let description = IntentDescription("The latest pictures of your cameras.")

    @Parameter(title: "Cameras", size: [.systemMedium: 2, .systemLarge: 4])
    var cameras: [CameraEntity]?
}

struct ServerIntent: WidgetConfigurationIntent {
    static let title: LocalizedStringResource = "Server"
    static let description = IntentDescription("The server to show.")

    @Parameter(title: "Server")
    var server: ServerEntity?
}

// MARK: Loading

/// Why a widget shows no picture or numbers.
enum WidgetProblem: Equatable {
    case noServer, unreachable, signIn

    init(_ error: Error) {
        self = (error as? ServerSession.Failure) == .signIn ? .signIn : .unreachable
    }

    var text: LocalizedStringResource {
        switch self {
        case .noServer: "Add a server in Tender."
        case .unreachable: "Not reachable"
        case .signIn: "Open Tender to sign in again."
        }
    }
}

/// A review item, as much of it as the widgets show.
struct WidgetReview: Decodable {
    var id: String
    var camera: String
    var startTime: Double
    var severity: String
    var thumbPath: String?
    var data: Details?

    struct Details: Decodable {
        var objects: [String]?
        var audio: [String]?
        var sub_labels: [String]?
    }

    enum CodingKeys: String, CodingKey {
        case id, camera, severity, data
        case startTime = "start_time"
        case thumbPath = "thumb_path"
    }

    var start: Date { Date(timeIntervalSince1970: startTime) }

    /// Frigate's labels, without "-verified" and doubles.
    var labels: [String] {
        var seen = Set<String>()
        return ((data?.objects ?? []).map { $0.replacingOccurrences(of: "-verified", with: "") } + (data?.audio ?? []))
            .filter { !$0.isEmpty && seen.insert($0).inserted }
    }

    /// The path Frigate serves the thumbnail at ("clips/review/thumb-….webp").
    var thumbnailPath: String? {
        guard let p = thumbPath, !p.isEmpty else { return nil }
        if let range = p.range(of: "/clips/", options: .backwards) { return String(p[range.lowerBound...].dropFirst()) }
        var path = p.replacingOccurrences(of: "/media/frigate/", with: "")
        while path.hasPrefix("/") { path.removeFirst() }
        return path
    }
}

enum WidgetLoader {
    static func server(id: String?) -> WidgetShared.Server? {
        let servers = WidgetShared.load()
        return servers.first { $0.id.uuidString == id } ?? servers.first
    }

    /// "<server id>/<camera>" to the server and camera; the first camera when there is none.
    static func camera(id: String?) -> (WidgetShared.Server, WidgetShared.Camera)? {
        let servers = WidgetShared.load()
        if let id, let slash = id.firstIndex(of: "/") {
            let serverID = String(id[..<slash]), name = String(id[id.index(after: slash)...])
            if let server = servers.first(where: { $0.id.uuidString == serverID }),
               let camera = server.cameras.first(where: { $0.name == name }) { return (server, camera) }
        }
        guard let server = servers.first(where: { !$0.cameras.isEmpty }), let camera = server.cameras.first else { return nil }
        return (server, camera)
    }

    /// A camera's latest frame, small enough for a widget.
    static func snapshot(_ camera: String, session: ServerSession, height: Int) async throws -> UIImage? {
        let data = try await session.data("api/\(camera)/latest.jpg", query: ["h": String(height)])
        return image(data, maxPixels: CGFloat(height) * 16 / 9)
    }

    static func thumbnail(_ review: WidgetReview, session: ServerSession) async -> UIImage? {
        guard let path = review.thumbnailPath, let data = try? await session.data(path) else { return nil }
        return image(data, maxPixels: 480)
    }

    /// The newest review item, of a camera or all, alerts only if asked.
    static func latestReview(session: ServerSession, camera: String? = nil, alertsOnly: Bool = false) async throws -> WidgetReview? {
        var query = ["limit": "1"]
        if let camera { query["cameras"] = camera }
        if alertsOnly { query["severity"] = "alert" }
        let data = try await session.data("api/review", query: query)
        return try JSONDecoder().decode([WidgetReview].self, from: data).first
    }

    struct Counts {
        var alerts: Int
        var detections: Int
    }

    /// Alerts and detections of the last 24 hours that are not reviewed yet, as in Review.
    static func unreviewed(session: ServerSession) async throws -> Counts {
        let data = try await session.data("api/review/summary", query: ["timezone": TimeZone.current.identifier])
        let all = try JSONSerialization.jsonObject(with: data) as? [String: Any]
        let day = all?["last24Hours"] as? [String: Any] ?? [:]
        func n(_ key: String) -> Int { (day[key] as? NSNumber)?.intValue ?? 0 }
        return Counts(alerts: max(0, n("total_alert") - n("reviewed_alert")),
                      detections: max(0, n("total_detection") - n("reviewed_detection")))
    }

    /// Decoded and shrunk: a widget's memory is small, and its pictures are too.
    private static func image(_ data: Data, maxPixels: CGFloat) -> UIImage? {
        guard let image = UIImage(data: data) else { return nil }
        let longest = max(image.size.width, image.size.height) * image.scale
        guard longest > maxPixels else { return image }
        let factor = maxPixels / longest
        return image.preparingThumbnail(of: CGSize(width: image.size.width * image.scale * factor,
                                                   height: image.size.height * image.scale * factor)) ?? image
    }

    /// Deep links into the app (`DeepLinks`).
    static func cameraURL(_ server: WidgetShared.Server, _ camera: String) -> URL? {
        link("camera/\(camera)", server)
    }

    static func reviewURL(_ server: WidgetShared.Server, _ review: WidgetReview) -> URL? {
        link("event/\(review.id)", server)
    }

    static func reviewTabURL(_ server: WidgetShared.Server) -> URL? { link("review", server) }

    private static func link(_ path: String, _ server: WidgetShared.Server) -> URL? {
        var c = URLComponents()
        c.scheme = "frigate"
        let parts = path.split(separator: "/", maxSplits: 1).map(String.init)
        c.host = parts.first
        if parts.count > 1 { c.path = "/" + parts[1] }
        c.queryItems = [URLQueryItem(name: "server", value: server.id.uuidString)]
        return c.url
    }
}
