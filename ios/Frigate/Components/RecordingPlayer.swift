import AVFoundation
import SwiftUI

/// Wraps an AVPlayer for HLS recordings from Frigate's /vod endpoint.
@Observable @MainActor
final class RecordingPlayer {
    let player = AVPlayer()
    var currentTime: Double = 0
    var duration: Double = 0
    var isPlaying = false
    var isBuffering = false
    var rate: Float = 1
    var error: String?
    /// The video's own size once the item knows it (zero before): zoom goes by its shape.
    var videoSize: CGSize = .zero
    /// The video's width / height, nil until known.
    var videoAspect: CGFloat? { videoSize.width > 0 && videoSize.height > 0 ? videoSize.width / videoSize.height : nil }
    var isScrubbing = false
    /// Incremented each time the current item plays to its end.
    var finishedCount = 0
    /// Muted until the sound is turned on, as in Frigate's player; the choice holds for every
    /// recording after it.
    var muted = !UserDefaults.standard.bool(forKey: RecordingPlayer.soundKey) {
        didSet {
            player.isMuted = muted
            UserDefaults.standard.set(!muted, forKey: Self.soundKey)
            // Other apps' audio pauses only while a recording plays with sound.
            if muted {
                AppAudio.soundOff()
                // Letting other audio carry on deactivates the audio session, and that pauses
                // the player: the video plays on, now mixed with that audio.
                if oldValue != muted { resumeAfterSoundOff() }
            } else if isPlaying {
                AppAudio.sound()
            }
        }
    }
    static let soundKey = "playbackSound"

    private var timeObserver: Any?
    private var statusObserver: NSKeyValueObservation?
    private var itemStatusObserver: NSKeyValueObservation?
    private var sizeObserver: NSKeyValueObservation?
    private var endObserver: NSObjectProtocol?
    private var stallObserver: NSObjectProtocol?
    private var activeObserver: NSObjectProtocol?
    private(set) var url: URL?
    private(set) var pendingStart: Double?
    /// Seeks still in flight; until they finish the player reports its old position.
    private var seeksInFlight = 0

    init() {
        player.automaticallyWaitsToMinimizeStalling = true
        player.isMuted = muted
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.25, preferredTimescale: 600), queue: .main) { [weak self] t in
            MainActor.assumeIsolated {
                // While a new item is still moving to its start position it reports 0; ignore that.
                guard let self, !self.isScrubbing, self.pendingStart == nil, self.seeksInFlight == 0 else { return }
                self.currentTime = t.seconds.isFinite ? t.seconds : 0
                if let d = self.player.currentItem?.duration.seconds, d.isFinite { self.duration = d }
            }
        }
        // iOS pauses the video while the app is away; back in the app it plays on if it played.
        activeObserver = NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.resumeAfterBackground() }
        }
        statusObserver = player.observe(\.timeControlStatus) { [weak self] p, _ in
            let status = p.timeControlStatus
            Task { @MainActor in
                self?.isPlaying = status == .playing
                self?.isBuffering = status == .waitingToPlayAtSpecifiedRate
                if status == .playing {
                    if self?.muted == false { AppAudio.sound() }
                    self?.reloads = 0
                    self?.player.currentItem?.preferredForwardBufferDuration = 0
                }
            }
        }
    }

    /// `startInPlaylist`: the URL's playlist already begins at `startAt` (EXT-X-START), so no
    /// seek; the position shows `startAt` until the player reports where it is.
    func load(_ url: URL, startAt: Double = 0, autoplay: Bool = true, startInPlaylist: Bool = false) {
        reloads = 0
        // Another video (often another camera): its shape is unknown until its item says. A
        // retry of the same video (replaceItem alone) keeps the shape.
        videoSize = .zero
        replaceItem(url, startAt: startAt, autoplay: autoplay, seekToStart: !startInPlaylist)
    }

    /// One automatic retry when the local proxy did not answer; reset once an item plays.
    private var retriedProxy = false

    private nonisolated static func underlyingCode(_ error: NSError) -> Int? {
        (error.userInfo[NSUnderlyingErrorKey] as? NSError)?.code
    }

    private func replaceItem(_ url: URL, startAt: Double, autoplay: Bool, seekToStart: Bool = true) {
        self.url = url
        error = nil
        currentTime = startAt
        duration = 0
        let item = AVPlayerItem(asset: AVURLAsset(url: ClientCertificate.playable(url), options: [
            // Segments load from the Frigate server directly, so send its login cookies too.
            "AVURLAssetHTTPCookiesKey": HTTPCookieStorage.shared.cookies ?? [],
        ]))
        // Start once a little video is in, like Frigate's web player. Left to choose (0), AVPlayer
        // first buffered about 15 s, which on weak Wi-Fi took 8 to 10 s instead of 4.5 (with the
        // early start in checkProgress). Once it plays, the buffer goes back to automatic so it
        // keeps loading ahead.
        item.preferredForwardBufferDuration = 2
        sizeObserver = item.observe(\.presentationSize, options: [.new]) { [weak self] item, _ in
            let size = item.presentationSize
            let id = ObjectIdentifier(item)
            Task { @MainActor in
                // Only the current item: a late report from the one before must not bring its shape back.
                guard let self, self.player.currentItem.map(ObjectIdentifier.init) == id, size.width > 0, size.height > 0 else { return }
                self.videoSize = size
            }
        }
        itemStatusObserver = item.observe(\.status) { [weak self] item, _ in
            let failed = item.status == .failed
            let message = item.error?.localizedDescription
            // The local proxy was gone (the app slept): it listens again, so open once more.
            let proxyGone = failed && url.host == "127.0.0.1"
                && (item.error as NSError?).map { [NSURLErrorCannotConnectToHost, NSURLErrorNetworkConnectionLost,
                                                   NSURLErrorTimedOut].contains($0.code) || Self.underlyingCode($0) == NSURLErrorCannotConnectToHost } == true
            let ready = item.status == .readyToPlay
            Task { @MainActor in
                guard let self else { return }
                if proxyGone && !self.retriedProxy {
                    self.retriedProxy = true
                    self.replaceItem(HLSProxy.shared.refreshed(url), startAt: self.currentTime, autoplay: self.wantsToPlay)
                    return
                }
                if failed { self.error = message ?? L("Playback failed") }
                if ready { self.retriedProxy = false }
                if ready {
                    let d = item.duration.seconds
                    if d.isFinite { self.duration = d }
                    // A seek issued before the item was ready may land on a keyframe; repeat it exactly.
                    if let pending = self.pendingStart {
                        self.pendingStart = nil
                        self.seek(to: pending, precise: true)
                    }
                }
            }
        }
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                self?.isPlaying = false
                self?.wantsToPlay = false
                self?.finishedCount += 1
            }
        }
        if let stallObserver { NotificationCenter.default.removeObserver(stallObserver) }
        stallObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemPlaybackStalled, object: item, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                // Keep going once enough has loaded; play() waits for the buffer.
                if let self, self.wantsToPlay, !self.isScrubbing { self.player.play() }
            }
        }
        player.replaceCurrentItem(with: item)
        pendingStart = seekToStart && startAt > 0 ? startAt : nil
        if seekToStart && startAt > 0 { seek(to: startAt, precise: true) }
        if autoplay { play() }
        startWatchdog()
    }

    // MARK: Stall recovery

    private var watchdog: Task<Void, Never>?
    /// Reloads since playback last ran; reset by every new `load`.
    private var reloads = 0
    private var stuckSince: Date?
    private var lastProgress = (time: 0.0, buffered: 0.0)

    /// AVPlayer sometimes never finishes loading a recording, or keeps waiting with a full
    /// buffer, until the same URL is opened again. This does that by itself.
    private func startWatchdog() {
        watchdog?.cancel()
        stuckSince = nil
        watchdog = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(500))
                guard !Task.isCancelled, let self else { return }
                self.checkProgress()
            }
        }
    }

    private func checkProgress() {
        guard let item = player.currentItem, let url, error == nil, !isScrubbing else { stuckSince = nil; return }
        let ready = item.status == .readyToPlay
        // Only a wait the user sees: the item not loading, or play that does not start.
        guard !ready || (wantsToPlay && player.timeControlStatus == .waitingToPlayAtSpecifiedRate) else {
            stuckSince = nil
            return
        }
        let t = player.currentTime().seconds.isFinite ? player.currentTime().seconds : 0
        let ranges = item.loadedTimeRanges.map(\.timeRangeValue)

        // Start as soon as a few seconds are loaded, like Frigate's web player, instead of
        // waiting while AVPlayer "evaluates the buffering rate", which can take seconds.
        if ready, wantsToPlay, seeksInFlight == 0, pendingStart == nil,
           player.reasonForWaitingToPlay == .toMinimizeStalls || player.reasonForWaitingToPlay == .evaluatingBufferingRate,
           let range = ranges.first(where: { $0.containsTime(player.currentTime()) }),
           range.end.seconds - t >= 3 || (duration > 0 && range.end.seconds >= duration - 0.5) {
            player.playImmediately(atRate: rate)
            stuckSince = nil
            return
        }
        let buffered = ranges.reduce(0.0) { $0 + ($1.duration.seconds.isFinite ? $1.duration.seconds : 0) }
        // Anything still arriving or moving is a slow connection, not a hang.
        if stuckSince == nil || abs(t - lastProgress.time) > 0.05 || abs(buffered - lastProgress.buffered) > 0.05 {
            lastProgress = (t, buffered)
            stuckSince = Date()
            return
        }
        let stuck = Date().timeIntervalSince(stuckSince!)

        // Enough video is there but the player keeps waiting: start it.
        if ready, seeksInFlight == 0, stuck >= 2, let range = ranges.first(where: { $0.containsTime(player.currentTime()) }) {
            let ahead = range.end.seconds - t
            if ahead >= 2 || (duration > 0 && range.end.seconds >= duration - 0.5) {
                player.playImmediately(atRate: rate)
                stuckSince = nil
                return
            }
        }

        // Nothing arrives at all: open the recording again where the user wanted to be.
        // Exact seeks on cameras with few keyframes can take seven seconds; stay above that.
        let limit = Double(ready ? 10 : 12) + Double(reloads) * 5
        guard stuck >= limit else { return }
        guard reloads < 3 else {
            error = L("Playback failed")
            return
        }
        let attempts = reloads + 1
        replaceItem(HLSProxy.shared.refreshed(url), startAt: currentTime, autoplay: wantsToPlay)
        reloads = attempts
    }

    /// After a failure, the next play or seek opens the recording again.
    private func reloadIfFailed(at seconds: Double, autoplay: Bool) -> Bool {
        guard error != nil, let url else { return false }
        load(HLSProxy.shared.refreshed(url), startAt: seconds, autoplay: autoplay)
        return true
    }

    /// Whether the user wants playback running. A stall must not count as pausing.
    private(set) var wantsToPlay = false

    func play() {
        if reloadIfFailed(at: currentTime, autoplay: true) { return }
        if duration > 0, currentTime >= duration - 0.3 { seek(to: 0) }
        wantsToPlay = true
        // play() (unlike playImmediately) waits for enough buffered video and resumes by
        // itself after a stall, instead of stopping when the buffer runs dry on slow links.
        player.defaultRate = rate
        player.play()
    }

    func pause() {
        wantsToPlay = false
        player.pause()
    }

    private func resumeAfterBackground() {
        guard wantsToPlay, player.rate == 0, let url, player.currentItem != nil else { return }
        // After a while away the proxy may listen on another port: then open the recording there.
        let fresh = HLSProxy.shared.refreshed(url)
        if fresh != url { replaceItem(fresh, startAt: currentTime, autoplay: true) } else { play() }
    }

    /// The session may stop the player right away or a moment later: check both.
    private func resumeAfterSoundOff() {
        let resume = { [weak self] in
            guard let self, self.wantsToPlay, self.player.rate == 0 else { return }
            self.player.play()
        }
        resume()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { MainActor.assumeIsolated { resume() } }
    }

    func toggle() { wantsToPlay ? pause() : play() }

    /// `earlier`: how far before `seconds` the player may land, on a keyframe, to start
    /// sooner; it never lands later than asked.
    func seek(to seconds: Double, precise: Bool = false, earlier: Double = 0) {
        let t = max(0, duration > 0 ? min(seconds, duration) : seconds)
        if reloadIfFailed(at: t, autoplay: wantsToPlay) { return }
        currentTime = t
        seeksInFlight += 1
        let tol = precise ? CMTime.zero : CMTime(seconds: 0.5, preferredTimescale: 600)
        let before = earlier > 0 ? CMTime(seconds: earlier, preferredTimescale: 600) : tol
        let after = earlier > 0 ? CMTime.zero : tol
        player.seek(to: CMTime(seconds: t, preferredTimescale: 600), toleranceBefore: before, toleranceAfter: after) { [weak self] done in
            Task { @MainActor in
                guard let self else { return }
                self.seeksInFlight = max(0, self.seeksInFlight - 1)
                // Report where the player landed once the last seek is done.
                guard done, self.seeksInFlight == 0, !self.isScrubbing else { return }
                let now = self.player.currentTime().seconds
                if now.isFinite { self.currentTime = now }
            }
        }
    }


    /// Position for a playhead that moves every frame: the player's own clock while it
    /// plays, `currentTime` (updated four times a second) otherwise.
    var liveTime: Double {
        guard isPlaying, !isScrubbing, pendingStart == nil, seeksInFlight == 0 else { return currentTime }
        let t = player.currentTime().seconds
        return t.isFinite ? t : currentTime
    }

    // MARK: Scrubbing

    private var scrubTarget: Double?
    private var scrubSeeking = false

    /// Follows a finger on a scrub bar: the picture jumps along, one seek at a time and always
    /// to the latest position, so seeks never pile up behind the finger. Playback holds until
    /// `endScrub`.
    func scrub(to seconds: Double) {
        if !isScrubbing {
            isScrubbing = true
            player.pause()
        }
        currentTime = max(0, duration > 0 ? min(seconds, duration) : seconds)
        scrubTarget = currentTime
        scrubNext()
    }

    private func scrubNext() {
        guard !scrubSeeking, let t = scrubTarget else { return }
        scrubTarget = nil
        scrubSeeking = true
        let tol = CMTime(seconds: 0.25, preferredTimescale: 600)
        player.seek(to: CMTime(seconds: t, preferredTimescale: 600), toleranceBefore: tol, toleranceAfter: tol) { [weak self] _ in
            Task { @MainActor in
                self?.scrubSeeking = false
                self?.scrubNext()
            }
        }
    }

    /// Lets go of the scrub bar: lands exactly there and plays on if it was playing.
    func endScrub(at seconds: Double) {
        scrubTarget = nil
        isScrubbing = false
        seek(to: seconds, precise: true)
        if wantsToPlay {
            player.defaultRate = rate
            player.play()
        }
    }

    /// Exact, so the position does not snap back to a nearby keyframe once the seek lands.
    func skip(_ delta: Double) { seek(to: currentTime + delta, precise: true) }

    func setRate(_ r: Float) {
        rate = r
        player.defaultRate = r
        if wantsToPlay { player.rate = r }
    }

    func stop() {
        watchdog?.cancel()
        watchdog = nil
        wantsToPlay = false
        player.pause()
        player.replaceCurrentItem(with: nil)
        sizeObserver = nil
        videoSize = .zero
    }
}

struct PlayerLayerView: UIViewRepresentable {
    let player: AVPlayer
    var gravity: AVLayerVideoGravity = .resizeAspect
    /// Called with whether the layer has a frame to show. The player's clock can run
    /// while the layer is still (or again, after the app was in the background) empty.
    var onReadyForDisplay: ((Bool) -> Void)? = nil
    /// Clear lets what is underneath (a thumbnail) show until the player has a frame.
    var background: UIColor = .black

    func makeUIView(context: Context) -> PlayerUIView {
        let v = PlayerUIView()
        v.backgroundColor = background
        // Touches go to SwiftUI (pinch to zoom, taps). Zoomed in, this view reaches past its
        // frame; taking touches there would swallow taps on buttons above it (Back).
        v.isUserInteractionEnabled = false
        v.playerLayer.player = player
        v.playerLayer.videoGravity = gravity
        v.onReady = onReadyForDisplay
        return v
    }

    func updateUIView(_ v: PlayerUIView, context: Context) {
        // Only on a real change: setting the layer's player or gravity again on every redraw
        // can make the picture flash, which showed on the Mac with a paused video.
        if v.playerLayer.player !== player { v.playerLayer.player = player }
        if v.playerLayer.videoGravity != gravity { v.playerLayer.videoGravity = gravity }
        v.onReady = onReadyForDisplay
    }

    final class PlayerUIView: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
        private var observation: NSKeyValueObservation?
        var onReady: ((Bool) -> Void)? {
            didSet {
                guard (onReady == nil) != (observation == nil) else { return }
                observation = onReady == nil ? nil : playerLayer.observe(\.isReadyForDisplay, options: [.initial, .new]) { [weak self] layer, _ in
                    let ready = layer.isReadyForDisplay
                    DispatchQueue.main.async { self?.onReady?(ready) }
                }
            }
        }
    }
}

/// The speeds a recording plays at, as in Frigate's player, and faster for skimming.
enum PlaybackRate {
    static let rates: [Float] = [0.5, 1, 2, 4, 8, 16]
    static func title(_ r: Float) -> String { r == 0.5 ? "½x" : "\(Int(r))x" }
}

/// Behind the controls at the bottom of every full screen (Live, Playback, an event, an export):
/// from clear to dark, no band with a hard edge. One value, so they look alike.
enum FullscreenShade {
    static let gradient = LinearGradient(stops: [.init(color: .clear, location: 0),
                                                 .init(color: .black.opacity(0.55), location: 0.35),
                                                 .init(color: .black.opacity(0.75), location: 1)],
                                         startPoint: .top, endPoint: .bottom)
}

extension View {
    /// The controls at the bottom of a full-screen recording: room above them for the shade to
    /// fade in, and the shade behind them down to the screen's edges.
    func fullscreenBottomShade() -> some View {
        padding(.top, 28)
            .background(FullscreenShade.gradient.ignoresSafeArea(edges: [.bottom, .horizontal]))
    }
}

/// The play/pause button of the bar: the one filled accent circle.
struct PlaybackPlayButton: View {
    let isPlaying: Bool
    var spread = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                .font(.system(size: 18, weight: .bold))
                .foregroundStyle(Theme.onColor)
                // Swapped at once: animated, the icon drifted out of its circle while the
                // screen opened.
                .transaction { $0.animation = nil }
                .frame(width: 44, height: 44)
                .background(Theme.accent, in: Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(isPlaying ? "Pause" : "Play")
        .frame(maxWidth: spread ? .infinity : 60)
    }
}

/// The controls in the bar under a recording: sound, back 10 s, play/pause, forward 10 s and the
/// speed, then what the screen adds (saving, full screen). Shared by every recording screen
/// (playback, an event, an export), in the bar under the video and in full screen, so they look
/// and work the same.
struct PlaybackBarButtons<Trailing: View>: View {
    let player: RecordingPlayer
    /// Phone: the buttons share the width. Wide: fixed places, what the screen adds at the end.
    var spread = true
    /// Play/pause; the playback screen also jumps over gaps.
    var togglePlay: (() -> Void)? = nil
    /// Wide: room between the buttons and `trailing`. Off when the screen fills that room itself.
    var gap = true
    @ViewBuilder var trailing: () -> Trailing

    var body: some View {
        HStack(spacing: 0) {
            PlaybackBarButton(systemImage: player.muted ? "speaker.slash" : "speaker.wave.2",
                              label: player.muted ? "Unmute" : "Mute", spread: spread) { player.muted.toggle() }
            PlaybackBarButton(systemImage: "gobackward.10", label: "Back 10 seconds", spread: spread) { player.skip(-10) }
            PlaybackPlayButton(isPlaying: player.wantsToPlay, spread: spread) { (togglePlay ?? player.toggle)() }
            PlaybackBarButton(systemImage: "goforward.10", label: "Forward 10 seconds", spread: spread) { player.skip(10) }
            Menu {
                ForEach(PlaybackRate.rates, id: \.self) { r in
                    MenuCheck(PlaybackRate.title(r), isOn: player.rate == r) { player.setRate(r) }
                }
            } label: {
                PlaybackBarIcon { Text(PlaybackRate.title(player.rate)).font(.system(size: 17, weight: .semibold)) }
            }
            .accessibilityLabel("Playback speed")
            .frame(maxWidth: spread ? .infinity : 60)
            if !spread && gap { Spacer(minLength: 24) }
            trailing()
        }
    }
}

/// One look for every button in the bar: one size, weight and colour; only play stands out.
struct PlaybackBarIcon<Icon: View>: View {
    @ViewBuilder var icon: () -> Icon
    var body: some View {
        icon()
            .font(.system(size: 21, weight: .medium))
            .foregroundStyle(Theme.text)
            .frame(width: 44, height: 44)
            .contentShape(Rectangle())
    }
}

struct PlaybackBarButton: View {
    let systemImage: String
    let label: LocalizedStringKey
    var spread = true
    let action: () -> Void
    var body: some View {
        Button(action: action) { PlaybackBarIcon { Image(systemName: systemImage) } }
            .buttonStyle(.plain)
            .accessibilityLabel(label)
            .frame(maxWidth: spread ? .infinity : 60)
    }
}

/// A thin seek line on the bottom edge of a recording for the event that plays, from the
/// event's start to its end (#61): the day's timeline is too coarse to find a moment in an
/// event of a few seconds. Always a line, so it takes nothing from the picture; with the
/// controls up it gets a knob and can be dragged, with the position in the event above it.
/// The knob sits on the line and so reaches 7 points below the picture: put the line on a video
/// after its clip shape, with at least that much room before what comes under it.
struct EventSeekLine: View {
    /// Where the event starts and ends in the recording (wall-clock seconds).
    let start: Double
    let end: Double
    /// The playhead (wall-clock seconds).
    let time: Double
    /// The controls are up: show the knob and take touches.
    let active: Bool
    /// While dragging: the moment under the finger, to show its preview.
    let onScrub: (Double) -> Void
    /// Released: play from there.
    let onScrubEnd: (Double) -> Void
    var onUse: () -> Void = {}

    @State private var dragging = false

    /// Events longer than this get no seek line; the timeline is better for those (Frigate
    /// sometimes closes an event only after a restart, days later).
    static let maxLength: Double = 3600
    /// The touch area above the line.
    static let height: CGFloat = 32

    /// The player is playing at `rate`: the line then runs on the screen's clock (#61). The player
    /// reports its time only four times a second, and not at even moments, so following those
    /// reports moves the line in uneven steps.
    var running = false
    var rate: Double = 1

    /// The clock's starting point: a playhead time and when it held.
    @State private var anchorTime: Double = 0
    @State private var anchorDate = Date()

    var body: some View {
        let length = max(end - start, 1)
        let elapsed = min(length, max(0, time - start))
        TimelineView(.animation(paused: !running || dragging)) { context in
            let shown = running && !dragging ? clockTime(at: context.date) : time
            line(length: length, progress: min(1, max(0, shown - start) / length))
        }
        .onAppear { anchor(at: time) }
        .onChange(of: time) { _, t in follow(t) }
        .onChange(of: running) { anchor(at: time) }
        .onChange(of: rate) { anchor(at: time) }
        .frame(height: Self.height)
        .onPicture()
        .accessibilityElement()
        .accessibilityLabel("Position in event")
        .accessibilityValue(Text("\(FrigateFormat.duration(elapsed)) of \(FrigateFormat.duration(length))"))
        .accessibilityAdjustableAction { direction in
            let step = direction == .increment ? 5.0 : -5.0
            onScrubEnd(min(end, max(start, time + step)))
            onUse()
        }
    }

    private func clockTime(at date: Date) -> Double {
        // Never far ahead of the player: it may wait for data without saying so yet.
        min(anchorTime + date.timeIntervalSince(anchorDate) * rate, time + 0.5)
    }

    private func anchor(at t: Double) {
        anchorTime = t
        anchorDate = Date()
    }

    /// A new report from the player: nudge the clock a little towards it, so the line keeps an
    /// even pace; a jump (a seek, the next recording) moves it at once.
    private func follow(_ t: Double) {
        let now = Date()
        let predicted = anchorTime + now.timeIntervalSince(anchorDate) * rate
        guard running, abs(t - predicted) < 0.5 else { return anchor(at: t) }
        anchorTime = predicted + (t - predicted) * 0.1
        anchorDate = now
    }

    private func line(length: Double, progress: Double) -> some View {
        let elapsed = progress * length
        let line: CGFloat = dragging ? 5 : 3
        return GeometryReader { geo in
            let w = geo.size.width
            let at = { (x: CGFloat) in start + Double(max(0, min(1, x / max(w, 1)))) * length }
            ZStack(alignment: .bottomLeading) {
                Color.clear
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0)
                        .onChanged { v in dragging = true; onScrub(at(v.location.x)); onUse() }
                        .onEnded { v in dragging = false; onScrubEnd(at(v.location.x)); onUse() })
                    .allowsHitTesting(active || dragging)
                Rectangle().fill(.white.opacity(0.3)).frame(height: line)
                Rectangle().fill(Theme.accent).frame(width: progress * w, height: line)
                // Kept on screen at the ends: the video runs to the screen's edges.
                Circle().fill(.white).frame(width: 16, height: 16)
                    .offset(x: min(max(progress * w - 8, 0), w - 16), y: 8 - line / 2)
                    .opacity(active || dragging ? 1 : 0)
                if dragging {
                    Text("\(FrigateFormat.duration(elapsed)) / \(FrigateFormat.duration(length))")
                        .font(.system(size: 12, weight: .semibold).monospacedDigit())
                        .foregroundStyle(.white)
                        .padding(.horizontal, 8).frame(height: 24)
                        .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 6))
                        .fixedSize()
                        .position(x: min(max(progress * w, 44), w - 44), y: 0)
                }
            }
            .animation(.easeOut(duration: 0.15), value: dragging)
            .animation(.easeOut(duration: 0.25), value: active)
        }
    }
}

/// A clip's seek bar across the full width, with the position and the length under it and, for an
/// event, the time of day there too and the event marked on the bar. In the card under the video
/// and in full screen on the event and export screens; playback has the thin `EventSeekLine` instead.
struct ClipSeekBar: View {
    let player: RecordingPlayer
    /// The time of day of the picture, for an event.
    var clock: String? = nil
    /// The part to mark, in the clip's seconds.
    var band: (Double, Double)? = nil

    var body: some View {
        VStack(spacing: -2) {
            GeometryReader { geo in
                let w = geo.size.width
                let total = max(player.duration, 0.1)
                // Redrawn every frame while playing, so the dot glides instead of stepping.
                TimelineView(.animation(paused: !player.isPlaying || player.isScrubbing)) { _ in
                    let progress = min(1, player.liveTime / total)
                    ZStack(alignment: .leading) {
                        Capsule().fill(Theme.controlBorder).frame(height: 4)
                        if let band {
                            let from = max(0, min(1, band.0 / total))
                            // At least a sliver: in an hour of video a short event is under a pixel.
                            let to = min(1, max(from + 4 / max(w, 1), band.1 / total))
                            RoundedRectangle(cornerRadius: 3).fill(Theme.warning.opacity(0.28))
                                .frame(width: max(0, (to - from) * w), height: 14)
                                .offset(x: from * w)
                        }
                        Capsule().fill(Theme.accent).frame(width: progress * w, height: 4)
                        Circle().fill(.white).frame(width: 16, height: 16)
                            .shadow(color: .black.opacity(0.25), radius: 2, y: 1)
                            .offset(x: min(max(progress * w - 8, 0), w - 16))
                    }
                }
                .frame(height: 32)
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0)
                    .onChanged { v in player.scrub(to: max(0, min(1, v.location.x / w)) * total) }
                    .onEnded { v in player.endScrub(at: max(0, min(1, v.location.x / w)) * total) })
            }
            .frame(height: 32)
            HStack {
                if let clock { Text(clock) }
                Spacer()
                Text("\(FrigateFormat.duration(player.currentTime)) / \(FrigateFormat.duration(player.duration))")
            }
        }
        .font(.system(size: 12, weight: .medium).monospacedDigit())
        .foregroundStyle(Theme.textSecondary)
    }
}

/// Enters or leaves full screen over a video; Escape leaves it on the Mac.
struct FullscreenButton: View {
    let isOn: Bool
    var size: CGFloat = 36
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: isOn ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
                .font(.system(size: size * 0.42, weight: .semibold))
                // Swapped at once: animated, the old arrows stayed in place while the screen moved.
                .transaction { $0.animation = nil }
                .foregroundStyle(.white)
                .frame(width: size, height: size)
                .background(.black.opacity(0.6), in: Circle())
                .onPicture()
        }
        .buttonStyle(.plain)
        .accessibilityLabel(isOn ? "Exit full screen" : "Full screen")
        .help(Text(isOn ? "Exit full screen" : "Full screen"))
    }
}

/// Round translucent button used over video.
struct OverlayButton: View {
    let systemImage: String
    var size: CGFloat = 44
    var label: LocalizedStringKey
    /// Waiting for the server: a spinner instead of the icon, and no second tap.
    var busy = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Group {
                if busy { ProgressView().tint(.white) } else { Image(systemName: systemImage) }
            }
            .font(.system(size: size * 0.4, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(.black.opacity(0.6), in: Circle())
            .onPicture()
        }
        .disabled(busy)
        .accessibilityLabel(label)
    }
}

/// Presents a share sheet for files or images.
struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController {
        let vc = UIActivityViewController(activityItems: items, applicationActivities: nil)
        // The Mac shows sharing as a see-through menu. In the app's dark look its white text
        // is unreadable over a bright video; the Mac's own appearance makes it a normal menu.
        if ProcessInfo.processInfo.isMacCatalystApp {
            vc.overrideUserInterfaceStyle = UIScreen.main.traitCollection.userInterfaceStyle
        }
        return vc
    }
    func updateUIViewController(_ vc: UIActivityViewController, context: Context) {}
}

struct ShareItem: Identifiable {
    let id = UUID()
    let items: [Any]
}
