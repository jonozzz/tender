import AVFoundation

/// The app's audio session. Music or a podcast from another app keeps playing while the app
/// only shows video: tiles, the recent alerts and muted cameras or recordings play silently and
/// mix with it. Only a camera or recording with its sound on pauses other audio, and muting it
/// again lets that audio carry on. Talk uses its own session (play and record) while it lasts.
/// Several players can have their sound on at once (live tiles): each says so with itself as
/// owner, and other audio may carry on only when the last of them is muted.
@MainActor
enum AppAudio {
    /// Whether a camera or recording plays sound now.
    private(set) static var soundOn = false
    private static var owners = Set<ObjectIdentifier>()
    /// The owner of callers that give none (the recording player).
    private static let anyOwner = NSObject()

    /// At launch: video without sound, mixed with other apps' audio.
    static func start() {
        guard AVAudioSession.sharedInstance().category != .playAndRecord else { return }
        apply()
    }

    /// A camera or recording plays with its sound on.
    static func sound(_ owner: AnyObject? = nil) {
        owners.insert(ObjectIdentifier(owner ?? anyOwner))
        soundOn = true
        let session = AVAudioSession.sharedInstance()
        if session.category != .playAndRecord { apply() }
        try? session.setActive(true)
    }

    /// Its sound was turned off: mix with other audio again, and let audio this app paused resume.
    static func soundOff(_ owner: AnyObject? = nil) {
        owners.remove(ObjectIdentifier(owner ?? anyOwner))
        guard soundOn, owners.isEmpty else { return }
        soundOn = false
        let session = AVAudioSession.sharedInstance()
        guard session.category != .playAndRecord else { return }
        apply()
        try? session.setActive(false, options: .notifyOthersOnDeactivation)
    }

    /// After talking: back to playback, with or without sound as before.
    static func endTalk() {
        guard AVAudioSession.sharedInstance().category == .playAndRecord else { return }
        apply()
    }

    /// Picture in picture needs a playback session that is active.
    static func activateForPiP() {
        let session = AVAudioSession.sharedInstance()
        if session.category != .playAndRecord && session.category != .playback { apply() }
        do { try session.setActive(true) } catch { NSLog("Tender PiP audio session: \(error.localizedDescription)") }
    }

    private static func apply() {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback,
                                                         options: soundOn ? [] : [.mixWithOthers])
    }
}
