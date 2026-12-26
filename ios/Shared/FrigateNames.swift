import Foundation

/// Frigate's names as people see them, shared by the app and its notification extension.
enum FrigateNames {
    /// "front_door" -> "Front door", for cameras and zones without a friendly name.
    static func pretty(_ raw: String) -> String {
        let s = raw.replacingOccurrences(of: "_", with: " ")
        return s.prefix(1).uppercased() + s.dropFirst()
    }

    /// The friendly name from Frigate's config, or the name tidied up when it has none.
    static func friendly(_ friendly: String?, _ raw: String) -> String {
        guard let friendly, !friendly.allSatisfy(\.isWhitespace) else { return pretty(raw) }
        return friendly
    }

    /// Frigate object label in the user's language (table Labels.xcstrings), e.g. person -> persoon,
    /// with a capital first letter like Frigate's web UI.
    static func label(_ raw: String) -> String {
        let pretty = raw.replacingOccurrences(of: "_", with: " ")
        let name = Bundle.main.localizedString(forKey: raw, value: pretty, table: "Labels")
        return name.prefix(1).uppercased() + name.dropFirst()
    }
}
