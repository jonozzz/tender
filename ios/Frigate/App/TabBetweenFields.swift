import UIKit

// On the Mac, Tab does not move between SwiftUI text fields by itself. A hidden menu command
// for Tab and Shift-Tab moves to the next or previous field on screen, in reading order, in
// every form. It only applies while a one-line field is being typed in; elsewhere (the YAML
// editor) the key goes on as usual.

final class AppDelegate: UIResponder, UIApplicationDelegate {
    /// A field or text view is being edited. The screen's keys without a modifier (Space, the
    /// arrows, M) are then left out of the menu: on the Mac a disabled menu command still takes
    /// its key, so the field never got it (#27).
    private var editingText = false

    override init() {
        super.init()
        let center = NotificationCenter.default
        for name in [UITextField.textDidBeginEditingNotification, UITextField.textDidEndEditingNotification,
                     UITextView.textDidBeginEditingNotification, UITextView.textDidEndEditingNotification] {
            center.addObserver(self, selector: #selector(textEditingChanged(_:)), name: name, object: nil)
        }
    }

    @objc private func textEditingChanged(_ notification: Notification) {
        let editing = notification.name == UITextField.textDidBeginEditingNotification
            || notification.name == UITextView.textDidBeginEditingNotification
        guard editing != editingText else { return }
        editingText = editing
        UIMenuSystem.main.setNeedsRebuild()
    }

    override func buildMenu(with builder: UIMenuBuilder) {
        super.buildMenu(with: builder)
        guard builder.system == .main else { return }
        let next = UIKeyCommand(title: "Next Field", action: #selector(nextField(_:)), input: "\t")
        let previous = UIKeyCommand(title: "Previous Field", action: #selector(previousField(_:)), input: "\t", modifierFlags: .shift)
        for command in [next, previous] {
            command.attributes = .hidden
            command.wantsPriorityOverSystemBehavior = true
        }
        builder.insertChild(UIMenu(options: .displayInline, children: [next, previous]), atEndOfMenu: .edit)

        // The keys of the screen in front (see `ScreenKeys`). As menu commands with priority:
        // on the Mac the system takes the arrows, Space and Esc for scrolling, focus and buttons
        // before a SwiftUI keyboard shortcut. The playback keys are listed in the View menu (on
        // the iPad the menu that holding Command shows); Esc is not, as everywhere.
        let back = UIKeyCommand(title: L("Back"), action: #selector(escapeKey(_:)), input: UIKeyCommand.inputEscape)
        back.attributes = .hidden
        let playPause = UIKeyCommand(title: L("Play"), action: #selector(spaceKey(_:)), input: " ")
        let left = UIKeyCommand(title: L("Back 10 seconds"), action: #selector(leftKey(_:)), input: UIKeyCommand.inputLeftArrow)
        let right = UIKeyCommand(title: L("Forward 10 seconds"), action: #selector(rightKey(_:)), input: UIKeyCommand.inputRightArrow)
        let down = UIKeyCommand(title: L("Back 1 second"), action: #selector(downKey(_:)), input: UIKeyCommand.inputDownArrow)
        let up = UIKeyCommand(title: L("Forward 1 second"), action: #selector(upKey(_:)), input: UIKeyCommand.inputUpArrow)
        let mute = UIKeyCommand(title: L("Mute"), action: #selector(muteKey(_:)), input: "m")
        // In the Mac window's full screen the system's own Esc leaves it; the app's Esc command
        // would take the key first and, once the video stopped filling the window, go back.
        let steering = PTZKeys.steering != nil
        let keys = (editingText ? [] : steering ? [playPause, mute] + ptzCommands() : [playPause, left, right, down, up, mute])
            + (MacWindow.isFullScreen ? [] : [back])
        guard !keys.isEmpty else { return }
        for command in keys { command.wantsPriorityOverSystemBehavior = true }
        builder.insertChild(UIMenu(options: .displayInline, children: keys), atEndOfMenu: .view)
    }

    /// PTZ is open: the arrows, + and - and the digits steer the camera instead (`PTZKeys`).
    private func ptzCommands() -> [UIKeyCommand] {
        func command(_ command: PTZSteering.Command, _ input: String, _ flags: UIKeyModifierFlags = [], hidden: Bool = false) -> UIKeyCommand {
            // Commands with one action need a property list of their own each, or the menu throws.
            let key = UIKeyCommand(title: command.title, action: #selector(ptzKey(_:)), input: input, modifierFlags: flags,
                                   propertyList: [command.rawValue, input, "\(flags.rawValue)"])
            if hidden { key.attributes = .hidden }
            return key
        }
        // + has a key of its own on one keyboard and is Shift with = on another; with Shift the key
        // focuses when the camera can (`ptzKey`), as in Frigate.
        return [command(.up, UIKeyCommand.inputUpArrow), command(.down, UIKeyCommand.inputDownArrow),
                command(.left, UIKeyCommand.inputLeftArrow), command(.right, UIKeyCommand.inputRightArrow),
                command(.zoomIn, "+"), command(.zoomOut, "-"),
                command(.zoomIn, "=", hidden: true),
                command(.focusIn, "+", .shift, hidden: true), command(.focusIn, "=", .shift, hidden: true),
                command(.focusOut, "-", .shift, hidden: true), command(.focusOut, "_", .shift, hidden: true)]
            + (1...9).map { number in
                let key = UIKeyCommand(title: "\(number)", action: #selector(ptzPresetKey(_:)), input: "\(number)", propertyList: number)
                key.attributes = .hidden
                return key
            }
    }

    @objc func ptzKey(_ sender: Any?) {
        guard let raw = ((sender as? UICommand)?.propertyList as? [String])?.first, var command = PTZSteering.Command(rawValue: raw) else { return }
        if PTZKeys.active?.canFocus != true {
            if command == .focusIn { command = .zoomIn } else if command == .focusOut { command = .zoomOut }
        }
        PTZKeys.press(command)
    }

    @objc func ptzPresetKey(_ sender: Any?) {
        if let number = (sender as? UICommand)?.propertyList as? Int { PTZKeys.goToPreset(number) }
    }

    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool {
        switch action {
        case #selector(nextField(_:)), #selector(previousField(_:)):
            return Self.currentField() != nil
        case #selector(escapeKey(_:)):
            return ScreenKeys.escape() != nil
        case #selector(spaceKey(_:)), #selector(downKey(_:)), #selector(upKey(_:)):
            return ScreenKeys.screenActions?.seek != nil
        case #selector(leftKey(_:)), #selector(rightKey(_:)):
            let actions = ScreenKeys.screenActions
            return actions?.seek != nil || actions?.stepCamera != nil
        case #selector(muteKey(_:)):
            return ScreenKeys.screenActions?.toggleMute != nil
        case #selector(ptzKey(_:)), #selector(ptzPresetKey(_:)):
            return PTZKeys.active != nil
        default:
            return super.canPerformAction(action, withSender: sender)
        }
    }

    /// The menu's titles follow the screen: Play or Pause, and the arrows on a camera.
    override func validate(_ command: UICommand) {
        super.validate(command)
        let actions = ScreenKeys.screenActions
        let onCamera = actions?.seek == nil && actions?.stepCamera != nil
        switch command.action {
        case #selector(spaceKey(_:)):
            command.title = actions?.isPlaying?() == true ? L("Pause") : L("Play")
        case #selector(leftKey(_:)):
            command.title = onCamera ? L("Previous camera") : L("Back 10 seconds")
        case #selector(rightKey(_:)):
            command.title = onCamera ? L("Next camera") : L("Forward 10 seconds")
        case #selector(muteKey(_:)):
            command.title = actions?.isMuted?() == true ? L("Unmute") : L("Mute")
        default:
            break
        }
    }

    @objc func nextField(_ sender: Any?) { Self.move(by: 1) }
    @objc func previousField(_ sender: Any?) { Self.move(by: -1) }
    @objc func escapeKey(_ sender: Any?) { ScreenKeys.escape()?() }
    @objc func spaceKey(_ sender: Any?) { ScreenKeys.screenActions?.togglePlay?() }
    @objc func leftKey(_ sender: Any?) { arrow(seconds: -10, camera: -1) }
    @objc func rightKey(_ sender: Any?) { arrow(seconds: 10, camera: 1) }
    @objc func downKey(_ sender: Any?) { ScreenKeys.screenActions?.seek?(-1) }
    @objc func upKey(_ sender: Any?) { ScreenKeys.screenActions?.seek?(1) }
    @objc func muteKey(_ sender: Any?) { ScreenKeys.screenActions?.toggleMute?() }

    /// Left and right: seek in playback, else the previous or next camera.
    private func arrow(seconds: Double, camera: Int) {
        guard let actions = ScreenKeys.screenActions else { return }
        if let seek = actions.seek { seek(seconds) } else { actions.stepCamera?(camera) }
    }

    private static var windows: [UIWindow] {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows)
    }

    private static func currentField() -> UITextField? {
        for window in windows where window.isKeyWindow {
            if let field = find(in: window, where: { $0.isFirstResponder }) { return field }
        }
        return nil
    }

    private static func move(by step: Int) {
        guard let current = currentField(), let window = current.window else { return }
        // The fields of the screen on top (a sheet), not those of the screen under it.
        var top = window.rootViewController
        while let presented = top?.presentedViewController, !presented.isBeingDismissed { top = presented }
        let root: UIView = top?.view.flatMap { current.isDescendant(of: $0) ? $0 : nil } ?? window
        var fields: [UITextField] = []
        collect(in: root, into: &fields)
        let ordered = fields.sorted {
            let a = $0.convert($0.bounds, to: window), b = $1.convert($1.bounds, to: window)
            return abs(a.midY - b.midY) > 4 ? a.midY < b.midY : a.minX < b.minX
        }
        guard let index = ordered.firstIndex(of: current), ordered.count > 1 else { return }
        let target = ordered[(index + step + ordered.count) % ordered.count]
        target.becomeFirstResponder()
        target.selectAll(nil)
    }

    private static func collect(in view: UIView, into fields: inout [UITextField]) {
        guard !view.isHidden, view.alpha > 0.01, view.isUserInteractionEnabled else { return }
        if let field = view as? UITextField, field.isEnabled, field.canBecomeFirstResponder { fields.append(field) }
        for sub in view.subviews { collect(in: sub, into: &fields) }
    }

    private static func find(in view: UIView, where test: (UITextField) -> Bool) -> UITextField? {
        if let field = view as? UITextField, test(field) { return field }
        for sub in view.subviews { if let f = find(in: sub, where: test) { return f } }
        return nil
    }
}
