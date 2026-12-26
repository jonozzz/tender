import SwiftUI

/// The preview row of Frigate's recording view: the server's other cameras at the playhead's
/// moment, from their previews (as in Review's Motion tab), with a border on those that see motion
/// then. A tap makes that camera the one playing, at the same moment.
struct PlaybackCameraStrip: View {
    let conn: ServerConnection
    /// The camera playing; left out of the row.
    let current: String
    /// Wall-clock time at the playhead.
    let wallTime: Double
    /// The video plays on (not paused, not scrubbed).
    let playing: Bool
    /// The speed the video plays at.
    var rate: Float = 1
    let dayStart: Double
    let dayEnd: Double
    /// The thumbnails' height.
    var height: CGFloat = 52
    /// Names on a dark overlay (full screen) instead of on the page's background.
    var onVideo = false
    /// Room before the first and after the last camera, so the row scrolls to the edge.
    var margin: CGFloat = 16
    let onSelect: (String) -> Void

    @State private var previews: [String: PreviewScrubber] = [:]
    /// Motion buckets per camera, oldest first.
    @State private var activity: [String: [MotionActivity]] = [:]
    @State private var loaded = false
    /// The cameras whose thumbnail is on screen (or about to be). Only these load and play their
    /// preview: a row of many cameras scrolls, and the ones out of view would fetch for nothing.
    @State private var onScreen: Set<String> = []
    @State private var throttle = StripThrottle()
    private let bucket: Double = 30

    private var others: [CameraConfig] { conn.cameras.filter { $0.name != current } }

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(alignment: .top, spacing: 8) {
                ForEach(others, id: \.name) { cam in
                    thumb(cam)
                        .onAppear { onScreen.insert(cam.name); start(cam.name) }
                        .onDisappear { onScreen.remove(cam.name); previews[cam.name]?.stopFollowing() }
                }
            }
            .padding(.horizontal, margin)
        }
        // A lazy stack does not know its height ahead and takes all it is offered: the row is as
        // high as its thumbnails and names.
        .fixedSize(horizontal: false, vertical: true)
        // While the video plays on, the previews play along: each checks once a second and
        // seeks only after a jump or when it drifted (a seek in every camera's preview each
        // second took the decoders and the connection away from the recording, which stuttered).
        // Paused or scrubbed, each moment once per second, while the timeline flies by a few
        // times a second: each is a seek in every camera's preview.
        .onChange(of: Int(wallTime), initial: true) { _, _ in update() }
        .onChange(of: playing) { _, _ in update() }
        .onChange(of: rate) { _, _ in update() }
        .onChange(of: current) { _, _ in update() }
        .onDisappear { for p in previews.values { p.stopFollowing() } }
        .task(id: "\(conn.server.id)|\(conn.cameras.map(\.name))|\(dayStart)") { await load() }
    }

    private func thumb(_ cam: CameraConfig) -> some View {
        let active = hasMotion(cam.name, at: wallTime)
        return Button { onSelect(cam.name) } label: {
            VStack(alignment: .leading, spacing: 3) {
                Color.black
                    .frame(width: height * min(max(cam.aspectRatio, 1), 2.4), height: height)
                    .overlay {
                        if let preview = previews[cam.name], preview.showing {
                            PreviewSurface(preview: preview)
                        } else if loaded {
                            Image(systemName: "video.slash").font(.system(size: 13)).foregroundStyle(.white.opacity(0.45))
                        }
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 7))
                    .overlay(RoundedRectangle(cornerRadius: 7)
                        .stroke(active ? Theme.motion : Theme.cardBorder, lineWidth: active ? 2 : 1))
                Text(cam.displayName)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(onVideo ? .white.opacity(0.85) : Theme.textSecondary)
                    .lineLimit(1)
                    .frame(width: height * min(max(cam.aspectRatio, 1), 2.4), alignment: .leading)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(cam.displayName))
        .accessibilityHint("Plays this camera at the same moment")
    }

    private func update() {
        guard loaded else { return }
        if playing {
            for (name, p) in previews {
                if name != current && onScreen.contains(name) { p.follow(wallTime, rate: rate) } else { p.stopFollowing() }
            }
        } else {
            for p in previews.values { p.stopFollowing() }
            throttle.send(wallTime) { show($0) }
        }
    }

    private func show(_ t: Double) {
        for name in onScreen where name != current { previews[name]?.show(t) }
    }

    /// A thumbnail scrolled into view catches up with the playhead.
    private func start(_ name: String) {
        guard loaded, name != current, let p = previews[name] else { return }
        if playing { p.follow(wallTime, rate: rate) } else { p.show(wallTime) }
    }

    /// Motion in the bucket around `t` for one camera.
    private func hasMotion(_ cam: String, at t: Double) -> Bool {
        guard let list = activity[cam], !list.isEmpty else { return false }
        var lo = 0, hi = list.count - 1, found = -1
        while lo <= hi {
            let mid = (lo + hi) / 2
            if list[mid].startTime <= t { found = mid; lo = mid + 1 } else { hi = mid - 1 }
        }
        guard found >= 0, t - list[found].startTime < bucket else { return false }
        return (list[found].motion ?? 0) > 0
    }

    private func load() async {
        guard let client = conn.client else { return }
        // One scrubber per camera, the one playing too: picked again, it is ready.
        var made: [String: PreviewScrubber] = [:]
        for cam in conn.cameras { made[cam.name] = previews[cam.name] ?? PreviewScrubber() }
        previews = made
        let names = conn.cameras.map(\.name)
        let start = dayStart - 3600, end = dayEnd
        await withTaskGroup(of: Void.self) { group in
            for (name, preview) in made {
                group.addTask { await preview.prepare(client: client, camera: name, start: start, end: end) }
            }
            group.addTask {
                let byCamera = await client.motionActivityByCamera(names, after: Date(timeIntervalSince1970: dayStart),
                                                                   before: Date(timeIntervalSince1970: end), scale: 30)
                await MainActor.run {
                    activity = byCamera.mapValues { $0.sorted { $0.startTime < $1.startTime } }
                }
            }
        }
        loaded = true
        show(wallTime)
        update()
    }
}

/// Shows the strip's moment at most four times a second, the latest moment last.
@MainActor
final class StripThrottle {
    private var last = Date.distantPast
    private var time = 0.0
    private var task: Task<Void, Never>?

    func send(_ t: Double, show: @escaping (Double) -> Void) {
        time = t
        let wait = 0.25 - Date().timeIntervalSince(last)
        if wait <= 0, task == nil {
            last = Date()
            show(t)
            return
        }
        guard task == nil else { return }
        task = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(max(wait, 0)))
            guard let self, !Task.isCancelled else { return }
            self.task = nil
            self.last = Date()
            show(self.time)
        }
    }
}
