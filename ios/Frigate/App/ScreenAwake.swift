import SwiftUI
import UIKit

/// While a video screen (Live, a camera's live view, playback, an event, an export, motion review)
/// is shown, playing or paused, the display does not dim or lock. Screens are counted, so the one coming in and the one
/// leaving do not undo each other. iOS ignores it while the app is in the background, so
/// leaving the app brings the normal timeout back; on the Mac it holds while the window is open.
@MainActor
enum ScreenAwake {
    private static var screens = 0
    private static var macActivity: NSObjectProtocol?

    static func appeared() { screens += 1; update() }
    static func disappeared() { screens = max(0, screens - 1); update() }

    private static func update() {
        let on = screens > 0
        if ProcessInfo.processInfo.isMacCatalystApp {
            // The idle timer does nothing for a Mac's display; an activity keeps it awake.
            if on, macActivity == nil {
                macActivity = ProcessInfo.processInfo.beginActivity(options: .idleDisplaySleepDisabled, reason: "Watching video")
            } else if !on, let activity = macActivity {
                ProcessInfo.processInfo.endActivity(activity)
                macActivity = nil
            }
        } else if UIApplication.shared.isIdleTimerDisabled != on {
            UIApplication.shared.isIdleTimerDisabled = on
        }
    }
}

extension View {
    /// Keeps the screen on while this view is shown.
    func keepsScreenOn() -> some View {
        onAppear { ScreenAwake.appeared() }
            .onDisappear { ScreenAwake.disappeared() }
    }
}
