import AppIntents
import SwiftUI
import WidgetKit

@main
struct TenderWidgets: WidgetBundle {
    var body: some Widget {
        CameraWidget()
        CamerasWidget()
        ReviewWidget()
        LatestAlertWidget()
        if #available(iOS 18.0, *) { CameraControl() }
    }
}

/// A Control Center control (also for the Lock Screen and the Action button) that opens a camera.
@available(iOS 18.0, *)
struct CameraControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        AppIntentControlConfiguration(kind: "nl.wiebenieuwenhuis.frigate.camera-control", intent: CameraControlIntent.self) { configuration in
            ControlWidgetButton(action: OpenCameraIntent(camera: configuration.camera)) {
                Label(configuration.camera?.title ?? String(localized: "Camera"), systemImage: "video")
            }
        }
        .displayName("Open camera")
        .description("Opens a camera's live view in Tender.")
        .promptsForUserConfiguration()
    }
}

@available(iOS 18.0, *)
struct CameraControlIntent: ControlConfigurationIntent {
    static let title: LocalizedStringResource = "Camera"

    @Parameter(title: "Camera")
    var camera: CameraEntity?
}

/// How often the widgets ask for a new timeline. iOS decides in the end; a notification of a new
/// review reloads them at once (the notification extension).
private func refresh(_ problem: WidgetProblem?) -> TimelineReloadPolicy {
    .after(Date().addingTimeInterval(problem == nil ? 15 * 60 : 10 * 60))
}

// MARK: - Camera

struct CameraEntry: TimelineEntry {
    var date = Date()
    var title: String
    var image: UIImage?
    /// The camera's newest review item, for what it saw last.
    var review: WidgetReview?
    var url: URL?
    var problem: WidgetProblem?

    static let placeholder = CameraEntry(title: String(localized: "Camera"))
}

struct CameraProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> CameraEntry { .placeholder }

    func snapshot(for configuration: CameraIntent, in context: Context) async -> CameraEntry {
        await load(configuration, context)
    }

    func timeline(for configuration: CameraIntent, in context: Context) async -> Timeline<CameraEntry> {
        let entry = await load(configuration, context)
        return Timeline(entries: [entry], policy: refresh(entry.problem))
    }

    private func load(_ configuration: CameraIntent, _ context: Context) async -> CameraEntry {
        guard let (server, camera) = WidgetLoader.camera(id: configuration.camera?.id) else {
            return CameraEntry(title: String(localized: "Camera"), problem: .noServer)
        }
        let session = ServerSession(server)
        var entry = CameraEntry(title: camera.title, url: WidgetLoader.cameraURL(server, camera.name))
        let height = context.family == .systemLarge ? 720 : 400
        async let review = try? WidgetLoader.latestReview(session: session, camera: camera.name)
        do {
            entry.image = try await WidgetLoader.snapshot(camera.name, session: session, height: height)
        } catch {
            entry.problem = WidgetProblem(error)
        }
        entry.review = await review ?? nil
        return entry
    }
}

struct CameraWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "nl.wiebenieuwenhuis.frigate.camera", intent: CameraIntent.self, provider: CameraProvider()) { entry in
            CameraWidgetView(entry: entry)
        }
        .configurationDisplayName("Camera")
        .description("The latest picture of a camera.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
        .contentMarginsDisabled()
    }
}

struct CameraWidgetView: View {
    var entry: CameraEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            Picture(image: entry.image)
            if let problem = entry.problem, entry.image == nil {
                ProblemText(problem: problem).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            LinearGradient(colors: [.black.opacity(0.75), .clear], startPoint: .bottom, endPoint: .top)
                .frame(height: 70)
                .frame(maxHeight: .infinity, alignment: .bottom)
            VStack(alignment: .leading, spacing: 1) {
                Text(entry.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                if let review = entry.review, review.start > Date().addingTimeInterval(-24 * 3600) {
                    Text(WidgetFormat.time(review.start)).font(.caption).foregroundStyle(WidgetColors.tertiary)
                }
            }
            .foregroundStyle(WidgetColors.text)
            .padding(12)
        }
        .overlay(alignment: .topLeading) {
            if let review = entry.review, review.start > Date().addingTimeInterval(-24 * 3600), let label = review.labels.first {
                LabelChip(label: label).padding(10)
            }
        }
        .containerBackground(for: .widget) { WidgetColors.placeholder }
        .widgetURL(entry.url)
    }
}

// MARK: - Cameras

struct CamerasEntry: TimelineEntry {
    struct Tile: Identifiable {
        var id: String
        var title: String
        var image: UIImage?
        var url: URL?
    }

    var date = Date()
    var tiles: [Tile]
    /// The header: the server, when the tiles come from one.
    var heading: String?
    var problem: WidgetProblem?

    static let placeholder = CamerasEntry(tiles: (0..<4).map { Tile(id: "\($0)", title: String(localized: "Camera")) }, heading: nil)
}

struct CamerasProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> CamerasEntry { .placeholder }

    func snapshot(for configuration: CamerasIntent, in context: Context) async -> CamerasEntry {
        await load(configuration, context)
    }

    func timeline(for configuration: CamerasIntent, in context: Context) async -> Timeline<CamerasEntry> {
        let entry = await load(configuration, context)
        return Timeline(entries: [entry], policy: refresh(entry.problem))
    }

    private func load(_ configuration: CamerasIntent, _ context: Context) async -> CamerasEntry {
        let count = context.family == .systemLarge ? 4 : 2
        let servers = WidgetShared.load()
        // The chosen cameras, else the first server's first ones.
        var picked: [(WidgetShared.Server, WidgetShared.Camera)] = (configuration.cameras ?? []).compactMap { WidgetLoader.camera(id: $0.id) }
        if picked.isEmpty, let server = servers.first(where: { !$0.cameras.isEmpty }) {
            picked = server.cameras.prefix(count).map { (server, $0) }
        }
        picked = Array(picked.prefix(count))
        guard !picked.isEmpty else { return CamerasEntry(tiles: [], heading: nil, problem: .noServer) }

        let serverIDs = Set(picked.map(\.0.id))
        let heading = serverIDs.count == 1 ? picked[0].0.name : nil
        var sessions: [UUID: ServerSession] = [:]
        for (server, _) in picked where sessions[server.id] == nil { sessions[server.id] = ServerSession(server) }

        var problem: WidgetProblem?
        let tiles = await withTaskGroup(of: (Int, CamerasEntry.Tile, WidgetProblem?).self) { group in
            for (i, (server, camera)) in picked.enumerated() {
                let session = sessions[server.id]!
                group.addTask {
                    var tile = CamerasEntry.Tile(id: "\(server.id)/\(camera.name)", title: camera.title,
                                                 url: WidgetLoader.cameraURL(server, camera.name))
                    do {
                        tile.image = try await WidgetLoader.snapshot(camera.name, session: session, height: 300)
                        return (i, tile, nil)
                    } catch {
                        return (i, tile, WidgetProblem(error))
                    }
                }
            }
            var out: [(Int, CamerasEntry.Tile)] = []
            for await (i, tile, p) in group {
                out.append((i, tile))
                if let p { problem = problem ?? p }
            }
            return out.sorted { $0.0 < $1.0 }.map(\.1)
        }
        // A problem shows only when no picture came at all.
        return CamerasEntry(tiles: tiles, heading: heading, problem: tiles.contains { $0.image != nil } ? nil : problem)
    }
}

struct CamerasWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "nl.wiebenieuwenhuis.frigate.cameras", intent: CamerasIntent.self, provider: CamerasProvider()) { entry in
            CamerasWidgetView(entry: entry)
        }
        .configurationDisplayName("Cameras")
        .description("The latest pictures of your cameras.")
        .supportedFamilies([.systemMedium, .systemLarge])
    }
}

struct CamerasWidgetView: View {
    var entry: CamerasEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if family == .systemLarge, let heading = entry.heading {
                Text(heading).font(.subheadline.weight(.semibold)).foregroundStyle(WidgetColors.text)
            }
            if let problem = entry.problem {
                ProblemText(problem: problem).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: 2)
                LazyVGrid(columns: columns, spacing: 8) {
                    ForEach(entry.tiles) { tile in
                        Link(destination: tile.url ?? URL(string: "frigate://live")!) {
                            TileView(tile: tile)
                        }
                    }
                }
                .frame(maxHeight: .infinity)
            }
        }
        .containerBackground(for: .widget) { WidgetColors.card }
    }
}

private struct TileView: View {
    var tile: CamerasEntry.Tile
    @Environment(\.widgetFamily) private var family

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            Picture(image: tile.image)
            LinearGradient(colors: [.black.opacity(0.7), .clear], startPoint: .bottom, endPoint: .top)
                .frame(height: 36)
                .frame(maxHeight: .infinity, alignment: .bottom)
            Text(tile.title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(WidgetColors.text)
                .lineLimit(1)
                .padding(.horizontal, 8)
                .padding(.bottom, 6)
        }
        .frame(height: family == .systemLarge ? 150 : 132)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

// MARK: - Review

struct ReviewEntry: TimelineEntry {
    var date = Date()
    var server: String
    var counts: WidgetLoader.Counts?
    var url: URL?
    var problem: WidgetProblem?

    static let placeholder = ReviewEntry(server: "Frigate", counts: .init(alerts: 3, detections: 12))
}

struct ReviewProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> ReviewEntry { .placeholder }

    func snapshot(for configuration: ServerIntent, in context: Context) async -> ReviewEntry {
        await load(configuration)
    }

    func timeline(for configuration: ServerIntent, in context: Context) async -> Timeline<ReviewEntry> {
        let entry = await load(configuration)
        return Timeline(entries: [entry], policy: refresh(entry.problem))
    }

    private func load(_ configuration: ServerIntent) async -> ReviewEntry {
        guard let server = WidgetLoader.server(id: configuration.server?.id) else {
            return ReviewEntry(server: "Tender", problem: .noServer)
        }
        var entry = ReviewEntry(server: server.name, url: WidgetLoader.reviewTabURL(server))
        do {
            entry.counts = try await WidgetLoader.unreviewed(session: ServerSession(server))
        } catch {
            entry.problem = WidgetProblem(error)
        }
        return entry
    }
}

struct ReviewWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "nl.wiebenieuwenhuis.frigate.review", intent: ServerIntent.self, provider: ReviewProvider()) { entry in
            ReviewWidgetView(entry: entry)
        }
        .configurationDisplayName("Review")
        .description("Alerts and detections still to review.")
        .supportedFamilies([.systemSmall, .accessoryCircular, .accessoryInline])
    }
}

struct ReviewWidgetView: View {
    var entry: ReviewEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        content
            .widgetURL(entry.url)
            .containerBackground(for: .widget) {
                if family == .systemSmall { WidgetColors.card } else { AccessoryWidgetBackground() }
            }
    }

    @ViewBuilder private var content: some View {
        switch family {
        case .accessoryCircular:
            VStack(spacing: 0) {
                Image(systemName: "bell.fill").font(.caption)
                Text(entry.counts.map { "\($0.alerts)" } ?? "–").font(.title2.weight(.bold)).minimumScaleFactor(0.6)
            }
        case .accessoryInline:
            if let counts = entry.counts {
                Label { Text("\(counts.alerts) alerts") } icon: { Image(systemName: "bell.fill") }
            } else {
                Label { Text(entry.problem?.text ?? "Not reachable") } icon: { Image(systemName: "bell.slash") }
            }
        default:
            VStack(alignment: .leading, spacing: 0) {
                Text(entry.server)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(WidgetColors.secondary)
                    .lineLimit(1)
                Spacer(minLength: 4)
                if let counts = entry.counts {
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text("\(counts.alerts)").font(.system(size: 40, weight: .bold)).foregroundStyle(WidgetColors.alert)
                        Text("Alerts").font(.subheadline.weight(.semibold)).foregroundStyle(WidgetColors.text)
                    }
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text("\(counts.detections)").font(.system(size: 24, weight: .bold)).foregroundStyle(WidgetColors.detection)
                        Text("Detections").font(.footnote).foregroundStyle(WidgetColors.tertiary)
                    }
                    Spacer(minLength: 4)
                    Text("Unreviewed").font(.caption).foregroundStyle(WidgetColors.secondary)
                } else {
                    ProblemText(problem: entry.problem ?? .unreachable)
                    Spacer(minLength: 0)
                }
            }
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

// MARK: - Latest alert

struct AlertEntry: TimelineEntry {
    var date = Date()
    var server: String
    var camera: String?
    var review: WidgetReview?
    var image: UIImage?
    var url: URL?
    var problem: WidgetProblem?

    static let placeholder = AlertEntry(server: "Frigate", camera: String(localized: "Camera"))
}

struct AlertProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> AlertEntry { .placeholder }

    func snapshot(for configuration: ServerIntent, in context: Context) async -> AlertEntry {
        await load(configuration, context)
    }

    func timeline(for configuration: ServerIntent, in context: Context) async -> Timeline<AlertEntry> {
        let entry = await load(configuration, context)
        return Timeline(entries: [entry], policy: refresh(entry.problem))
    }

    private func load(_ configuration: ServerIntent, _ context: Context) async -> AlertEntry {
        guard let server = WidgetLoader.server(id: configuration.server?.id) else {
            return AlertEntry(server: "Tender", problem: .noServer)
        }
        let session = ServerSession(server)
        var entry = AlertEntry(server: server.name, url: WidgetLoader.reviewTabURL(server))
        do {
            guard let review = try await WidgetLoader.latestReview(session: session, alertsOnly: true) else { return entry }
            entry.review = review
            entry.camera = server.cameras.first { $0.name == review.camera }?.title ?? FrigateNames.pretty(review.camera)
            entry.url = WidgetLoader.reviewURL(server, review)
            if context.family != .accessoryRectangular { entry.image = await WidgetLoader.thumbnail(review, session: session) }
        } catch {
            entry.problem = WidgetProblem(error)
        }
        return entry
    }
}

struct LatestAlertWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "nl.wiebenieuwenhuis.frigate.latest-alert", intent: ServerIntent.self, provider: AlertProvider()) { entry in
            AlertWidgetView(entry: entry)
        }
        .configurationDisplayName("Latest alert")
        .description("The most recent alert and what it saw.")
        .supportedFamilies([.systemMedium, .accessoryRectangular])
    }
}

struct AlertWidgetView: View {
    var entry: AlertEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        content
            .widgetURL(entry.url)
            .containerBackground(for: .widget) {
                if family == .systemMedium { WidgetColors.card } else { AccessoryWidgetBackground() }
            }
    }

    private var labels: String { (entry.review?.labels ?? []).map(FrigateNames.label).joined(separator: ", ") }

    @ViewBuilder private var content: some View {
        if family == .accessoryRectangular {
            VStack(alignment: .leading, spacing: 1) {
                if let review = entry.review {
                    Text(entry.camera ?? "").font(.headline).widgetAccentable()
                    if !labels.isEmpty { Text(labels).font(.caption) }
                    Text(WidgetFormat.time(review.start)).font(.caption).foregroundStyle(.secondary)
                } else {
                    Text("Latest alert").font(.headline).widgetAccentable()
                    Text(entry.problem?.text ?? "No alerts").font(.caption)
                }
            }
            .lineLimit(1)
            .frame(maxWidth: .infinity, alignment: .leading)
        } else if let review = entry.review {
            HStack(spacing: 14) {
                Picture(image: entry.image)
                    .aspectRatio(1, contentMode: .fit)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                VStack(alignment: .leading, spacing: 6) {
                    Text("Alert")
                        .font(.caption.weight(.bold))
                        .textCase(.uppercase)
                        .foregroundStyle(WidgetColors.alert)
                    Text(entry.camera ?? "").font(.headline).foregroundStyle(WidgetColors.text)
                    HStack(spacing: 6) {
                        ForEach(review.labels.prefix(2), id: \.self) { LabelChip(label: $0) }
                    }
                    Text(WidgetFormat.time(review.start)).font(.footnote).foregroundStyle(WidgetColors.tertiary)
                    Spacer(minLength: 0)
                    Text(entry.server).font(.caption).foregroundStyle(WidgetColors.secondary)
                }
                .lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        } else {
            VStack(alignment: .leading) {
                Text("Latest alert").font(.headline).foregroundStyle(WidgetColors.text)
                Spacer(minLength: 0)
                if let problem = entry.problem { ProblemText(problem: problem) } else {
                    Text("No alerts").font(.subheadline).foregroundStyle(WidgetColors.secondary)
                }
                Spacer(minLength: 0)
                Text(entry.server).font(.caption).foregroundStyle(WidgetColors.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

// MARK: - Parts

enum WidgetColors {
    static let card = Color(red: 0x15 / 255, green: 0x17 / 255, blue: 0x1B / 255)
    static let placeholder = Color(red: 0x1A / 255, green: 0x1E / 255, blue: 0x24 / 255)
    static let text = Color(red: 0xF2 / 255, green: 0xF4 / 255, blue: 0xF7 / 255)
    static let secondary = Color(red: 0x9A / 255, green: 0xA3 / 255, blue: 0xAF / 255)
    static let tertiary = Color(red: 0xC9 / 255, green: 0xCF / 255, blue: 0xD6 / 255)
    static let alert = Color(red: 0xFF / 255, green: 0x6B / 255, blue: 0x60 / 255)
    static let detection = Color(red: 0xE5 / 255, green: 0xB3 / 255, blue: 0x3E / 255)
    static let onLabel = Color(red: 0x1A / 255, green: 0x12 / 255, blue: 0x06 / 255)

    private static func hex(_ v: UInt32) -> Color {
        Color(red: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255, blue: Double(v & 0xFF) / 255)
    }

    /// As the app's `Theme.labelColor`.
    static func label(_ label: String) -> Color {
        switch label.lowercased() {
        case "person", "face": return hex(0xFF9F43)
        case "car", "truck", "motorcycle", "bus", "license_plate": return hex(0xFFD60A)
        case "dog", "cat", "bird", "horse", "squirrel", "skunk", "deer", "rabbit", "fox": return hex(0x64D2FF)
        case "package", "amazon", "ups", "fedex", "dhl", "dpd", "gls", "postnl", "usps", "postnord", "an_post", "canada_post", "nzpost":
            return hex(0x5B9BFF)
        case "bicycle": return hex(0x3DD6B5)
        case "on_demand": return hex(0xFF5A5F)
        default:
            if label.hasPrefix("audio:") || ["speech", "bark", "yell", "fire_alarm"].contains(label) { return hex(0xB48CFF) }
            return hex(0xC9CFD6)
        }
    }
}

enum WidgetFormat {
    /// "14:32" today, "Mon 14:32" before.
    static func time(_ date: Date) -> String {
        Calendar.current.isDateInToday(date)
            ? date.formatted(date: .omitted, time: .shortened)
            : date.formatted(.dateTime.weekday(.abbreviated).hour().minute())
    }
}

/// A camera picture filling its space, or a dark field while there is none.
private struct Picture: View {
    var image: UIImage?

    var body: some View {
        GeometryReader { geo in
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .fullColor()
                    .scaledToFill()
                    .frame(width: geo.size.width, height: geo.size.height)
                    .clipped()
            } else {
                WidgetColors.placeholder
            }
        }
    }
}

private struct LabelChip: View {
    var label: String

    var body: some View {
        Text(FrigateNames.label(label))
            .font(.caption.weight(.semibold))
            .lineLimit(1)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(WidgetColors.label(label), in: Capsule())
            .foregroundStyle(WidgetColors.onLabel)
    }
}

private struct ProblemText: View {
    var problem: WidgetProblem

    var body: some View {
        Text(problem.text)
            .font(.footnote)
            .foregroundStyle(WidgetColors.secondary)
            .multilineTextAlignment(.leading)
            .lineLimit(3)
            .padding(12)
    }
}

private extension Image {
    /// Camera pictures keep their colours on a tinted Home Screen.
    @ViewBuilder func fullColor() -> some View {
        if #available(iOS 18.0, *) { widgetAccentedRenderingMode(.fullColor) } else { self }
    }
}
