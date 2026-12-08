import Foundation

/// Frigate's names as people see them, shared by the app and its notification extension.
enum FrigateNames {
    /// "front_door" -> "Front door", for cameras without a friendly name and for zones.
    static func pretty(_ raw: String) -> String {
        let s = raw.replacingOccurrences(of: "_", with: " ")
        return s.prefix(1).uppercased() + s.dropFirst()
    }

    /// Frigate object label in the user's language (table Labels.xcstrings), e.g. person -> persoon,
    /// with a capital first letter like Frigate's web UI.
    static func label(_ raw: String) -> String {
        let pretty = raw.replacingOccurrences(of: "_", with: " ")
        let name = Bundle.main.localizedString(forKey: raw, value: pretty, table: "Labels")
        return name.prefix(1).uppercased() + name.dropFirst()
    }
}
