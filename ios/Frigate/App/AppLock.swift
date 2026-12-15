import LocalAuthentication
import SwiftUI
import UIKit

/// App lock: Face ID, Touch ID or Optic ID (or the device passcode) before Tender shows anything.
///
/// The lock is its own window above every window of the app, so it also covers sheets, full-screen
/// video and a second window on the iPad or Mac. While the app is in the background the same
/// window hides the cameras from the app switcher; whether coming back asks again depends on how
/// long the app was away (`delay`).
@MainActor @Observable
final class AppLock {
    static let shared = AppLock()

    enum Delay: Int, CaseIterable {
        case immediately = 0
        case oneMinute = 60
        case fifteenMinutes = 900

        var title: String {
            switch self {
            case .immediately: L("Immediately")
            case .oneMinute: L("After 1 minute")
            case .fifteenMinutes: L("After 15 minutes")
            }
        }
    }

    var enabled: Bool = UserDefaults.standard.bool(forKey: "appLock") {
        didSet { UserDefaults.standard.set(enabled, forKey: "appLock") }
    }
    var delay: Delay = Delay(rawValue: UserDefaults.standard.object(forKey: "appLockDelay") as? Int ?? 60) ?? .oneMinute {
        didSet { UserDefaults.standard.set(delay.rawValue, forKey: "appLockDelay") }
    }

    /// Asks before showing anything again (as opposed to only covering the app switcher).
    private(set) var locked: Bool
    private(set) var authenticating = false
    private var backgroundAt: Date?
    /// Asks by itself only on launch and when coming back from the background. The system's own
    /// Face ID prompt also makes the app inactive for a moment; asking again after that would
    /// turn Cancel into a loop.
    private var askOnActive: Bool
    private var windows: [ObjectIdentifier: UIWindow] = [:]

    private init() {
        locked = UserDefaults.standard.bool(forKey: "appLock")
        askOnActive = UserDefaults.standard.bool(forKey: "appLock")
        let center = NotificationCenter.default
        center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { AppLock.shared.didEnterBackground() }
        }
        center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { AppLock.shared.didBecomeActive() }
        }
        center.addObserver(forName: UIScene.didActivateNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { AppLock.shared.coverIfNeeded() }
        }
    }

    // MARK: - What the device offers

    /// "Face ID", "Touch ID", "Optic ID", or nil when only the passcode (or nothing) is set up.
    var biometryName: String? {
        let context = LAContext()
        guard context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil) else { return nil }
        switch context.biometryType {
        case .faceID: return "Face ID"
        case .touchID: return "Touch ID"
        case .opticID: return "Optic ID"
        default: return nil
        }
    }

    /// The lock needs at least a device passcode; without one it could never be opened.
    var available: Bool {
        LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil)
    }

    var methodName: String { biometryName ?? L("Passcode") }

    // MARK: - Turning it on and off

    /// Turning the lock on or off asks first, so nobody locks themselves out or switches it off
    /// on someone else's unlocked phone.
    func setEnabled(_ on: Bool) async {
        // Switching off without a passcode on the device: there is nothing to ask.
        guard on != enabled else { return }
        if on || available { guard await authenticate() else { return } }
        enabled = on
        backgroundAt = nil
    }

    // MARK: - Locking

    private func didEnterBackground() {
        guard enabled else { return }
        backgroundAt = Date()
        askOnActive = true
        if delay == .immediately { locked = true }
        cover()
    }

    private func didBecomeActive() {
        guard enabled else { return removeCover() }
        if let at = backgroundAt, Date().timeIntervalSince(at) >= TimeInterval(delay.rawValue) { locked = true }
        backgroundAt = nil
        let ask = askOnActive
        askOnActive = false
        if locked {
            cover()
            if ask { Task { await unlock() } }
        } else {
            removeCover()
        }
    }

    /// A window that appears while locked (launch, a new window on the iPad) is covered at once.
    private func coverIfNeeded() {
        if enabled && locked { cover() }
    }

    func unlock() async {
        guard locked, !authenticating, UIApplication.shared.applicationState == .active else { return }
        // Without a passcode on the device nothing can prove who it is, and the lock would keep
        // Tender shut for good. Open it then; the passcode is what guards the device.
        let ok = available ? await authenticate() : true
        if ok {
            locked = false
            removeCover()
        }
    }

    private func authenticate() async -> Bool {
        authenticating = true
        defer { authenticating = false }
        let context = LAContext()
        context.localizedCancelTitle = L("Cancel")
        do {
            return try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: L("Unlock Tender"))
        } catch {
            return false
        }
    }

    // MARK: - The covering window

    private func cover() {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            let id = ObjectIdentifier(scene)
            if windows[id] != nil { continue }
            let window = UIWindow(windowScene: scene)
            window.windowLevel = .alert + 1
            let host = UIHostingController(rootView: AppLockView())
            host.view.backgroundColor = .clear
            window.rootViewController = host
            window.overrideUserInterfaceStyle = UIApplication.shared.connectedScenes
                .compactMap { ($0 as? UIWindowScene)?.windows.first?.overrideUserInterfaceStyle }.first ?? .unspecified
            window.isHidden = false
            windows[id] = window
        }
    }

    private func removeCover() {
        for window in windows.values { window.isHidden = true }
        windows.removeAll()
    }
}

/// What the covering window shows: the app's icon and, once locked, the way to unlock.
private struct AppLockView: View {
    private var lock = AppLock.shared

    var body: some View {
        VStack(spacing: 18) {
            Image("AppIconImage")
                .resizable()
                .frame(width: 84, height: 84)
                .clipShape(RoundedRectangle(cornerRadius: 19, style: .continuous))
            if lock.locked {
                Text("Tender is locked")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(Theme.text)
                Button {
                    Task { await lock.unlock() }
                } label: {
                    Label(L("Unlock with \(lock.methodName)"), systemImage: icon)
                        .font(.system(size: 16, weight: .semibold))
                        .lineLimit(1)
                        .fixedSize()
                        .padding(.horizontal, 20)
                        .frame(height: 44)
                        .foregroundStyle(.white)
                        .background(Theme.accent, in: Capsule())
                }
                .buttonStyle(.plain)
                .disabled(lock.authenticating)
                .padding(.top, 6)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Theme.background)
    }

    private var icon: String {
        switch lock.biometryName {
        case "Face ID": "faceid"
        case "Touch ID": "touchid"
        case "Optic ID": "opticid"
        default: "lock.fill"
        }
    }
}
