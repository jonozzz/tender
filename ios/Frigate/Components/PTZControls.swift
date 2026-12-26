import GameController
import SwiftUI

// Steering a PTZ camera: a round pad to pan and tilt, buttons to zoom and focus, the presets, and
// the keys Frigate's web view uses. Frigate moves a camera in one of four directions at one speed,
// from the command until STOP, so everything here comes down to "start this" and "stop".

/// Sends the commands of one camera over Frigate's websocket and keeps track of the one that runs.
@MainActor @Observable final class PTZSteering {
    enum Command: String {
        case up = "MOVE_UP", down = "MOVE_DOWN", left = "MOVE_LEFT", right = "MOVE_RIGHT"
        case zoomIn = "ZOOM_IN", zoomOut = "ZOOM_OUT", focusIn = "FOCUS_IN", focusOut = "FOCUS_OUT"

        var title: String {
            switch self {
            case .up: L("Move up")
            case .down: L("Move down")
            case .left: L("Move left")
            case .right: L("Move right")
            case .zoomIn: L("Zoom in")
            case .zoomOut: L("Zoom out")
            case .focusIn: L("Focus in")
            case .focusOut: L("Focus out")
            }
        }
    }

    struct Info: Decodable {
        var features: [String]?
        var presets: [String]?
    }

    let client: FrigateClient
    let camera: String
    private(set) var running: Command?
    private var info: Info?
    @ObservationIgnored private var socket: URLSessionWebSocketTask?
    @ObservationIgnored private var stopTimer: Task<Void, Never>?

    init(client: FrigateClient, camera: String) {
        self.client = client
        self.camera = camera
    }

    // Unknown capabilities: show everything but focus, which few cameras have.
    var canMove: Bool { info?.features.map { $0.contains("pt") } ?? true }
    var canZoom: Bool { info?.features.map { $0.contains("zoom") } ?? true }
    var canFocus: Bool { info?.features?.contains("focus") ?? false }
    var presets: [String] { info?.presets ?? [] }

    func can(_ command: Command) -> Bool {
        switch command {
        case .up, .down, .left, .right: canMove
        case .zoomIn, .zoomOut: canZoom
        case .focusIn, .focusOut: canFocus
        }
    }

    func loadInfo() async {
        if let i = try? await client.get(Info.self, "api/\(camera)/ptz/info"), i.features != nil { info = i }
    }

    func connect() {
        guard socket == nil, var comps = URLComponents(url: client.url("ws"), resolvingAgainstBaseURL: false) else { return }
        comps.scheme = client.baseURL.scheme == "https" ? "wss" : "ws"
        guard let url = comps.url else { return }
        let task = client.session.webSocketTask(with: url)
        task.resume()
        socket = task
    }

    /// Closes after what is still being sent: a STOP must reach the camera.
    func disconnect() {
        stop()
        let closing = socket
        socket = nil
        closing?.sendPing { _ in closing?.cancel(with: .goingAway, reason: nil) }
    }

    /// Runs until `stop`.
    func start(_ command: Command) {
        stopTimer?.cancel()
        guard command != running, can(command) else { return }
        if running != nil { send("STOP") }
        running = command
        send(command.rawValue)
    }

    func stop() {
        stopTimer?.cancel()
        guard running != nil else { return }
        running = nil
        send("STOP")
    }

    /// A short move, for what has no "let go": VoiceOver, or a menu command. With `unless` true by
    /// then it goes on until `stop`.
    func step(_ command: Command, unless held: @escaping @MainActor () -> Bool = { false }) {
        start(command)
        stopTimer = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(400))
            guard !Task.isCancelled, !held() else { return }
            self?.stop()
        }
    }

    func go(to preset: String) {
        stop()
        send("preset_\(preset)")
    }

    private func send(_ command: String) {
        let message = ["topic": "\(camera)/ptz", "payload": command, "retain": false] as [String: Any]
        guard let data = try? JSONSerialization.data(withJSONObject: message), let text = String(data: data, encoding: .utf8) else { return }
        socket?.send(.string(text)) { _ in }
    }
}

// MARK: - Keys

/// The keyboard while PTZ is open, as in Frigate's web view: the arrows pan and tilt, + and - zoom
/// (with Shift they focus, on a camera that can) and 1 to 9 go to the presets.
///
/// The keys go down as menu commands (`AppDelegate.buildMenu`), as all keys of the app do: those
/// follow the keyboard's layout and keep the system from taking the arrows. A menu command does not
/// say when the key is let go; the keyboard itself (GameController) does.
@MainActor enum PTZKeys {
    private(set) static weak var steering: PTZSteering?
    /// Drawn on the picture: a sheet over it then takes the keys away.
    private static var onPicture = false
    private static var held: Set<GCKeyCode> = []
    private static var lastDown: GCKeyCode?
    private static var observers: [NSObjectProtocol] = []

    static func attach(_ steering: PTZSteering, onPicture: Bool) {
        self.steering = steering
        self.onPicture = onPicture
        held = []
        lastDown = nil
        listen()
        if observers.isEmpty {
            let center = NotificationCenter.default
            observers = [
                center.addObserver(forName: .GCKeyboardDidConnect, object: nil, queue: .main) { _ in
                    MainActor.assumeIsolated { listen() }
                },
                // The key is let go in another app: that never gets here.
                center.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { _ in
                    MainActor.assumeIsolated { held = []; self.steering?.stop() }
                },
            ]
        }
        UIMenuSystem.main.setNeedsRebuild()
    }

    static func detach(_ steering: PTZSteering) {
        guard self.steering === steering else { return }
        self.steering = nil
        GCKeyboard.coalesced?.keyboardInput?.keyChangedHandler = nil
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
        UIMenuSystem.main.setNeedsRebuild()
    }

    /// The keys steer now: PTZ is open, and nothing lies over the picture it is drawn on.
    static var active: PTZSteering? { onPicture && ScreenKeys.isCovered ? nil : steering }

    /// The key of a command went down, or repeats.
    static func press(_ command: PTZSteering.Command) {
        active?.step(command, unless: { isHeld })
    }

    static func goToPreset(_ number: Int) {
        guard let steering = active, steering.presets.indices.contains(number - 1) else { return }
        steering.go(to: steering.presets[number - 1])
    }

    /// Asks the keyboard too: a key it no longer reports as down must not keep the camera moving.
    private static var isHeld: Bool {
        guard let keyboard = GCKeyboard.coalesced?.keyboardInput else { return false }
        return held.contains { keyboard.button(forKeyCode: $0)?.isPressed == true }
    }

    private static let modifiers: Set<GCKeyCode> = [.leftShift, .rightShift, .leftControl, .rightControl, .leftAlt, .rightAlt,
                                                    .leftGUI, .rightGUI, .capsLock]

    private static func listen() {
        GCKeyboard.coalesced?.keyboardInput?.keyChangedHandler = { _, _, key, pressed in
            MainActor.assumeIsolated {
                guard !modifiers.contains(key) else { return }
                if pressed {
                    held.insert(key)
                    lastDown = key
                } else {
                    held.remove(key)
                    if key == lastDown || held.isEmpty { steering?.stop() }
                }
            }
        }
    }
}

// MARK: - Controls

/// On a phone held upright: a sheet under the video.
struct PTZSheet: View {
    let client: FrigateClient
    let camera: String
    @Environment(\.dismiss) private var dismiss
    /// As tall as its content, which grows when the camera has presets.
    @State private var height: CGFloat = 250

    var body: some View {
        PTZControls(client: client, camera: camera, overlay: false)
            .padding(.bottom, 12)
            .fixedSize(horizontal: false, vertical: true)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .overlay(alignment: .topTrailing) {
                Button { closePresented(dismiss) } label: {
                    Image(systemName: "xmark").font(.system(size: 12, weight: .bold)).foregroundStyle(Theme.textSecondary)
                        .frame(width: 30, height: 30).background(Theme.control, in: Circle())
                }
                .buttonStyle(.plain)
                .keyboardShortcut(.cancelAction)
                .accessibilityLabel("Close")
                .padding(12)
            }
            .background(Theme.card)
            .presentationBackground(Theme.card)
            .presentationDetents([.height(height)])
            // Keep the video undimmed and usable while steering the camera.
            .presentationBackgroundInteraction(.enabled)
            .presentationDragIndicator(.visible)
    }
}

/// The pad, zoom, focus and presets. Shows only what the camera supports (from
/// /api/<camera>/ptz/info). `overlay` is the compact style drawn in a corner of the video.
struct PTZControls: View {
    var overlay: Bool
    @State private var steering: PTZSteering

    init(client: FrigateClient, camera: String, overlay: Bool) {
        self.overlay = overlay
        _steering = State(initialValue: PTZSteering(client: client, camera: camera))
    }

    var body: some View {
        VStack(alignment: overlay ? .leading : .center, spacing: overlay ? 10 : 16) {
            if !overlay {
                Text(steering.canMove ? "Pan, tilt and zoom" : "Zoom").font(.headline).padding(.top, 20)
            }
            HStack(alignment: .center, spacing: overlay ? 14 : 28) {
                if steering.canMove { PTZPad(steering: steering, size: overlay ? 136 : 172, overlay: overlay) }
                if steering.canZoom {
                    column(("plus.magnifyingglass", .zoomIn), ("minus.magnifyingglass", .zoomOut))
                }
                if steering.canFocus {
                    column(("dot.viewfinder", .focusIn), ("viewfinder", .focusOut))
                }
            }
            if !steering.presets.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(steering.presets, id: \.self) { preset in
                            Button { steering.go(to: preset) } label: {
                                Chip(title: preset.capitalizedFirst, systemImage: "scope")
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, overlay ? 0 : 16)
                }
                .frame(maxWidth: overlay ? 320 : .infinity)
            }
        }
        .sensoryFeedback(trigger: steering.running) { _, now in now == nil ? nil : .selection }
        .task { await steering.loadInfo() }
        .onAppear {
            steering.connect()
            PTZKeys.attach(steering, onPicture: overlay)
        }
        .onDisappear {
            PTZKeys.detach(steering)
            steering.disconnect()
        }
    }

    private func column(_ first: (icon: String, command: PTZSteering.Command),
                        _ second: (icon: String, command: PTZSteering.Command)) -> some View {
        VStack(spacing: overlay ? 10 : 14) {
            hold(first.icon, first.command)
            hold(second.icon, second.command)
        }
    }

    /// Runs while it is held.
    private func hold(_ icon: String, _ command: PTZSteering.Command) -> some View {
        let size: CGFloat = overlay ? 46 : 56
        return Image(systemName: icon)
            .font(.system(size: overlay ? 18 : 20, weight: .semibold))
            .foregroundStyle(steering.running == command ? Theme.accent : overlay ? .white : Theme.text)
            .frame(width: size, height: size)
            .background(overlay ? AnyShapeStyle(.black.opacity(0.55)) : AnyShapeStyle(Theme.control), in: Circle())
            .overlay(Circle().stroke(overlay ? Color.white.opacity(0.15) : Theme.controlBorder, lineWidth: 1))
            .contentShape(Circle())
            .onLongPressGesture(minimumDuration: 0, maximumDistance: 40, pressing: { down in
                if down { steering.start(command) } else { steering.stop() }
            }, perform: {})
            .help(command.title)
            .accessibilityLabel(command.title)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { steering.step(command) }
    }
}

/// A round pad to pan and tilt. The camera moves while it is held, in the direction of the finger
/// from the middle, and changes direction as the finger slides around, without letting go.
struct PTZPad: View {
    let steering: PTZSteering
    let size: CGFloat
    let overlay: Bool
    /// Where the finger is, from the middle. It resets by itself when the system takes the touch
    /// away, so the camera always stops.
    @GestureState private var finger: CGSize?

    var body: some View {
        ZStack {
            Circle()
                .fill(overlay ? AnyShapeStyle(.black.opacity(0.55)) : AnyShapeStyle(Theme.control))
                .overlay(Circle().stroke(overlay ? Color.white.opacity(0.15) : Theme.controlBorder, lineWidth: 1))
            Circle()
                .fill(overlay ? Color.white.opacity(finger == nil ? 0.25 : 0.45) : Theme.textSecondary.opacity(finger == nil ? 0.3 : 0.55))
                .frame(width: size * 0.34, height: size * 0.34)
                .offset(knob)
                .animation(.spring(duration: 0.2), value: finger == nil)
            arrow("chevron.up", .up, x: 0, y: -1)
            arrow("chevron.down", .down, x: 0, y: 1)
            arrow("chevron.left", .left, x: -1, y: 0)
            arrow("chevron.right", .right, x: 1, y: 0)
        }
        .frame(width: size, height: size)
        .contentShape(Circle())
        .gesture(DragGesture(minimumDistance: 0).updating($finger) { value, state, _ in
            state = CGSize(width: value.location.x - size / 2, height: value.location.y - size / 2)
        })
        .onChange(of: finger) { _, finger in
            if let finger, let command = Self.direction(of: finger, deadZone: size * 0.13, current: steering.running) {
                steering.start(command)
            } else {
                steering.stop()
            }
        }
        .accessibilityElement()
        .accessibilityLabel("Pan and tilt")
        .accessibilityAction(named: Text("Move up")) { steering.step(.up) }
        .accessibilityAction(named: Text("Move down")) { steering.step(.down) }
        .accessibilityAction(named: Text("Move left")) { steering.step(.left) }
        .accessibilityAction(named: Text("Move right")) { steering.step(.right) }
    }

    /// The knob follows the finger, up to near the edge.
    private var knob: CGSize {
        guard let finger else { return .zero }
        let distance = hypot(finger.width, finger.height), most = size * 0.24
        guard distance > most else { return finger }
        return CGSize(width: finger.width / distance * most, height: finger.height / distance * most)
    }

    private func arrow(_ icon: String, _ command: PTZSteering.Command, x: CGFloat, y: CGFloat) -> some View {
        Image(systemName: icon)
            .font(.system(size: overlay ? 17 : 20, weight: .semibold))
            .foregroundStyle(steering.running == command ? Theme.accent : overlay ? .white : Theme.text)
            .offset(x: x * size * 0.37, y: y * size * 0.37)
    }

    /// The nearest of the four directions Frigate knows; none in the middle. Near a diagonal the
    /// direction that runs goes on, so an unsteady finger does not switch back and forth.
    static func direction(of finger: CGSize, deadZone: CGFloat, current: PTZSteering.Command?) -> PTZSteering.Command? {
        let x = abs(finger.width), y = abs(finger.height)
        guard hypot(x, y) > deadZone else { return nil }
        let sideways: Bool = switch current {
        case .left, .right: x * 1.3 >= y
        case .up, .down: x > y * 1.3
        default: x >= y
        }
        if sideways { return finger.width < 0 ? .left : .right }
        return finger.height < 0 ? .up : .down
    }
}
