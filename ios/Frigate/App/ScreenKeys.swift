import SwiftUI
import UIKit

// Keyboard (Mac, iPad and a phone with a keyboard). The keys are menu commands in the app's main
// menu (`AppDelegate.buildMenu`), with priority: on the Mac the system takes the arrows, Space
// and Esc for scrolling, focus and buttons before a SwiftUI keyboard shortcut sees them.
//
// - Esc leaves full screen, closes a sheet, or else goes back, on every screen.
// - On a camera's live view the left and right arrows open the previous and next camera.
// - In playback, as in Frigate: left and right go back and forward 10 seconds, down and up
//   1 second, Space plays and pauses, and M turns the sound off and on.
// - While PTZ is open the arrows, + and - and the digits steer the camera (`PTZKeys`).
//
// None of them act while text is being typed (Esc only while a word is being composed).

/// What the keys do on the screen in front. A screen sets it while nothing covers it
/// (`screenKeys`); other screens leave it alone, so a key never acts on a screen underneath.
@MainActor enum ScreenKeys {
    struct Actions {
        /// Esc: leave full screen, or else go back. Without it Esc closes the screen on top.
        var back: (() -> Void)?
        /// Left and right arrows on a camera: the previous or next camera.
        var stepCamera: ((Int) -> Void)?
        /// Playback: move the playhead by this many seconds.
        var seek: ((Double) -> Void)?
        var togglePlay: (() -> Void)?
        var isPlaying: (() -> Bool)?
        /// Playback: M turns the sound off and on.
        var toggleMute: (() -> Void)?
        var isMuted: (() -> Bool)?
    }

    private(set) static var actions: Actions?
    private static var owner: AnyHashable?

    static func set(_ actions: Actions, owner: AnyHashable) {
        self.actions = actions
        self.owner = owner
    }

    static func clear(owner: AnyHashable) {
        guard self.owner == owner else { return }
        actions = nil
        self.owner = nil
    }

    // MARK: What a key does now

    /// The screen's own keys apply: no sheet or alert over it and nobody typing.
    static var screenActions: Actions? {
        guard let window = keyWindow, presented(over: window) == nil, typingField(in: window) == nil else { return nil }
        return actions
    }

    /// A sheet or alert lies over the screen.
    static var isCovered: Bool { keyWindow.map { presented(over: $0) != nil } ?? true }

    /// What Esc does now, or nil to leave the key to the system.
    static func escape() -> (() -> Void)? {
        guard let window = keyWindow else { return nil }
        // A word being composed (Japanese, Chinese): Esc cancels that.
        if let field = typingField(in: window), field.markedTextRange != nil { return nil }
        if let top = presented(over: window) {
            // An alert answers Esc with its Cancel button itself.
            if top is UIAlertController { return nil }
            if let nav = navigation(in: top) { return { nav.popViewController(animated: true) } }
            // A sheet that must not close by accident handles Esc with its own Cancel button.
            if top.isModalInPresentation { return nil }
            return { top.dismiss(animated: true) }
        }
        if let back = actions?.back { return back }
        if let nav = navigation(in: window.rootViewController) { return { nav.popViewController(animated: true) } }
        return nil
    }

    // MARK: Looking around

    private static var keyWindow: UIWindow? {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).first { $0.isKeyWindow }
    }

    /// The sheet, alert or popover on top, if any.
    private static func presented(over window: UIWindow) -> UIViewController? {
        var top = window.rootViewController
        var found: UIViewController?
        while let next = top?.presentedViewController {
            if next.isBeingDismissed { break }
            found = next
            top = next
        }
        return found
    }

    /// The field or text view being typed in.
    static func typingField(in window: UIWindow) -> (UIView & UITextInput)? {
        func find(_ view: UIView) -> (UIView & UITextInput)? {
            if view.isFirstResponder {
                if let field = view as? UITextField { return field }
                if let text = view as? UITextView, text.isEditable { return text }
            }
            for sub in view.subviews { if let f = find(sub) { return f } }
            return nil
        }
        return find(window)
    }

    /// The navigation stack shown deepest in `root` that has a screen to go back from.
    private static func navigation(in root: UIViewController?) -> UINavigationController? {
        guard let root, root.viewIfLoaded?.window != nil else { return nil }
        var best: UINavigationController?
        if let nav = root as? UINavigationController, nav.viewControllers.count > 1, !nav.view.isHidden { best = nav }
        for child in root.children {
            if let deeper = navigation(in: child) { best = deeper }
        }
        return best
    }
}

extension View {
    /// Sets what the keys do on this screen while it is in front: shown, `active`, and no screen
    /// pushed on top of it. `refresh` sets them again when something they depend on changes.
    func screenKeys(active: Bool = true, refresh: AnyHashable = 0, _ actions: @escaping () -> ScreenKeys.Actions) -> some View {
        modifier(ScreenKeysModifier(active: active, refresh: refresh, actions: actions))
    }
}

private struct ScreenKeysModifier: ViewModifier {
    let active: Bool
    let refresh: AnyHashable
    let actions: () -> ScreenKeys.Actions
    @Environment(AppModel.self) private var model
    @State private var owner = UUID()
    @State private var shown = false
    @State private var depthOnAppear = 0

    private var inFront: Bool { shown && active && model.navigationDepth <= depthOnAppear }

    func body(content: Content) -> some View {
        content
            .onAppear {
                if !shown { depthOnAppear = model.navigationDepth }
                shown = true
                update()
            }
            .onDisappear {
                shown = false
                ScreenKeys.clear(owner: owner)
            }
            .onChange(of: inFront) { _, _ in update() }
            .onChange(of: refresh) { _, _ in update() }
    }

    private func update() {
        if inFront { ScreenKeys.set(actions(), owner: owner) } else { ScreenKeys.clear(owner: owner) }
    }
}
