import SwiftUI

/// Review's Motion tab, like Frigate's: every camera's preview at one shared moment, with the
/// motion of all cameras on a timeline beside them. Dragging the timeline or playing (fast by
/// default) moves every preview together; cameras with motion at that moment get a border. A
/// tap on a camera opens its recording at that moment.
struct MotionReviewView: View {
    let connections: [ServerConnection]
    /// Only these cameras, as `ServerConnection.cameraKey`s (empty: all).
    let cameraFilter: Set<String>
    /// The period to review: the last 24 hours, or a day.
    let start: Double
    let end: Double

    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(AppModel.self) private var model
    /// The shared moment every preview shows.
    @State private var wallTime = Date().timeIntervalSince1970 - 30
    @State private var rangeStart = Date().timeIntervalSince1970 - 86400
    @State private var rangeEnd = Date().timeIntervalSince1970
    @State private var previews: [String: PreviewScrubber] = [:]
    /// Motion buckets per camera ("server/camera"), oldest first.
    @State private var activity: [String: [MotionActivity]] = [:]
    /// All cameras' motion together, for the timeline.
    @State private var combined: [MotionActivity] = []
    @State private var loading = true
    @State private var playing = false
    @State private var rate: Double = 8
    /// A span being picked on the timeline to save, as on the recording screen.
    @State private var clipRange: ClipRange?
    /// Picked from one camera's menu: that camera only, so Photos and Share too. Nil: every camera.
    @State private var clipCamID: String?
    @State private var exporter = ClipExporter()
    @State private var saveRequest: SaveToFrigateRequest?
    @State private var share: ShareItem?
    private let bucket: Double = 30

    private struct Cam: Identifiable {
        let conn: ServerConnection
        let camera: CameraConfig
        let id: String
    }

    private var cams: [Cam] {
        connections.flatMap { conn in
            conn.cameras(in: cameraFilter).map { Cam(conn: conn, camera: $0, id: "\(conn.server.id)/\($0.name)") }
        }
    }

    private var isWide: Bool { sizeClass == .regular }

    var body: some View {
        VStack(spacing: 0) {
            content
            // Picking a span: its bar across the whole width, under the grid and the timeline.
            if let r = clipRange {
                ClipRangeBar(range: r, busy: exporter.isWorking, onCancel: endClipRange) { saveItems(r) }
                    .frame(maxWidth: isWide ? 560 : .infinity)
                    .padding(.horizontal, isWide ? 16 : 12)
                    .padding(.vertical, 10)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .task(id: cams.map(\.id) + ["\(start)-\(end)"]) { await load() }
        .task(id: playing) { await play() }
        .onDisappear { playing = false }
        .keepsScreenOn()
        .overlay(alignment: .top) { ExportToast(exporter: exporter) }
        .sheet(item: $share) { ShareSheet(items: $0.items) }
        .saveToFrigateSheet($saveRequest, exporter: exporter)
    }

    private var content: some View {
        HStack(spacing: 0) {
            // The controls under the grid, so they never cover a camera's name.
            VStack(spacing: 0) {
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: isWide ? 260 : 150), spacing: 10)], spacing: 10) {
                        ForEach(cams) { cam in tile(cam) }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .padding(.bottom, 12)
                }
                if clipRange == nil { controls.padding(.vertical, 10) }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            PlaybackTimeline(dayStart: rangeStart, dayEnd: rangeEnd, wallTime: wallTime, motion: combined, reviews: [],
                             map: fullMap, isFollowing: !playing,
                             onScrub: { t in playing = false; move(to: t) },
                             onScrubEnd: { t, _ in move(to: t) }, compact: !isWide,
                             clipRange: clipRange == nil ? nil : $clipRange, clipBounds: rangeStart...max(rangeStart + 1, rangeEnd),
                             onClipMove: showClipEdge)
                .frame(width: isWide ? 220 : 136)
                .background(Theme.card.opacity(0.5))
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .padding(.trailing, isWide ? 16 : 8)
                .padding(.vertical, 8)
                .overlay { if loading && combined.isEmpty { ProgressView() } }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: Tiles

    private func tile(_ cam: Cam) -> some View {
        let preview = previews[cam.id]
        let active = hasMotion(cam.id, at: wallTime)
        return NavigationLink(value: PlaybackRoute(serverID: cam.conn.server.id, camera: cam.camera.name,
                                                   day: Calendar.current.startOfDay(for: Date(timeIntervalSince1970: wallTime)),
                                                   startTime: wallTime)) {
            Color.black
                .aspectRatio(cam.camera.aspectRatio, contentMode: .fit)
                .overlay {
                    if let preview, preview.showing {
                        PreviewSurface(preview: preview)
                    } else if !loading {
                        Text("No preview")
                            .font(.system(size: 13)).foregroundStyle(.white.opacity(0.6))
                    }
                }
                .overlay(alignment: .bottomLeading) {
                    HStack(spacing: 6) {
                        if connections.count > 1 { ServerBadge(initial: cam.conn.server.initial, tint: cam.conn.server.tint) }
                        Text(cam.camera.displayName).font(.system(size: 13, weight: .semibold)).lineLimit(1)
                    }
                    .foregroundStyle(.white)
                    .padding(.horizontal, 8).padding(.vertical, 4)
                    .background(.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 6))
                    .onPicture()
                    .padding(8)
                }
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .overlay(RoundedRectangle(cornerRadius: 12)
                    .stroke(clipCamID == cam.id ? Theme.accent : active ? Theme.motion : Theme.cardBorder,
                            lineWidth: clipCamID == cam.id || active ? 3 : 1))
                .contentShape(RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(cam.camera.displayName))
        // As Frigate's Motion tab: the camera's options at its bottom right, and on a long press.
        .overlay(alignment: .bottomTrailing) {
            Menu { cameraMenu(cam) } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 30, height: 30)
                    .background(.black.opacity(0.55), in: Circle())
                    .onPicture()
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
                .accessibilityLabel("Camera options")
                .padding(2)
        }
        .contextMenu { cameraMenu(cam) }
    }

    @ViewBuilder private func cameraMenu(_ cam: Cam) -> some View {
        // A span of this camera on the timeline, to Photos, Frigate or to share.
        Button { startClipRange(cam) } label: { Label("Export…", systemImage: "timeline.selection") }
        if cam.conn.client?.servesMotionSearch == true { motionSearchButton(cam) }
    }

    private func motionSearchButton(_ cam: Cam) -> some View {
        Button {
            model.push(MotionSearchRoute(serverID: cam.conn.server.id, camera: cam.camera.name,
                                         start: rangeStart, end: rangeEnd))
        } label: {
            Label("Motion Search", systemImage: "magnifyingglass")
        }
    }

    /// Motion in the bucket around `t` for one camera.
    private func hasMotion(_ id: String, at t: Double) -> Bool {
        guard let list = activity[id], !list.isEmpty else { return false }
        // Last bucket starting at or before t (binary search; the list is sorted).
        var lo = 0, hi = list.count - 1, found = -1
        while lo <= hi {
            let mid = (lo + hi) / 2
            if list[mid].startTime <= t { found = mid; lo = mid + 1 } else { hi = mid - 1 }
        }
        guard found >= 0, t - list[found].startTime < bucket else { return false }
        return (list[found].motion ?? 0) > 0
    }

    // MARK: Controls

    /// The same bar as under the video on the recording screens: back 10 s, play/pause, forward
    /// 10 s and the speed (fast by default: this runs through hours of previews).
    private var controls: some View {
        HStack(spacing: 0) {
            PlaybackBarButton(systemImage: "gobackward.10", label: "Back 10 seconds", spread: !isWide) { move(to: wallTime - 10) }
            PlaybackPlayButton(isPlaying: playing, spread: !isWide) {
                // At the end: start ten minutes back.
                if !playing && wallTime >= rangeEnd - 5 { move(to: rangeEnd - 600) }
                playing.toggle()
            }
            PlaybackBarButton(systemImage: "goforward.10", label: "Forward 10 seconds", spread: !isWide) { move(to: wallTime + 10) }
            Menu {
                ForEach([4.0, 8, 12, 16], id: \.self) { r in
                    MenuCheck("\(Int(r))x", isOn: rate == r) { rate = r }
                }
            } label: {
                PlaybackBarIcon { Text("\(Int(rate))x").font(.system(size: 17, weight: .semibold)) }
            }
            .accessibilityLabel("Playback speed")
            .frame(maxWidth: isWide ? 60 : .infinity)
            // Every camera's recordings over a span, to Frigate's exports.
            PlaybackBarButton(systemImage: exporter.isWorking ? "hourglass" : "square.and.arrow.down", label: "Export…",
                              spread: !isWide) { startClipRange(nil) }
                .disabled(exporter.isWorking || cams.isEmpty)
        }
        .padding(.horizontal, 4)
        .padding(.vertical, 2)
        .card(radius: 16)
        .padding(.horizontal, isWide ? 16 : 12)
        .fixedSize(horizontal: isWide, vertical: false)
    }

    // MARK: Saving

    /// Where the picked span can go: one camera's to Photos, Frigate or to share; every camera's
    /// to Frigate's Export dialog with several cameras, per server.
    @ViewBuilder private func saveItems(_ r: ClipRange) -> some View {
        if let id = clipCamID, let cam = cams.first(where: { $0.id == id }) {
            ClipSaveItems(onSaveLocal: { saveToPhotos(cam, r); endClipRange() },
                          onSaveToFrigate: { exportSpan(cam.conn, r, only: cam); endClipRange() },
                          onShare: { shareClip(cam, r); endClipRange() })
        } else if servers.count == 1, let conn = servers.first {
            Button { exportSpan(conn, r); endClipRange() } label: { Label("Save to Frigate", systemImage: "externaldrive") }
        } else {
            ForEach(servers, id: \.server.id) { conn in
                Section(conn.server.name) {
                    Button { exportSpan(conn, r); endClipRange() } label: { Label("Save to Frigate", systemImage: "externaldrive") }
                }
            }
        }
    }

    /// The servers whose cameras are shown.
    private var servers: [ServerConnection] {
        connections.filter { conn in cams.contains { $0.conn.server.id == conn.server.id } }
    }

    private func startClipRange(_ cam: Cam?) {
        playing = false
        let s = max(rangeStart, wallTime - 30)
        let e = min(rangeEnd, max(wallTime + 30, s + 60))
        clipCamID = cam?.id
        withAnimation(.easeOut(duration: 0.2)) { clipRange = ClipRange(start: s, end: max(e, s + ClipRange.minimum)) }
    }

    private func endClipRange() {
        withAnimation(.easeOut(duration: 0.2)) { clipRange = nil; clipCamID = nil }
        move(to: wallTime)
    }

    /// A handle is moving: every preview shows its moment; the timeline stays where it is.
    private func showClipEdge(_ t: Double) {
        for p in previews.values { p.show(t) }
    }

    private func clamp(_ r: ClipRange) -> (Double, Double) {
        let s = max(r.start, rangeStart)
        let e = min(r.end, rangeEnd, Date().timeIntervalSince1970)
        return (s, max(e, s + 1))
    }

    private func saveToPhotos(_ cam: Cam, _ r: ClipRange) {
        guard let client = cam.conn.client else { return }
        let (s, e) = clamp(r)
        Task { await exporter.saveToPhotos(client: client, camera: cam.camera.name, start: s, end: e) }
    }

    private func shareClip(_ cam: Cam, _ r: ClipRange) {
        guard let client = cam.conn.client else { return }
        let (s, e) = clamp(r)
        Task {
            exporter.state = .working(L("Preparing video…"))
            do {
                let file = try await exporter.download(client: client, camera: cam.camera.name, start: s, end: e)
                exporter.state = .idle
                share = ShareItem(items: [file])
            } catch {
                exporter.state = .failed(error.localizedDescription)
                try? await Task.sleep(for: .seconds(2.5))
                exporter.state = .idle
            }
        }
    }

    /// Frigate's Export dialog for the span. From the bar: several cameras, those that moved in
    /// the span ticked. From one camera's menu (`only`): that camera.
    private func exportSpan(_ conn: ServerConnection, _ r: ClipRange, only: Cam? = nil) {
        guard let client = conn.client else { return }
        let (s, e) = clamp(r)
        let shown = cams.filter { $0.conn.server.id == conn.server.id }
        let moved = shown.filter { hasMotion($0.id, from: s, to: e) }.map(\.camera.name)
        let first = only?.camera ?? shown.first { moved.contains($0.camera.name) }?.camera ?? shown.first?.camera
        guard let first else { return }
        var all = conn.config?.orderedCameras ?? []
        for cam in shown where !all.contains(where: { $0.name == cam.camera.name }) { all.append(cam.camera) }
        saveRequest = SaveToFrigateRequest(client: client, camera: first.name, start: s, end: e,
                                           name: ClipExporter.exportName(camera: first.name, displayName: first.displayName, start: s),
                                           cameras: all, isAdmin: conn.isAdmin,
                                           preselected: only == nil ? Set(moved) : nil)
    }

    /// Motion anywhere in `from...to` for one camera.
    private func hasMotion(_ id: String, from s: Double, to e: Double) -> Bool {
        activity[id]?.contains { $0.startTime + bucket > s && $0.startTime < e && ($0.motion ?? 0) > 0 } ?? false
    }

    // MARK: Time

    /// The timeline draws motion only where it has recordings; here it covers the whole range.
    private var fullMap: RecordingMap {
        var map = RecordingMap()
        map.spans = [.init(wallStart: rangeStart, wallEnd: rangeEnd, offset: 0)]
        return map
    }

    private func move(to t: Double) {
        wallTime = min(max(t, rangeStart), rangeEnd)
        for p in previews.values { p.show(wallTime) }
    }

    /// Steps the shared moment forward while playing, `rate` seconds per second.
    private func play() async {
        guard playing else { return }
        let tick = 0.25
        while playing && !Task.isCancelled {
            try? await Task.sleep(for: .seconds(tick))
            guard playing else { return }
            if wallTime + tick * rate >= rangeEnd { move(to: rangeEnd); playing = false; return }
            move(to: wallTime + tick * rate)
        }
    }

    /// One bucket per moment for the timeline: the strongest motion of any camera, each
    /// camera measured against its own busiest moment. Otherwise one camera that always
    /// moves (trees, a road) would make every other camera's motion a thin line.
    private static func combine(_ activity: [String: [MotionActivity]]) -> [MotionActivity] {
        var byTime: [Double: Double] = [:]
        for list in activity.values {
            let peak = list.map { $0.motion ?? 0 }.max() ?? 0
            guard peak > 0 else { continue }
            for a in list where (a.motion ?? 0) > 0 {
                byTime[a.startTime] = max(byTime[a.startTime] ?? 0, (a.motion ?? 0) / peak)
            }
        }
        return byTime.keys.sorted().map { MotionActivity(startTime: $0, motion: byTime[$0], camera: nil) }
    }

    // MARK: Loading

    private func load() async {
        loading = true
        let now = min(end, Date().timeIntervalSince1970)
        // A new period starts at its end (most recent).
        if rangeStart != start || wallTime > now || wallTime < start {
            wallTime = ScreenshotMode.liveTime.map { min($0, now) } ?? now - 30
        }
        rangeEnd = now
        rangeStart = start
        var made: [String: PreviewScrubber] = [:]
        for cam in cams { made[cam.id] = previews[cam.id] ?? PreviewScrubber() }
        previews = made

        await withTaskGroup(of: Void.self) { group in
            for cam in cams {
                guard let client = cam.conn.client, let preview = made[cam.id] else { continue }
                let start = rangeStart - 3600
                group.addTask { await preview.prepare(client: client, camera: cam.camera.name, start: start, end: now) }
            }
            // Motion per server, every camera at once.
            for conn in connections {
                guard let client = conn.client else { continue }
                let names = conn.cameras(in: cameraFilter).map(\.name)
                let serverID = conn.server.id
                let from = Date(timeIntervalSince1970: rangeStart), to = Date(timeIntervalSince1970: now)
                group.addTask {
                    let byCamera = await client.motionActivityByCamera(names, after: from, before: to, scale: Int(bucket))
                    await MainActor.run {
                        for (cam, items) in byCamera {
                            activity["\(serverID)/\(cam)"] = items.sorted { $0.startTime < $1.startTime }
                        }
                    }
                }
            }
        }
        combined = Self.combine(activity)
        loading = false
        move(to: wallTime)
    }
}
