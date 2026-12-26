import SwiftUI

struct EventDetailView: View {
    let route: EventRoute
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var item: ReviewItem
    @State private var player = RecordingPlayer()
    /// iPhone Duo half folded on a table.
    @State private var tabletop = false
    @State private var events: [FrigateEvent] = []
    @State private var timeline: [TimelineEntry] = []
    @State private var share: ShareItem?
    @State private var saveRequest: SaveToFrigateRequest?
    @State private var downloading = false
    /// Marking reviewed or deleting is under way on the server.
    @State private var reviewing = false
    /// A GenAI description was requested and has not arrived yet.
    @State private var describing = false
    @State private var deleting = false
    @State private var confirmDelete = false
    @State private var exporter = ClipExporter()
    @State private var errorMessage: String?
    /// Frigate kept no recording for this item (e.g. retention expired or the camera was down).
    @State private var noRecording = false
    /// Landscape: the controls drawn over the video; they hide by themselves during playback.
    @State private var overlayVisible = true
    @State private var overlayToken = 0
    /// The pointer rests on the controls over the video: keep them.
    @State private var pointerOnControls = false
    /// iPad and Mac: the video fills the window with the landscape controls; same player.
    @State private var fullscreen = false
    /// The tracked object whose snapshot is shown large.
    @State private var snapshotEvent: FrigateEvent?
    @State private var lastPointerKeep = Date.distantPast

    /// Seconds of recording before and after the review item or object: Frigate's REVIEW_PADDING.
    private let padding: Double = 4

    init(route: EventRoute) {
        self.route = route
        _item = State(initialValue: route.review)
    }

    private var conn: ServerConnection? { model.connection(for: route.serverID) }
    private var isReviewed: Bool { item.hasBeenReviewed || model.reviewedIDs.contains(item.id) }
    private var client: FrigateClient? { conn?.client }
    private var isAdmin: Bool { conn?.isAdmin == true }
    /// Frigate's annotation offset for this camera, so detections line up with the recording.
    private var offset: Double { conn?.config?.cameras[item.camera]?.annotationOffset ?? 0 }

    /// Opened on one object: just that object, freshly loaded if it was still going.
    private var focus: FrigateEvent? {
        guard let f = route.focusEvent else { return nil }
        return events.first { $0.id == f.id } ?? f
    }

    /// What the video covers, as in Frigate's web app: a review item from its start to its end
    /// (the review page, and Frigate's own export of it), an object from Explore from when it was
    /// first to last seen in the recording (its tracking details). The padding goes around it.
    private var activityStart: Double {
        if let focus { return focus.startTime + offset }
        // Review times are detection times too: in the recording they happen `offset` from them.
        return item.startTime + offset
    }
    private var activityEnd: Double {
        let now = Date().timeIntervalSince1970
        // Capped at 10 minutes: a parked car can be tracked, or a review item left open, for hours.
        if let focus { return min(focus.endTime ?? now, now, focus.startTime + 600) + offset }
        return min(item.endTime ?? now, now, item.startTime + 600) + offset
    }
    /// Whole seconds, as the /vod endpoint uses, so the event range lines up with the video.
    private var clipStart: Double { (activityStart - padding).rounded(.down) }
    private var clipEnd: Double { min(activityEnd + padding, Date().timeIntervalSince1970) }

    /// Where the player's time 0 is, fixed when the video loads (the clip's end can still move
    /// while an event is in progress).
    @State private var videoStart: Double?
    private var origin: Double { videoStart ?? clipStart }

    private var isLandscape: Bool { verticalSizeClass == .compact && horizontalSizeClass != .regular }

    var body: some View {
        Group {
            // Full screen wins over the tabletop layout, as in playback.
            if fullscreen || (isLandscape && !tabletop) { landscapeBody.onPicture().transition(.opacity) } else if tabletop { tabletopBody } else { portraitBody.transition(.opacity) }
        }
        .onTabletop($tabletop)
        .statusBarHidden(tabletop || fullscreen)
        .keepsScreenOn()
        // Keyboard, as in Frigate's player: arrows seek, Space plays and pauses; Esc leaves
        // full screen or goes back.
        .screenKeys(refresh: noRecording) {
            ScreenKeys.Actions(back: { if fullscreen { setFullscreen(false) } else { dismiss() } },
                               seek: noRecording ? nil : { player.skip($0) },
                               togglePlay: { player.toggle() }, isPlaying: { player.wantsToPlay },
                               toggleMute: noRecording ? nil : { player.muted.toggle() }, isMuted: { player.muted })
        }
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .sheet(item: $share) { ShareSheet(items: $0.items) }
        .saveToFrigateSheet($saveRequest, exporter: exporter)
        // On the screen itself, not in the objects row: that row sits in a layout that is
        // rebuilt as the window changes, and on the Mac the sheet then would not close.
        .sheet(item: $snapshotEvent) { e in
            SnapshotViewer(event: e, client: client, cameraName: conn?.config?.cameras[e.camera]?.displayName,
                           onClose: { snapshotEvent = nil })
        }
        .overlay(alignment: .top) { ExportToast(exporter: exporter) }
        .alert("Delete this review item and its recordings?", isPresented: $confirmDelete) {
            Button("Cancel", role: .cancel) {}
            Button("Delete", role: .destructive) { Task { await delete() } }
        } message: {
            Text("\(item.labels.first.map(FrigateFormat.labelName)?.capitalizedFirst ?? L("Event")) at \(FrigateFormat.time(item.start, seconds: true))")
        }
        .alert("Something went wrong", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(errorMessage ?? "") }
        .task { await load() }
        // The controls over the video hide after 4 seconds of playback without use.
        .task(id: overlayToken) {
            try? await Task.sleep(for: .seconds(4))
            guard !Task.isCancelled, player.wantsToPlay, !player.isScrubbing else { return }
            if MenuPresence.isShowing { overlayToken += 1; return }
            if pointerOnControls { overlayToken += 1; return }
            withAnimation(.easeOut(duration: 0.25)) { overlayVisible = false }
        }
        // Paused (also at the end): bring the controls back.
        .onChange(of: player.wantsToPlay) { _, playing in
            if !playing { withAnimation(.easeOut(duration: 0.2)) { overlayVisible = true } }
        }
        .onDisappear {
            player.stop()
            if fullscreen {
                if turnsForFullscreen { rotate(to: .portrait) } else { model.immersive = false }
            }
        }
        // Turned back upright by hand: full screen on the phone ends with it.
        // An upright picture is full screen that way too, so it stays.
        .onChange(of: isLandscape) { _, landscape in if !landscape && fullscreen && turnsForFullscreen && !isUpright { fullscreen = false } }
        .onChange(of: model.immersive) { _, on in if !on && fullscreen { setFullscreen(false) } }
        // Closed (iPhone Duo) in full screen: the phone's layout is full screen when held sideways.
        .onChange(of: horizontalSizeClass) { _, size in if size != .regular && fullscreen { setFullscreen(false) } }
    }

    /// iPhone Duo half folded on a table: the clip on the upper half, the rest below.
    private var tabletopBody: some View {
        TabletopLayout {
            videoPlayer
        } bottom: {
            VStack(spacing: 0) {
                header.padding(.top, 8)
                controlBar
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        info
                        tiles
                        analysis
                        describe
                        objects
                        lifecycle
                    }
                    .padding(.bottom, 16)
                }
                actions
            }
        }
        .screenBackground()
    }

    private var portraitBody: some View {
        VStack(spacing: 0) {
            header
            if horizontalSizeClass == .regular {
                // iPad and Mac: video and scrubber beside the details.
                WideDetailLayout(aspect: conn?.config?.cameras[item.camera]?.aspectRatio ?? 16 / 9, reserve: 104) {
                    VStack(spacing: 0) {
                        videoPlayer
                        controlBar
                    }
                } details: {
                    info
                    tiles
                    analysis
                    describe
                    objects
                } extra: {
                    lifecycle
                } actions: {
                    actions
                }
            } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    videoPlayer
                    controlBar
                    info
                    tiles
                    analysis
                    describe
                    objects
                    lifecycle
                }
                .padding(.bottom, 16)
            }
            actions
            }
        }
        .screenBackground()
    }

    // MARK: Landscape

    /// Full-screen video. A tap shows or hides the controls; they hide by themselves after
    /// 4 seconds of playback without touches.
    private var landscapeBody: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            PlayerLayerView(player: player.player)
                .zoomable(contentAspect: player.videoAspect)
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture {
                    withAnimation(.easeOut(duration: 0.2)) { overlayVisible.toggle() }
                    keepOverlay()
                }
                // With a mouse (Mac, iPad with trackpad) the controls come back when the pointer
                // moves over the video; a click or tap toggles them as on a touch screen.
                .onContinuousHover { phase in
                    guard case .active = phase else { return }
                    pointerMoved()
                }
            playerStatus(showPlay: false)
            landscapeOverlay.fadingControls(overlayVisible)
        }
        .statusBarHidden(true)
        .persistentSystemOverlays(.hidden)
    }

    private func keepOverlay() { overlayToken += 1 }

    /// The pointer moved over the video (Mac, trackpad): show the controls and keep them. At
    /// most twice a second, and not while a sheet is open: every move used to change the
    /// screen's state, so on the Mac it was redrawn without pause (a paused video flickered,
    /// and a sheet over it did not close until the window lost focus).
    private func pointerMoved() {
        guard snapshotEvent == nil, share == nil else { return }
        if !overlayVisible { withAnimation(.easeOut(duration: 0.25)) { overlayVisible = true } }
        let now = Date()
        guard now.timeIntervalSince(lastPointerKeep) > 0.5 else { return }
        lastPointerKeep = now
        keepOverlay()
    }

    /// iPhone (not half folded): full screen is the landscape view, as in playback.
    private var turnsForFullscreen: Bool { horizontalSizeClass != .regular && !tabletop }

    /// A picture taller than wide (a doorbell): full screen keeps the phone upright (#72).
    private var isUpright: Bool {
        (player.videoAspect ?? conn?.config?.cameras[item.camera]?.aspectRatio ?? 16 / 9) < 1
    }

    private func setFullscreen(_ on: Bool) {
        // The controls show on the way in, so the way back out is in view.
        overlayVisible = true
        if turnsForFullscreen {
            // iPhone: turn the screen, as playback does; turning it back by hand ends it too.
            fullscreen = on
            if !(on && isUpright) { rotate(to: on ? .landscapeRight : .portrait) }
            keepOverlay()
            return
        }
        // Mac: the window animates into full screen itself; animating the layout as well made
        // the controls jump about.
        let animation: Animation? = ProcessInfo.processInfo.isMacCatalystApp ? nil : .easeInOut(duration: 0.3)
        withAnimation(animation) { fullscreen = on; model.immersive = on }
        keepOverlay()
    }

    private func rotate(to orientation: UIInterfaceOrientationMask) {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            scene.requestGeometryUpdate(.iOS(interfaceOrientations: orientation)) { _ in }
        }
    }

    /// Full screen on a phone held upright: no room for everything on one line at the top.
    private var isNarrow: Bool { horizontalSizeClass != .regular && !isLandscape }

    private var overlayTimeLabel: some View {
        timeLabel
            .font(.system(size: 13, weight: .semibold).monospacedDigit())
            .padding(.horizontal, 10).padding(.vertical, 5)
            .background(.black.opacity(0.55), in: Capsule())
            .onPicture()
    }

    private var landscapeOverlay: some View {
        VStack(spacing: 0) {
            VStack(spacing: 4) {
            HStack(spacing: 10) {
                if fullscreen {
                    FullscreenButton(isOn: true, size: 40) { setFullscreen(false) }
                        .keyboardShortcut(.cancelAction)
                } else {
                    Button { dismiss() } label: {
                        Image(systemName: "chevron.left").font(.system(size: 20, weight: .semibold)).frame(width: 44, height: 44)
                    }
                    .accessibilityLabel("Back")
                }
                VStack(alignment: .leading, spacing: 1) {
                    Text(conn?.config?.cameras[item.camera]?.displayName ?? FrigateFormat.prettyName(item.camera))
                        .font(.system(size: 15, weight: .semibold))
                    Text(timeRange).font(.system(size: 12)).foregroundStyle(Theme.textSecondary)
                }
                .lineLimit(1)
                if !isNarrow { ForEach(shownLabels, id: \.self) { LabelTag(label: $0, size: 12) } }
                Spacer(minLength: 0)
                if videoShowing && !isNarrow { overlayTimeLabel }
                Button { Task { await markReviewed() }; keepOverlay() } label: {
                    HStack(spacing: 5) {
                        if reviewing { ProgressView().controlSize(.small).tint(Theme.onColor) }
                        else { Image(systemName: isReviewed ? "checkmark.circle.fill" : "checkmark.circle") }
                        if !isNarrow { Text("Reviewed") }
                    }
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(isReviewed ? Theme.textSecondary : Theme.onColor)
                    .padding(.horizontal, 12).frame(height: 34)
                    .background(isReviewed ? Color.white.opacity(0.12) : Theme.accent, in: Capsule())
                }
                .buttonStyle(.plain)
                .disabled(isReviewed || reviewing)
                .accessibilityLabel("Reviewed")
                Button { Task { await download() }; keepOverlay() } label: {
                    Group {
                        if downloading { ProgressView().tint(.white) } else { Image(systemName: "square.and.arrow.up") }
                    }
                    .font(.system(size: 19, weight: .medium)).frame(width: 44, height: 44)
                }
                .accessibilityLabel("Share clip")
                if isAdmin {
                    Button { confirmDelete = true; keepOverlay() } label: {
                        Group {
                            if deleting { ProgressView().tint(.white) } else { Image(systemName: "trash").foregroundStyle(Theme.destructive) }
                        }
                        .font(.system(size: 18, weight: .medium)).frame(width: 44, height: 44)
                    }
                    .disabled(deleting)
                    .accessibilityLabel("Delete")
                }
            }
            if isNarrow {
                HStack(spacing: 6) {
                    ForEach(shownLabels, id: \.self) { LabelTag(label: $0, size: 12) }
                    Spacer(minLength: 0)
                    overlayTimeLabel.opacity(videoShowing ? 1 : 0)
                }
                .padding(.horizontal, 8).padding(.bottom, 8)
            }
            }
            .foregroundStyle(Theme.text)
            .padding(.horizontal, 8)
            // Mac full screen: below the window buttons, which sit in the top-left corner.
            .padding(.top, fullscreen && ProcessInfo.processInfo.isMacCatalystApp ? 26 : 0)
            .background(Color.black.opacity(0.75).ignoresSafeArea(edges: [.top, .horizontal]))
            .onPicture()
            .pointerOver($pointerOnControls)

            // The buttons are in the bar at the bottom, as under the video.
            Spacer(minLength: 0)

            // The card floats over the picture; no band behind it.
            fullscreenControls
                .onPicture()
                .pointerOver($pointerOnControls)
                .simultaneousGesture(TapGesture().onEnded { keepOverlay() })
                .onChange(of: player.isScrubbing) { _, _ in keepOverlay() }
        }
    }

    // MARK: Header

    private var header: some View {
        HStack {
            // Only the arrow, like every other screen.
            Button { dismiss() } label: {
                BackButtonLabel()
            }
            .accessibilityLabel("Back")
            .clearOfWindowControls(.leading)
            Spacer(minLength: 8)
            HeaderTitle(title: conn?.config?.cameras[item.camera]?.displayName ?? FrigateFormat.prettyName(item.camera),
                        subtitle: timeRange)
            Spacer(minLength: 8)
            Button { openRecordings() } label: {
                HeaderIconLabel(systemName: "clock.arrow.circlepath")
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Open in recordings")
            .help("Open in recordings")
            // Not disabled while loading: that would dim the spinner. `download()` ignores a second tap.
            Button { Task { await download() } } label: {
                HeaderIconLabel(systemName: "square.and.arrow.up", loading: downloading)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Share clip")
        }
        .headerBarPadding()
        .padding(.bottom, 8)
    }

    // MARK: Player

    /// Like the playback screen: a tap shows or hides the controls over the video, the
    /// pointer shows them on the Mac, and they hide by themselves during playback.
    private var videoPlayer: some View {
        ZStack {
            PlayerLayerView(player: player.player)
                .zoomable(contentAspect: player.videoAspect)
                // On the video itself, as in playback: on the stack around it the zoom's
                // double-tap swallowed single taps.
                .onTapGesture {
                    withAnimation(.easeOut(duration: 0.2)) { overlayVisible.toggle() }
                    keepOverlay()
                }
            poster
            // Play and pause are in the bar under the video.
            playerStatus(showPlay: false)
        }
        .animation(.easeOut(duration: 0.25), value: videoShowing)
        .onChange(of: player.isPlaying) { _, playing in if playing { videoAppeared = true } }
        .aspectRatio(conn?.config?.cameras[item.camera]?.aspectRatio ?? 16 / 9, contentMode: .fit)
        .frame(maxWidth: .infinity)
        .modifier(UprightVideoHeight(active: horizontalSizeClass != .regular && !tabletop
            && (conn?.config?.cameras[item.camera]?.aspectRatio ?? 16 / 9) < 1))
        .background(Color.black)
        // Rounded beside the details (iPad, Mac).
        .clipShape(RoundedRectangle(cornerRadius: horizontalSizeClass == .regular && !tabletop ? 12 : 0))
        // Date and time at the playhead, as on the playback screen.
        .overlay(alignment: .topLeading) {
            if videoShowing {
                timeLabel
                    .font(.system(size: 12, weight: .semibold).monospacedDigit())
                    .padding(.horizontal, 8).frame(height: VideoChip.height)
                    .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 6))
                    .onPicture()
                    // Fades after a few seconds, as on the playback screen (#55); a tap brings it back.
                    .fadingControls(overlayVisible || tabletop)
                    .padding(10)
                    .allowsHitTesting(false)
            }
        }
        .onContinuousHover { phase in
            guard case .active = phase else { return }
            pointerMoved()
        }
    }

    /// A still of the object while the video loads, as Frigate shows its snapshot first: on a
    /// remote connection the picture is there at once, the video seconds later.
    @ViewBuilder
    private var poster: some View {
        // The object it was opened on, otherwise the first with a snapshot.
        let shown = focus ?? objectEvents.first { $0.hasSnapshot == true } ?? objectEvents.first
        if !videoShowing, !noRecording, let client {
            RemoteImage(url: shown.map { $0.hasSnapshot == true ? client.cleanSnapshotURL(for: $0) : client.thumbnailURL(for: $0) }
                            ?? client.thumbnailURL(for: item),
                        session: client.session, contentMode: .fit,
                        placeholder: shown.map { client.thumbnailURL(for: $0) } ?? client.thumbnailURL(for: item))
                .allowsHitTesting(false)
                .transition(.opacity)
        }
    }

    /// Once frames are on screen the still goes, and stays gone when paused.
    private var videoShowing: Bool { videoAppeared }
    @State private var videoAppeared = false

    /// Date and time at the playhead, with a pause icon while paused, as on the playback screen.
    private var timeLabel: some View {
        let t = Date(timeIntervalSince1970: origin + player.currentTime)
        return HStack(spacing: 5) {
            if !player.wantsToPlay { Image(systemName: "pause.fill").font(.system(size: 10, weight: .bold)) }
            Text("\(FrigateFormat.dayTitle(t)) · \(FrigateFormat.time(t, seconds: true))")
        }
        .foregroundStyle(.white)
    }

    /// Whether there is something to control: a loaded recording, not an error or a spinner.
    private var canPlay: Bool {
        !(noRecording || player.error != nil || player.isBuffering || player.duration == 0)
    }

    /// No recording, an error, buffering or the play button, drawn over the video.
    @ViewBuilder
    private func playerStatus(showPlay: Bool = true) -> some View {
            if noRecording {
                VStack(spacing: 8) {
                    Image(systemName: "video.slash").font(.system(size: 26))
                    Text("No recording for this event").font(.system(size: 14, weight: .medium))
                }
                .foregroundStyle(.white.opacity(0.85)).padding()
            } else if let error = player.error {
                VStack(spacing: 6) {
                    Image(systemName: "exclamationmark.triangle").font(.title2)
                    Text(error).font(.system(size: 13)).multilineTextAlignment(.center)
                }
                .foregroundStyle(.white).padding()
            } else if player.isBuffering || player.duration == 0 {
                ProgressView().tint(.white)
            } else if showPlay && !player.wantsToPlay {
                OverlayButton(systemImage: "play.fill", size: 56, label: "Play") { player.play() }
            }
    }

    /// Under the video: the clip's seek bar with the event marked and the times under it, over the
    /// same row of buttons as playback, in one card. Always there: an event always has its seek
    /// bar, so nothing moves.
    private var controlBar: some View {
        let wide = horizontalSizeClass == .regular
        return VStack(spacing: 0) {
            seekBar.padding(.horizontal, 10).padding(.top, 6)
            buttonRow(spread: !wide)
        }
            .padding(.horizontal, 4)
            .padding(.vertical, 2)
            .card(radius: 16)
            .padding(.horizontal, wide ? 0 : 12)
            .padding(.top, 10)
    }

    /// Full screen: as every full screen, the buttons in one compact row on a shade at the
    /// bottom, the seek line under them; no card.
    private var fullscreenControls: some View {
        VStack(spacing: 2) {
            buttonRow(spread: false)
            seekBar
        }
        .padding(.horizontal, 12)
        .fullscreenBottomShade()
    }

    /// The bar with the event on it, over the time of day, the position and the length.
    private var seekBar: some View {
        ClipSeekBar(player: player,
                    clock: FrigateFormat.time(Date(timeIntervalSince1970: origin + player.currentTime), seconds: true),
                    band: (activityStart - origin, activityEnd - origin))
            .disabled(!canPlay)
    }

    private func buttonRow(spread: Bool) -> some View {
        PlaybackBarButtons(player: player, spread: spread) {
            // Only into full screen: the way out is the button at the top left, and a phone held
            // sideways is full screen already.
            if !fullscreen && !isLandscape {
                PlaybackBarButton(systemImage: "arrow.up.left.and.arrow.down.right", label: "Full screen", spread: spread) {
                    setFullscreen(true)
                }
            }
        }
        .simultaneousGesture(TapGesture().onEnded { keepOverlay() })
        .disabled(!canPlay)
        .opacity(canPlay ? 1 : 0.4)
    }

    // MARK: Info

    private var info: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                ForEach(shownLabels, id: \.self) { LabelTag(label: $0, size: 12) }
                if !isReviewed, let level = item.data.metadata?.threatLevel { ThreatChip(level: level) }
                Text(item.severity == .alert ? L("Alert") : L("Detection"))
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(Theme.textTertiary)
                    .padding(.horizontal, 8).padding(.vertical, 3)
                    .background(Theme.control, in: RoundedRectangle(cornerRadius: 6))
                    .overlay(RoundedRectangle(cornerRadius: 6).stroke(Theme.controlBorder, lineWidth: 1))
            }
            // The camera and the time are in the top bar.
        }
        .padding(.horizontal, 16)
        .padding(.top, 14)
    }

    /// Opened on one object: that object's label, not the whole item's.
    private var shownLabels: [String] { focus.map { [$0.label] } ?? item.labels }

    private var timeRange: String {
        // The object's own times when opened on one, otherwise the review item's.
        let start = focus.map { Date(timeIntervalSince1970: $0.startTime) } ?? item.start
        let end = focus.map { $0.endTime.map { Date(timeIntervalSince1970: $0) } } ?? item.end
        let day = FrigateFormat.dayTitle(start)
        let s = FrigateFormat.time(start, seconds: true)
        guard let end else { return L("\(day), \(s), in progress") }
        // Frigate sometimes closes an item days later; then show the end date too.
        if !Calendar.current.isDate(end, inSameDayAs: start) {
            return L("\(day), \(s) to \(FrigateFormat.dayTitle(end)) \(FrigateFormat.time(end, seconds: true))")
        }
        return L("\(day), \(s) to \(FrigateFormat.time(end, seconds: true))")
    }

    private var tiles: some View {
        let score = infoEvents.compactMap(\.bestScore).max()
        let zones = FrigateFormat.zoneNames(focus.map { $0.zones ?? [] } ?? item.data.zones, conn?.config?.cameras[item.camera])
        let subLabels = (focus == nil ? item.data.subLabels ?? [] : []) + infoEvents.compactMap { $0.subLabel?.name }.filter { !$0.isEmpty }
        let plates = infoEvents.compactMap(\.recognizedPlate)
        let third: (String, String) = {
            if !plates.isEmpty {
                var seen = Set<String>()
                return (L("PLATE"), plates.filter { seen.insert($0).inserted }.joined(separator: ", "))
            }
            if !subLabels.isEmpty {
                var seen = Set<String>()
                return (L("SUB LABEL"), subLabels.filter { seen.insert($0).inserted }.joined(separator: ", "))
            }
            return (L("DURATION"), focus == nil && item.duration > 3600 ? L("> 1 h") : FrigateFormat.shortDuration(trackedDuration))
        }()
        return HStack(spacing: 8) {
            tile(L("SCORE"), score.map { "\(Int(($0 * 100).rounded()))%" } ?? "–")
            tile(L("ZONES"), zones.isEmpty ? L("None") : zones.joined(separator: ", "))
            tile(third.0, third.1)
        }
        .padding(.horizontal, 16)
        .padding(.top, 16)
    }

    /// GenAI's summary of the review item, as Frigate's "AI Analysis"; on Frigate 0.19 admins
    /// can ask for one (again).
    @ViewBuilder
    private var analysis: some View {
        let ai = item.data.metadata.flatMap { $0.trimmedTitle != nil || !($0.scene ?? "").isEmpty ? $0 : nil }
        let canDescribe = conn.map { c in
            c.isAdmin && c.describesReviewsOnRequest && item.endTime != nil
                && c.config?.cameras[item.camera]?.describesReviews == true
        } ?? false
        if ai != nil || canDescribe {
            VStack(alignment: .leading, spacing: 8) {
                SectionLabel(text: L("AI Analysis"))
                if let ai {
                    VStack(alignment: .leading, spacing: 10) {
                        if let title = ai.trimmedTitle { analysisField(L("Title"), title) }
                        if let scene = ai.scene, !scene.isEmpty { analysisField(L("Description"), scene) }
                        if let c = ai.confidence { analysisField(L("Score"), "\(Int((c * 100).rounded()))%") }
                        analysisField(L("Concerns"), concerns(ai))
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 14).padding(.vertical, 12)
                    .card(radius: 12)
                }
                if canDescribe {
                    Button { Task { await requestDescription() } } label: {
                        HStack(spacing: 6) {
                            if describing { ProgressView().controlSize(.mini) } else { Image(systemName: "sparkles") }
                            Text(ai == nil ? L("Generate description") : L("Generate again"))
                        }
                        .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.text)
                        .padding(.horizontal, 14).frame(height: 36)
                        .background(Theme.control, in: Capsule())
                        .overlay(Capsule().stroke(Theme.controlBorder, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                    .disabled(describing)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 16)
        }
    }

    /// Asks Frigate for a GenAI description, then waits for it to land in the item (up to two
    /// minutes); the button keeps its spinner meanwhile.
    private func requestDescription() async {
        guard let client else { return }
        describing = true
        defer { describing = false }
        let before = item.data.metadata?.scene
        do {
            try await client.requestReviewDescription(item.id)
        } catch {
            errorMessage = L("Failed to request description: \(error.localizedDescription)")
            return
        }
        for _ in 0..<40 {
            try? await Task.sleep(for: .seconds(3))
            if Task.isCancelled { return }
            if let fresh = try? await client.review(id: item.id), let scene = fresh.data.metadata?.scene,
               !scene.isEmpty, scene != before {
                item.data.metadata = fresh.data.metadata
                return
            }
        }
    }

    /// The threat level and any other concerns, one per line, as Frigate lists them.
    private func concerns(_ ai: ReviewItem.GenAISummary) -> String {
        var list: [String] = []
        if let level = ai.threatLevel, level > 0 { list.append(level >= 2 ? L("Security concern") : L("Needs review")) }
        list += ai.otherConcerns ?? []
        return list.isEmpty ? L("None") : list.map { "• \($0)" }.joined(separator: "\n")
    }

    private func analysisField(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.system(size: 12)).foregroundStyle(Theme.textSecondary)
            Text(value).font(.system(size: 14)).foregroundStyle(Theme.text).textSelection(.enabled)
        }
    }

    /// Opened on one object: its description and Find similar, as Frigate's tracked object details.
    @ViewBuilder
    private var describe: some View {
        if let focus { ObjectDescriptionSection(serverID: route.serverID, event: focus) }
    }

    // MARK: Objects

    /// What the score, sub label and plate tiles describe: the object opened from Explore, or all.
    private var infoEvents: [FrigateEvent] { focus.map { [$0] } ?? events }

    /// Opened on one object, other objects of the event show when they were tracked within this
    /// many seconds of it: the video's own margin, so each one shown is in the video.
    private var nearbySeconds: Double { padding }

    /// The tracked objects in this event with their snapshots; the one opened from Explore first,
    /// then only those near it in time.
    private var objectEvents: [FrigateEvent] {
        var list = events.sorted { $0.startTime < $1.startTime }
        if let focus {
            let from = focus.startTime - nearbySeconds
            let to = (focus.endTime ?? Date().timeIntervalSince1970) + nearbySeconds
            list = list.filter { $0.id == focus.id || ($0.startTime <= to && ($0.endTime ?? .infinity) >= from) }
        }
        guard let id = route.focusEvent?.id, let i = list.firstIndex(where: { $0.id == id }) else { return list }
        var out = list
        out.insert(out.remove(at: i), at: 0)
        return out
    }

    @ViewBuilder
    private var objects: some View {
        let list = objectEvents
        if !list.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                SectionLabel(text: L("Objects")).padding(.horizontal, 16)
                if horizontalSizeClass == .regular {
                    // iPad and Mac: the column has room for the cards side by side and below
                    // each other, none cut off at the edge.
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 200), spacing: 10)], spacing: 10) {
                        ForEach(list) { e in objectCard(e, fill: true) }
                    }
                    .padding(.horizontal, 16)
                } else {
                    // Runs to the screen edge, like the rows in Explore; the margin sits inside.
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(list) { e in
                                objectCard(e)
                            }
                        }
                        .padding(.horizontal, 16)
                        // Room for the cards' borders: a scroll view clips at its edges.
                        .padding(.vertical, 2)
                    }
                }
            }
            .padding(.top, 16)
        }
    }

    /// A tap on the picture shows it large; the time on it plays the video from that object.
    /// `fill`: as wide as its grid column (iPad and Mac) instead of a fixed width for the row.
    private func objectCard(_ e: FrigateEvent, fill: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            RemoteImage(url: e.hasSnapshot == true ? client?.snapshotURL(for: e) : client?.thumbnailURL(for: e),
                        session: client?.session ?? .shared)
                .frame(width: fill ? nil : 180, height: fill ? nil : 101)
                .frame(maxWidth: fill ? .infinity : nil)
                .aspectRatio(16 / 9, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: 8))
                .contentShape(Rectangle())
                .onTapGesture { snapshotEvent = e }
                .accessibilityAddTraits(.isButton)
                .accessibilityLabel("Show snapshot")
                .overlay(alignment: .bottomLeading) {
                    if canPlay {
                        Button { playFrom(e) } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "play.fill").font(.system(size: 9, weight: .bold))
                                Text(FrigateFormat.time(Date(timeIntervalSince1970: firstSeenInVideo(e)), seconds: true))
                                    .font(.system(size: 12, weight: .semibold).monospacedDigit())
                            }
                            .foregroundStyle(.white)
                            .padding(.horizontal, 7).frame(height: VideoChip.height)
                            .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 6))
                            .onPicture()
                            .padding(6)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(L("Play from \(FrigateFormat.time(Date(timeIntervalSince1970: firstSeenInVideo(e)), seconds: true))"))
                    }
                }
            HStack {
                LabelTag(label: e.label, size: 12)
                Spacer()
                if let score = e.bestScore {
                    Text("\(Int((score * 100).rounded()))%").font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.text)
                }
            }
        }
        .padding(8)
        .frame(width: fill ? nil : 196)
        .card(border: e.id == route.focusEvent?.id ? Theme.accent : Theme.cardBorder, radius: 12)
    }

    /// When the object is first in the video (detection clock): its start, or the clip's start
    /// for an object already tracked before, such as a parked car.
    private func firstSeenInVideo(_ e: FrigateEvent) -> Double {
        max(e.startTime, origin - offset)
    }

    /// The video's span on the detection clock, to tell which lifecycle rows it shows.
    private var videoSpan: ClosedRange<Double> {
        let length = player.duration > 0 ? player.duration : clipEnd - origin
        return (origin - offset)...(origin - offset + max(length, 0))
    }

    /// Plays the video from a moment before the object appeared (the clip's start if earlier).
    private func playFrom(_ e: FrigateEvent) {
        player.seek(to: max(0, e.startTime + offset - origin - 1), precise: true)
        player.play()
        keepOverlay()
    }

    /// How long the review item lasted, or the object it was opened on: what the video covers.
    private var trackedDuration: TimeInterval { max(0, activityEnd - activityStart) }

    private func tile(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.system(size: 11, weight: .semibold)).foregroundStyle(Theme.textSecondary)
            Text(value).font(.system(size: 17, weight: .bold)).lineLimit(1).minimumScaleFactor(0.6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 12).padding(.vertical, 10)
        .card(radius: 12)
    }

    @ViewBuilder
    private var lifecycle: some View {
        if !timeline.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Text("OBJECT LIFECYCLE")
                    .font(.system(size: 12, weight: .semibold)).kerning(0.4)
                    .foregroundStyle(Theme.textSecondary)
                    .padding(.horizontal, 14).padding(.top, 12).padding(.bottom, 6)
                ForEach(Array(timeline.enumerated()), id: \.offset) { _, entry in
                    // Rows from before or after the video (a car parked long before) are dimmed:
                    // there is nothing to jump to.
                    let inVideo = videoSpan.contains(entry.timestamp)
                    Button {
                        player.seek(to: entry.timestamp + offset - origin, precise: true)
                    } label: {
                        HStack(spacing: 12) {
                            Circle().fill(dotColor(entry)).frame(width: 8, height: 8)
                            Text(entry.description(camera: conn?.config?.cameras[item.camera])).font(.system(size: 14)).foregroundStyle(Theme.text)
                            Spacer()
                            Text(FrigateFormat.time(Date(timeIntervalSince1970: entry.timestamp), seconds: true))
                                .font(.system(size: 13).monospacedDigit()).foregroundStyle(Theme.textSecondary)
                        }
                        .padding(.horizontal, 14)
                        .frame(minHeight: 44)
                        .overlay(alignment: .top) { Rectangle().fill(Theme.cardBorder).frame(height: 1) }
                        .contentShape(Rectangle())
                        .opacity(inVideo ? 1 : 0.4)
                    }
                    .buttonStyle(.plain)
                    .disabled(!inVideo)
                }
            }
            .card()
            .padding(.horizontal, 16)
            .padding(.top, 16)
        }
    }

    private func dotColor(_ e: TimelineEntry) -> Color {
        switch e.classType {
        case "visible", "heard": return Theme.labelColor(e.data?.label ?? "")
        case "entered_zone": return Theme.accent
        case "gone": return Theme.offline
        default: return Theme.textTertiary
        }
    }

    // MARK: Actions

    private var actions: some View {
        HStack(spacing: 8) {
            Button { Task { await markReviewed() } } label: {
                HStack(spacing: 6) {
                    if reviewing { ProgressView().controlSize(.small).tint(Theme.onColor) }
                    else if isReviewed { Image(systemName: "checkmark") }
                    Text("Reviewed")
                }
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(isReviewed ? Theme.textSecondary : Theme.onColor)
                    .frame(maxWidth: .infinity).frame(height: 50)
                    .background(isReviewed ? Theme.card : Theme.accent, in: RoundedRectangle(cornerRadius: 12))
            }
            .disabled(isReviewed || reviewing)
            // Save: to Photos, or as an export kept in Frigate (sharing is the button at the top). Kept apart from
            // the playing video, which redraws this screen several times a second: a menu
            // rebuilt while open flickers.
            Stable(key: [downloading, exporter.isWorking]) {
            Menu {
                Button { saveToPhotos() } label: { Label(LocalSave.title, systemImage: LocalSave.icon) }
                Button { saveToFrigate() } label: { Label("Save to Frigate", systemImage: "externaldrive") }
            } label: {
                // The spinner shows on the button that started the work: sharing has its own.
                Group { if exporter.isWorking && !downloading { ProgressView() } else { Text("Save") } }
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Theme.text)
                    .frame(maxWidth: .infinity).frame(height: 50)
                    .card(border: Theme.controlBorder, radius: 12)
            }
            .menuStyle(.button)
            // Also while the event is still going: it saves what has been recorded so far.
            .disabled(downloading || exporter.isWorking)
            }
            .stable()
            // Deleting is for admins, as in Frigate.
            if isAdmin {
                Button { confirmDelete = true } label: {
                    HStack(spacing: 6) {
                        if deleting { ProgressView().controlSize(.small) }
                        Text("Delete")
                    }
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Theme.destructive)
                    .frame(maxWidth: .infinity).frame(height: 50)
                    .card(border: Theme.controlBorder, radius: 12)
                }
                .disabled(deleting)
            }
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 8)
    }

    /// The camera's recording at this event, to look further back or ahead (Frigate's "View in
    /// History"); opened on one object from Explore, at that object.
    private func openRecordings() {
        model.push(PlaybackRoute(serverID: route.serverID, camera: item.camera,
                                 day: Calendar.current.startOfDay(for: Date(timeIntervalSince1970: item.startTime)),
                                 reviewID: item.id, startTime: focus.map { $0.startTime + offset - 1 }))
    }

    // MARK: Loading

    private func load() async {
        guard let client else { return }
        // Read the reviewed flag fresh: the screen that opened this item may hold an old copy.
        Task {
            if let fresh = try? await client.review(id: item.id), fresh.hasBeenReviewed { item.hasBeenReviewed = true }
        }
        // The tracked objects and whether there is a recording, both at once: on a remote
        // connection every round trip before the video shows is felt.
        // All the event's objects; opened on one from Explore, the screen shows those near it.
        let ids = item.data.detections ?? []
        // Back from the recordings: leaving stopped the video, so it loads again, paused where it was.
        let returning = player.url != nil
        let needsVideo = player.player.currentItem == nil
        let (start, end) = (clipStart, clipEnd)
        async let loadedEvents = (try? await client.events(ids: ids)) ?? []
        // nil when Frigate did not answer (a timeout): that is not "no recording".
        let camera = item.camera
        let segments: @Sendable () async -> [RecordingSegment]? = {
            try? await client.recordings(camera: camera, after: Date(timeIntervalSince1970: start),
                                         before: Date(timeIntervalSince1970: end))
        }
        async let loadedSegments = needsVideo ? segments() : []
        events = await loadedEvents
        if needsVideo {
            // Always from the start, also when opened on one object: jumping ahead first loads
            // the beginning and then that spot, which on a remote connection takes seconds.
            var segs = await loadedSegments
            // Frigate writes an event's segments a little after it ends: for an item that ended
            // just now (or still runs) ask again for half a minute, with the spinner, before
            // saying there is no recording.
            var tries = 0
            while segs?.isEmpty == true, end > Date().timeIntervalSince1970 - 120, tries < 10 {
                try? await Task.sleep(for: .seconds(3))
                if Task.isCancelled { return }
                tries += 1
                segs = await segments()
            }
            if Task.isCancelled { return }
            if segs?.isEmpty == true {
                noRecording = true
            } else {
                // Also without an answer: the player waits for Frigate, or says what went wrong.
                // Just the clip, from its start: the review item or the object with 4 s around it.
                videoStart = clipStart
                player.load(client.clipVODURL(camera: item.camera, start: clipStart, end: clipEnd),
                            startAt: returning ? player.currentTime : 0, autoplay: !returning)
            }
        }
        var entries: [TimelineEntry] = []
        await withTaskGroup(of: [TimelineEntry].self) { group in
            // The lifecycle of the object opened from Explore only, as Frigate's tracking details.
            for id in (route.focusEvent.map { [$0.id] } ?? Array(ids.prefix(10))) {
                group.addTask { (try? await client.timeline(sourceId: id)) ?? [] }
            }
            for await part in group { entries += part }
        }
        timeline = entries.sorted { $0.timestamp < $1.timestamp }
    }

    private func markReviewed() async {
        guard let client, !reviewing else { return }
        reviewing = true
        defer { reviewing = false }
        do {
            try await client.markViewed([item.id])
            conn?.noteReviewed([item])
            item.hasBeenReviewed = true
            model.reviewedIDs.insert(item.id)
            await conn?.refresh()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func download() async {
        guard let client, !downloading else { return }
        downloading = true
        defer { downloading = false }
        exporter.state = .working(L("Preparing clip…"))
        do {
            let file = try await exporter.download(client: client, camera: item.camera, start: clipStart, end: clipEnd)
            exporter.state = .idle
            share = ShareItem(items: [file])
        } catch {
            exporter.state = .idle
            errorMessage = error.localizedDescription
        }
    }

    private func saveToPhotos() {
        guard let client else { return }
        Task { await exporter.saveToPhotos(client: client, camera: item.camera, start: clipStart, end: clipEnd) }
    }

    private func saveToFrigate() {
        guard let client else { return }
        let name = ClipExporter.exportName(camera: item.camera, displayName: conn?.config?.cameras[item.camera]?.displayName,
                                           start: activityStart, label: item.labels.first)
        // A sheet first: the name, and the case to file it in.
        saveRequest = SaveToFrigateRequest(client: client, camera: item.camera, start: clipStart, end: clipEnd, name: name,
                                           isAdmin: conn?.isAdmin ?? false)
    }

    private func delete() async {
        guard let client, !deleting else { return }
        deleting = true
        defer { deleting = false }
        do {
            try await client.deleteReviews([item.id])
            await conn?.refresh()
            dismiss()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

/// In a scrolling page: an upright picture takes part of the page's height, so the controls
/// under it stay in view. At full width it would push them off the screen.
struct UprightVideoHeight: ViewModifier {
    let active: Bool
    func body(content: Content) -> some View {
        if active { content.containerRelativeFrame(.vertical) { height, _ in height * 0.62 } } else { content }
    }
}
