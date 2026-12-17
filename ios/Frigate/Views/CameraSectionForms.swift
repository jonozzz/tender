import SwiftUI

// Birdseye, live playback, timestamp style and ONVIF: the camera sections of Frigate's settings
// that are not about detecting, for all cameras or one, as Frigate's web interface has them.

enum CameraSections {
    private static let label: (String) -> String = { FrigateFormat.labelName($0).capitalizedFirst }
    private static let zoneName: (String) -> String = { FrigateFormat.prettyName($0) }

    /// When a camera shows in Birdseye. Frigate 0.18 has one mode; later versions a list of activities.
    private static func birdseyeMode(_ config: [String: Any]) -> ConfigField {
        if (config["birdseye"] as? [String: Any])?["modes"] != nil {
            let titles = ["all_objects": L("Objects"), "alerts": L("Alerts"), "detections": L("Detections"),
                          "motion": L("Motion"), "continuous": L("Always")]
            return ConfigField(path: "modes", title: L("Activity"),
                               kind: .labels(options: Array(titles.keys), display: { titles[$0] ?? FrigateFormat.prettyName($0) }),
                               footer: L("A camera shows in Birdseye during the activity picked."))
        }
        return ConfigField(path: "mode", title: L("Show a camera"),
                           kind: .choice(options: [("objects", L("With tracked objects")), ("motion", L("With motion")),
                                                   ("continuous", L("Always"))]),
                           defaultText: "objects")
    }

    /// Encoding quality of an mpeg1 stream, as Frigate counts it.
    private static func quality(restart: Bool) -> ConfigField {
        ConfigField(path: "quality", title: L("Quality"), kind: .number(unit: "", step: 1, min: 1, max: 31),
                    footer: L("Quality: 1 is the best, 31 the lowest."), restart: restart, defaultNumber: 8)
    }

    static func birdseye(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "birdseye", camera: camera, title: L("Birdseye"),
                       intro: L("One view of all cameras that shows those with activity, in Frigate's web interface and as a stream.")) { config in
            var groups = [ConfigGroup(fields: [
                ConfigField(path: "enabled", title: L("Birdseye"), kind: .toggle, restart: camera == nil, defaultBool: true),
                birdseyeMode(config)])]
            // The rest is for the view as a whole.
            if camera == nil {
                groups.append(ConfigGroup(fields: [
                    ConfigField(path: "inactivity_threshold", title: L("Hide after inactivity"), kind: .number(unit: "s", step: 5, min: 1, max: 3600),
                                defaultNumber: 30),
                    ConfigField(path: "restream", title: L("Restream over RTSP"), kind: .toggle,
                                footer: L("Makes Birdseye a stream for other apps; it then runs all the time."), restart: true)]))
                groups.append(ConfigGroup(title: L("Picture"), fields: [
                    ConfigField(path: "width", title: L("Width"), kind: .number(unit: "px", step: 40, min: 320, max: 3840), restart: true, defaultNumber: 1280),
                    ConfigField(path: "height", title: L("Height"), kind: .number(unit: "px", step: 40, min: 180, max: 2160), restart: true, defaultNumber: 720),
                    quality(restart: true)]))
            }
            return groups
        }
    }

    static func live(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "live", camera: camera, title: L("Live playback"),
                       intro: L("The jsmpeg stream of Frigate's web interface, used when a camera has no go2rtc stream.")) { _ in
            [ConfigGroup(fields: [
                ConfigField(path: "height", title: L("Height"), kind: .number(unit: "px", step: 40, min: 120, max: 2160),
                            footer: L("Height: at most the camera's detect height."), restart: true, defaultNumber: 720),
                quality(restart: true)])]
        }
    }

    static func timestamp(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "timestamp_style", camera: camera, title: L("Timestamp style"),
                       intro: L("How the date and time look on snapshots that show them.")) { _ in
            let color: (String, String) -> ConfigField = { path, title in
                ConfigField(path: "color.\(path)", title: title, kind: .number(unit: "", step: 5, min: 0, max: 255),
                            footer: path == "blue" ? L("0 to 255 each; all three at 255 is white.") : nil, defaultNumber: 255)
            }
            return [ConfigGroup(fields: [
                        ConfigField(path: "position", title: L("Position"),
                                    kind: .choice(options: [("tl", L("Top left")), ("tr", L("Top right")),
                                                            ("bl", L("Bottom left")), ("br", L("Bottom right"))]),
                                    defaultText: "tl"),
                        ConfigField(path: "format", title: L("Format"), kind: .text(placeholder: "%m/%d/%Y %H:%M:%S"),
                                    footer: L("Written in Python's strftime codes. Left empty, Frigate uses its own.")),
                        ConfigField(path: "thickness", title: L("Thickness"), kind: .number(unit: "", step: 1, min: 1, max: 10), defaultNumber: 2)]),
                    ConfigGroup(title: L("Color"), fields: [color("red", L("Red")), color("green", L("Green")), color("blue", L("Blue"))])]
        }
    }

    static func onvif(serverID: UUID, camera: String) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "onvif", camera: camera, title: "ONVIF",
                       intro: L("The camera's ONVIF connection, for pan, tilt and zoom and for autotracking.")) { config in
            let zones = ServerSections.zones(config, camera: camera)
            let on = "autotracking.enabled"
            return [
                ConfigGroup(title: L("Connection"), fields: [
                    ConfigField(path: "host", title: L("Host"), kind: .text(placeholder: L("e.g. 192.168.1.10"))),
                    ConfigField(path: "port", title: L("Port"), kind: .number(unit: "", step: 1, min: 1, max: 65535), defaultNumber: 8000),
                    ConfigField(path: "user", title: L("Username"), kind: .text(placeholder: "")),
                    ConfigField(path: "password", title: L("Password"), kind: .password),
                    ConfigField(path: "profile", title: L("Profile"), kind: .text(placeholder: L("Automatic"))),
                    ConfigField(path: "tls_insecure", title: L("Skip the TLS check"), kind: .toggle),
                    ConfigField(path: "ignore_time_mismatch", title: L("Ignore a time difference"), kind: .toggle)]),
                ConfigGroup(title: L("Autotracking"), fields: [
                    ConfigField(path: on, title: L("Autotracking"), kind: .toggle,
                                footer: L("The camera follows a tracked object and keeps it in the middle.")),
                    ConfigField(path: "autotracking.track", title: L("Track"),
                                kind: .labels(options: ServerSections.objectLabels(config), display: label), shownWhen: on),
                    ConfigField(path: "autotracking.required_zones", title: L("Start in zones"),
                                kind: .labels(options: zones, display: zoneName),
                                footer: zones.isEmpty ? L("Autotracking needs a zone to start in: add one under Zones and masks.")
                                                      : L("Following starts once an object enters one of these zones."),
                                shownWhen: on),
                    ConfigField(path: "autotracking.zooming", title: L("Zoom"),
                                kind: .choice(options: [("disabled", L("Off")), ("absolute", L("Absolute")), ("relative", L("Relative"))]),
                                footer: L("Zoom: absolute works with most cameras, relative zooms while it pans and tilts."),
                                defaultText: "disabled", shownWhen: on),
                    ConfigField(path: "autotracking.zoom_factor", title: L("Zoom factor"), kind: .number(unit: "", step: 0.05, min: 0.1, max: 0.75),
                                footer: L("Zoom factor: higher zooms in closer, but may lose the object."), defaultNumber: 0.3, shownWhen: on),
                    ConfigField(path: "autotracking.return_preset", title: L("Return to preset"), kind: .text(placeholder: "home"),
                                defaultText: "home", shownWhen: on),
                    ConfigField(path: "autotracking.timeout", title: L("Return after"), kind: .number(unit: "s", step: 1, min: 0, max: 600),
                                defaultNumber: 10, shownWhen: on),
                    ConfigField(path: "autotracking.calibrate_on_startup", title: L("Calibrate on start"), kind: .toggle,
                                footer: L("Measures the camera's motors when Frigate starts, for more precise following."),
                                restart: true, shownWhen: on)])]
        }
    }
}
