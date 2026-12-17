import SwiftUI

/// The enrichments as Frigate's web interface has them under Settings → Enrichments: semantic search,
/// face and plate recognition, audio transcription and bird classification, each a top-level section.
/// Face and plate recognition and audio transcription also have a few settings per camera.
enum EnrichmentSections {
    /// The model sizes Frigate offers for its own models.
    private static var modelSize: ConfigField.Kind {
        .choice(options: [("small", L("Small model")), ("large", L("Large model"))])
    }

    /// GenAI providers with this role, offered next to Frigate's own models (Frigate 0.18+).
    private static func providers(_ config: [String: Any], role: String) -> [(value: String, title: String)] {
        GenAI.providers(in: config)
            .filter { (($0.node["roles"] as? [String]) ?? []).contains(role) }
            .map { ($0.name, $0.name) }
    }

    private static func score(_ path: String, _ title: String, _ value: Double, footer: String? = nil) -> ConfigField {
        ConfigField(path: path, title: title, kind: .number(unit: "score", step: 0.05, min: 0.05, max: 1), footer: footer, defaultNumber: value)
    }

    /// While the section's own switch is on.
    private static let on: ([String: ConfigValue]) -> Bool = { $0["enabled"] == .bool(true) }

    static func semanticSearch(serverID: UUID) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "semantic_search", camera: nil, title: L("Semantic search"),
                       intro: L("Find tracked objects in Explore by describing them or by a picture that looks alike."),
                       extra: AnyView(VStack(alignment: .leading, spacing: 8) {
                           ReindexCard(serverID: serverID)
                           TriggersCard(serverID: serverID)
                       })) { config in
            [ConfigGroup(fields: [ConfigField(path: "enabled", title: L("Semantic search"), kind: .toggle, restart: true)]),
             ConfigGroup(title: L("Model"), fields: [
                ConfigField(path: "model", title: L("Model"),
                            kind: .choice(options: [("jinav1", "Jina CLIP v1"), ("jinav2", "Jina CLIP v2")] + providers(config, role: "embeddings")),
                            footer: L("Jina CLIP v2 is more accurate and understands more languages, but needs more memory. A GenAI provider with the Embedding role works too."),
                            restart: true, defaultText: "jinav1"),
                ConfigField(path: "model_size", title: L("Model size"), kind: modelSize,
                            footer: L("Small runs on the processor; large usually needs a graphics card."), restart: true, defaultText: "small"),
             ], visible: on)]
        }
    }

    static func faceRecognition(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "face_recognition", camera: camera, title: L("Face recognition"),
                       intro: camera == nil ? L("Frigate puts a name to the faces it knows from the face library.") : nil) { _ in
            let enabled = ConfigField(path: "enabled", title: L("Face recognition"), kind: .toggle, restart: camera == nil)
            let minArea = ConfigField(path: "min_area", title: L("Minimum face area"), kind: .number(unit: "px", step: 50, min: 0, max: 100_000),
                                      footer: camera == nil ? nil : L("Smaller faces are not recognized; in pixels of the detect resolution."),
                                      defaultNumber: 750)
            guard camera == nil else { return [ConfigGroup(fields: [enabled, minArea])] }
            return [
                ConfigGroup(fields: [enabled]),
                ConfigGroup(title: L("Model"), fields: [
                    ConfigField(path: "model_size", title: L("Model size"), kind: modelSize,
                                footer: L("Small runs on the processor; large usually needs a graphics card."), restart: true, defaultText: "small"),
                ], visible: on),
                ConfigGroup(title: L("Recognition"), fields: [
                    score("unknown_score", L("Unknown score threshold"), 0.8,
                          footer: L("A face scoring below the unknown score stays unknown; from the recognition threshold it gets the person's name.")),
                    score("detection_threshold", L("Detection threshold"), 0.7),
                    score("recognition_threshold", L("Recognition threshold"), 0.9),
                    minArea,
                    ConfigField(path: "min_faces", title: L("Minimum faces"), kind: .number(unit: "", step: 1, min: 1, max: 6),
                                footer: L("How often a person's face has to be recognized before the name is given."), defaultNumber: 1),
                    ConfigField(path: "save_attempts", title: L("Save attempts"), kind: .number(unit: "", step: 10, min: 0, max: 1000),
                                footer: L("How many recent attempts the face library keeps."), defaultNumber: 200),
                    ConfigField(path: "blur_confidence_filter", title: L("Blur confidence filter"), kind: .toggle,
                                footer: L("Lowers the score of blurry faces, against false matches."), defaultBool: true),
                ], visible: on),
            ]
        }
    }

    static func plates(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "lpr", camera: camera, title: L("License plate recognition"),
                       intro: camera == nil ? L("Frigate reads the plates of cars it tracks and names known plates.") : nil,
                       extra: camera == nil ? AnyView(PlateListsCard(serverID: serverID)) : nil) { _ in
            let enabled = ConfigField(path: "enabled", title: L("License plate recognition"), kind: .toggle)
            let minArea = ConfigField(path: "min_area", title: L("Minimum plate area"), kind: .number(unit: "px", step: 100, min: 0, max: 100_000),
                                      defaultNumber: 1000)
            // Global, Frigate loads the enhancement at start; per camera it applies at once.
            let enhancement = ConfigField(path: "enhancement", title: L("Enhancement level"), kind: .number(unit: "", step: 1, min: 0, max: 10),
                                          footer: L("Sharpens plates before reading them. Levels above 5 mostly help with plates at night."),
                                          restart: camera == nil, defaultNumber: 0)
            guard camera == nil else { return [ConfigGroup(fields: [enabled, minArea, enhancement])] }
            return [
                ConfigGroup(fields: [enabled]),
                ConfigGroup(title: L("Model"), fields: [
                    ConfigField(path: "model_size", title: L("Model size"), kind: modelSize,
                                footer: L("Most servers do best with small."), restart: true, defaultText: "small"),
                ], visible: on),
                ConfigGroup(title: L("Recognition"), fields: [
                    score("detection_threshold", L("Detection threshold"), 0.7),
                    minArea,
                    score("recognition_threshold", L("Recognition threshold"), 0.9,
                          footer: L("Detection threshold: how sure Frigate must be that it sees a plate. Recognition threshold: how sure it must be of the text before adding it to the object.")),
                    ConfigField(path: "min_plate_length", title: L("Min plate length"), kind: .number(unit: "", step: 1, min: 1, max: 15), defaultNumber: 4),
                    ConfigField(path: "format", title: L("Plate format regex"), kind: .text(placeholder: L("Any")),
                                footer: L("A regular expression plates must match, e.g. ^[A-Z]{2}-[0-9]{3}-[A-Z]$. Empty: any plate.")),
                    ConfigField(path: "match_distance", title: L("Match distance"), kind: .number(unit: "", step: 1, min: 0, max: 5),
                                footer: L("How many characters may differ from a known plate."), defaultNumber: 1),
                    enhancement,
                    ConfigField(path: "debug_save_plates", title: L("Save debug plates"), kind: .toggle,
                                footer: L("Keeps a picture of every plate Frigate reads, to find out why one is missed.")),
                ], visible: on),
            ]
        }
    }

    static func audioTranscription(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "audio_transcription", camera: camera, title: L("Audio transcription"),
                       intro: camera == nil ? L("Frigate writes out the speech that audio detection hears; the text shows with the object in Explore.") : nil) { config in
            let enabled = ConfigField(path: "enabled", title: L("Audio transcription"), kind: .toggle, restart: camera == nil)
            guard camera == nil else { return [ConfigGroup(fields: [enabled])] }
            // Picking a GenAI provider for transcription came with Frigate 0.18.
            let model: [ConfigField] = (config["audio_transcription"] as? [String: Any])?["model"] == nil ? [] : [
                ConfigField(path: "model", title: L("Model"), kind: .choice(options: [("whisper", "Whisper")] + providers(config, role: "transcribe")),
                            footer: L("Whisper runs on this server; a GenAI provider with the Transcription role works too."), restart: true, defaultText: "whisper"),
            ]
            return [
                ConfigGroup(fields: [enabled]),
                ConfigGroup(title: L("Model"), fields: model + [
                    ConfigField(path: "language", title: L("Transcription language"), kind: .text(placeholder: "auto"),
                                footer: L("A language code such as en or nl, or auto to let the model detect it."), restart: true, defaultText: "auto"),
                    ConfigField(path: "device", title: L("Transcription device"), kind: .choice(options: [("CPU", "CPU"), ("GPU", "GPU")]),
                                footer: L("The GPU only works with an NVIDIA graphics card."), restart: true, defaultText: "CPU"),
                    ConfigField(path: "model_size", title: L("Model size"), kind: modelSize, restart: true, defaultText: "small"),
                ], visible: on),
            ]
        }
    }

    static func birds(serverID: UUID) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "classification", camera: nil, title: L("Bird classification"),
                       intro: L("Frigate names the species of the birds it sees. Your own classification models are under Classification.")) { _ in
            [ConfigGroup(fields: [
                ConfigField(path: "bird.enabled", title: L("Bird classification"), kind: .toggle, restart: true),
                ConfigField(path: "bird.threshold", title: L("Minimum score"), kind: .number(unit: "score", step: 0.05, min: 0.05, max: 1),
                            defaultNumber: 0.9, shownWhen: "bird.enabled"),
            ])]
        }
    }
}

/// One screen with a row per enrichment, each opening its form.
struct EnrichmentsView: View {
    let serverID: UUID
    @Environment(AppModel.self) private var model
    @State private var config: [String: Any]?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                ScreenTitle(text: L("Enrichments"), showsBack: true).padding(.top, 8)
                Text("Extra recognition on top of object detection. Switching one on makes Frigate load a model, which takes memory and a restart.")
                    .font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
                VStack(spacing: 0) {
                    link(L("Semantic search"), "magnifyingglass", "semantic_search") { EnrichmentSections.semanticSearch(serverID: serverID) }
                    Divider().overlay(Theme.cardBorder)
                    link(L("Face recognition"), "face.smiling", "face_recognition") { EnrichmentSections.faceRecognition(serverID: serverID, camera: nil) }
                    Divider().overlay(Theme.cardBorder)
                    link(L("License plate recognition"), "123.rectangle", "lpr") { EnrichmentSections.plates(serverID: serverID, camera: nil) }
                    // Audio transcription came with Frigate 0.17, bird classification with 0.16.
                    if config?["audio_transcription"] != nil {
                        Divider().overlay(Theme.cardBorder)
                        link(L("Audio transcription"), "text.bubble", "audio_transcription") { EnrichmentSections.audioTranscription(serverID: serverID, camera: nil) }
                    }
                    if (config?["classification"] as? [String: Any])?["bird"] != nil {
                        Divider().overlay(Theme.cardBorder)
                        link(L("Bird classification"), "bird", "classification.bird") { EnrichmentSections.birds(serverID: serverID) }
                    }
                }
                .card(radius: 12)
            }
            .padding(.horizontal, 16).readableWidth().padding(.bottom, 24)
        }
        .screenBackground()
        .toolbar(.hidden, for: .navigationBar)
        // Again on coming back from a form, so the rows show what was just saved.
        .task { config = try? await model.connection(for: serverID)?.client?.rawConfig() }
    }

    /// "On" or "Off" for the section's switch at this dotted path, once the config is loaded.
    private func state(_ path: String) -> String {
        guard let on = config?.value(at: path + ".enabled") as? Bool else { return "" }
        return on ? L("On") : L("Off")
    }

    private func link<Destination: View>(_ title: String, _ icon: String, _ path: String,
                                         @ViewBuilder destination: @escaping () -> Destination) -> some View {
        NavigationLink { destination() } label: {
            SettingsRow(icon: icon, tint: Theme.accent, title: title, value: state(path))
        }
        .buttonStyle(.plain)
    }
}

/// Frigate's "Reindex now": builds the embeddings of every tracked object again, in the background.
struct ReindexCard: View {
    let serverID: UUID
    @Environment(AppModel.self) private var model
    @State private var confirming = false
    @State private var busy = false
    @State private var message: String?

    private var conn: ServerConnection? { model.connection(for: serverID) }

    var body: some View {
        if conn?.config?.semanticSearch == true, conn?.isAdmin == true {
            VStack(alignment: .leading, spacing: 8) {
                SectionLabel(text: L("Reindex")).padding(.top, 10)
                Button { confirming = true } label: {
                    SettingsRow(icon: "arrow.clockwise", tint: Theme.accent, title: L("Reindex now"), chevron: false, pending: busy)
                }
                .buttonStyle(.plain)
                .disabled(busy)
                .card(radius: 12)
                Text("Builds the search data of all tracked objects again. It runs in the background and can keep the processor busy for a long time.")
                    .font(.system(size: 12)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
            }
            .alert(L("Reindex all tracked objects?"), isPresented: $confirming) {
                Button("Cancel", role: .cancel) {}
                Button(L("Reindex")) { Task { await reindex() } }
            } message: {
                Text("This can take a long time and keep the processor busy. You can follow the progress in Explore.")
            }
            .alert(L("Reindex"), isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
                Button("OK", role: .cancel) {}
            } message: { Text(message ?? "") }
        }
    }

    private func reindex() async {
        guard let client = conn?.client else { return }
        busy = true
        defer { busy = false }
        do {
            _ = try await client.sendJSON("PUT", "reindex", json: nil)
            message = L("Reindexing has started. You can follow the progress in Explore.")
        } catch {
            message = error.localizedDescription
        }
    }
}
