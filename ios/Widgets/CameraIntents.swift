import AppIntents
import Foundation

// In the app and the widget extension: the widgets and the Control Center control pick a camera
// with it, and "Open camera" (Shortcuts, Siri, the Action button, the control) runs in the app.

/// A camera of one of the servers, "<server id>/<camera>".
struct CameraEntity: AppEntity {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Camera"
    static let defaultQuery = CameraQuery()

    var id: String
    var title: String
    /// Shown only when there is more than one server.
    var serverName: String?

    var displayRepresentation: DisplayRepresentation {
        if let serverName { DisplayRepresentation(title: "\(title)", subtitle: "\(serverName)") } else { DisplayRepresentation(title: "\(title)") }
    }

    static func all() -> [CameraEntity] {
        let servers = WidgetShared.load()
        return servers.flatMap { server in
            server.cameras.map {
                CameraEntity(id: "\(server.id.uuidString)/\($0.name)", title: $0.title, serverName: servers.count > 1 ? server.name : nil)
            }
        }
    }

    /// The app's link to the camera's live view, naming the server by its id.
    var url: URL? {
        let parts = id.split(separator: "/", maxSplits: 1).map(String.init)
        guard parts.count == 2 else { return nil }
        var c = URLComponents()
        c.scheme = "frigate"
        c.host = "camera"
        c.path = "/" + parts[1]
        c.queryItems = [URLQueryItem(name: "server", value: parts[0])]
        return c.url
    }
}

struct CameraQuery: EntityQuery {
    func entities(for identifiers: [String]) async throws -> [CameraEntity] {
        CameraEntity.all().filter { identifiers.contains($0.id) }
    }

    func suggestedEntities() async throws -> [CameraEntity] { CameraEntity.all() }

    func defaultResult() async -> CameraEntity? { CameraEntity.all().first }
}

/// Opens Tender on a camera's live view.
struct OpenCameraIntent: AppIntent {
    static let title: LocalizedStringResource = "Open camera"
    static let description = IntentDescription("Opens a camera's live view in Tender.")
    static let openAppWhenRun = true

    @Parameter(title: "Camera")
    var camera: CameraEntity

    init() {}

    init(camera: CameraEntity?) {
        if let camera { self.camera = camera }
    }

    static var parameterSummary: some ParameterSummary {
        Summary("Open \(\.$camera)")
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        if let url = camera.url { CameraOpener.request(url) }
        return .result()
    }
}

/// Hands the camera link to the app, which opens it once the camera's server is connected.
@MainActor
enum CameraOpener {
    /// Set by the app at launch.
    static var open: ((URL) -> Void)? {
        didSet {
            if let open, let pending {
                self.pending = nil
                open(pending)
            }
        }
    }
    private static var pending: URL?

    static func request(_ url: URL) {
        if let open { open(url) } else { pending = url }
    }
}
