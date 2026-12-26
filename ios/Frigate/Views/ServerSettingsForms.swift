import SwiftUI

// The sections of a server's settings (snapshots, motion, review, …) as forms over Frigate's config.
// Each form reads its values from /api/config, collects changes, and saves them in one go as
// Frigate's own settings pages do: PUT /api/config/set with the changed keys, the update topic that
// applies them at once, and a restart only where Frigate needs one.

/// One value in a form.
enum ConfigValue: Equatable {
    case bool(Bool)
    case number(Double)
    case list([String])
    case text(String)

    /// As JSON for Frigate: whole numbers as integers.
    var json: Any {
        switch self {
        case .bool(let b): return b
        case .number(let n): return n.rounded() == n ? Int(n) as Any : n as Any
        case .list(let l): return l
        case .text(let t): return t
        }
    }
}

/// A setting in a form, at a dotted path under the section ("retain.default").
struct ConfigField: Identifiable {
    enum Kind {
        case toggle
        /// A whole or decimal number with a unit shown after it ("d", "s", "%").
        case number(unit: String, step: Double, min: Double, max: Double)
        /// A list picked from options (labels, zones).
        case labels(options: [String], display: (String) -> String)
        /// An email address, on one line.
        case email(placeholder: String)
        /// Free text over several lines (a GenAI prompt); left empty, Frigate uses its own.
        case prompt(placeholder: String)
        /// One of a few values, picked from a menu: (value in the config, what the menu shows).
        case choice(options: [(value: String, title: String)])
        /// Text on one line (a plate format, a language code); left empty, the key is removed.
        case text(placeholder: String)
        /// A password Frigate keeps to itself: /api/config gives only `GenAI.savedKey` for a saved one,
        /// so the field starts empty and sends something only when one is typed.
        case password
    }
    let path: String
    let title: String
    let kind: Kind
    var footer: String? = nil
    /// Changing it takes a restart of Frigate.
    var restart = false
    /// What Frigate uses when the config does not set it.
    var defaultNumber: Double? = nil
    var defaultBool: Bool? = nil
    var defaultText: String? = nil
    /// Shown only while the toggle at this path is on (an alert's labels while alerts are on).
    var shownWhen: String? = nil
    var id: String { path }
}

struct ConfigGroup: Identifiable {
    var title: String?
    var fields: [ConfigField]
    /// Shown only while this holds for the form's current values (e.g. a label's filters while it is tracked).
    var visible: (([String: ConfigValue]) -> Bool)? = nil
    var id: String { (title ?? "") + fields.map(\.path).joined() }
}

/// Where Frigate applies a section at once, as its web interface sends it.
enum ConfigTopics {
    /// Sections whose global value is every camera's default: a global change goes to all cameras.
    static let cameraDefaults: Set<String> = ["detect", "objects", "motion", "record", "snapshots", "review", "audio", "notifications", "ffmpeg"]
    static let cameraSections: Set<String> = ["detect", "record", "snapshots", "motion", "objects", "review", "audio", "notifications",
                                              "live", "birdseye", "face_recognition", "lpr", "semantic_search", "audio_transcription",
                                              "mqtt", "onvif", "zones", "ui", "timestamp_style"]

    static func topic(section: String, camera: String?) -> String? {
        if let camera { return cameraSections.contains(section) ? "config/cameras/\(camera)/\(section)" : nil }
        return cameraDefaults.contains(section) ? "config/cameras/*/\(section)" : "config/\(section)"
    }
}

/// A section of the config as a form, for all cameras or one.
struct ConfigFormView: View {
    let serverID: UUID
    /// The config section, e.g. "snapshots"; empty for paths from the root ("objects.genai.enabled").
    let section: String
    let camera: String?
    let title: String
    var intro: String? = nil
    /// Shown below the fields, for what is not a field of this section (a camera's place in the order).
    var extra: AnyView? = nil
    /// Shown above the fields (GenAI's providers above its descriptions).
    var header: AnyView? = nil
    /// Built once the config is loaded (options such as labels and zones come from it).
    let groups: ([String: Any]) -> [ConfigGroup]

    @Environment(AppModel.self) private var model
    @State private var config: [String: Any]?
    @State private var builtGroups: [ConfigGroup] = []
    @State private var original: [String: ConfigValue] = [:]
    @State private var values: [String: ConfigValue] = [:]
    @State private var role: String?
    @State private var saving = false
    @State private var errorMessage: String?

    private var conn: ServerConnection? { model.connection(for: serverID) }
    private var isAdmin: Bool { role == nil || role == "admin" }
    private var shownGroups: [ConfigGroup] { builtGroups.filter { $0.visible?(values) ?? true } }
    private var fields: [ConfigField] { shownGroups.flatMap(\.fields) }
    private var changed: [ConfigField] { fields.filter { values[$0.path] != original[$0.path] } }
    private var needsRestart: Bool { changed.contains(where: \.restart) }

    var body: some View {
        ZStack(alignment: .bottom) {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    ScreenTitle(text: fullTitle, showsBack: true).padding(.top, 8)
                    if let intro { Text(intro).font(.system(size: 13)).foregroundStyle(Theme.textSecondary) }
                    if !overridingCameras.isEmpty {
                        Label(L("These cameras set this themselves and keep their own value: \(overridingCameras.joined(separator: ", "))"),
                              systemImage: "info.circle")
                            .font(.system(size: 12)).foregroundStyle(Theme.textSecondary)
                    }
                    if let header { header }
                    if config == nil {
                        ProgressView().frame(maxWidth: .infinity, minHeight: 120)
                    } else {
                        ForEach(shownGroups) { group in
                            if let t = group.title { SectionLabel(text: t).padding(.top, 10) }
                            VStack(spacing: 0) {
                                ForEach(Array(shownFields(group).enumerated()), id: \.element.id) { i, field in
                                    if i > 0 { Divider().overlay(Theme.cardBorder) }
                                    row(field)
                                }
                            }
                            .card(radius: 12)
                            ForEach(shownFields(group).compactMap(\.footer), id: \.self) { f in
                                Text(f).font(.system(size: 12)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
                            }
                        }
                        if let extra { extra }
                    }
                }
                .padding(.horizontal, 16).readableWidth()
                .padding(.bottom, changed.isEmpty ? 24 : (needsRestart ? 200 : 150))
            }
            if !changed.isEmpty {
                SaveBar(count: changed.count, restart: needsRestart, saving: saving,
                        undo: { values = original },
                        save: { restart in Task { await save(restart: restart) } })
                    .padding(.horizontal, 12).readableWidth().padding(.bottom, 12)
            }
        }
        .animation(.easeOut(duration: 0.2), value: changed.isEmpty)
        .animation(.easeOut(duration: 0.2), value: switchedOn)
        .screenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .task { await load() }
        .alert("Not saved", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(errorMessage ?? "") }
    }

    private func isOn(_ path: String) -> Bool {
        if case .bool(let b) = values[path] { return b }
        return false
    }

    private func shownFields(_ group: ConfigGroup) -> [ConfigField] {
        group.fields.filter { f in f.shownWhen.map(isOn) ?? true }
    }

    /// The toggles that show or hide other fields, to animate the change.
    private var switchedOn: [Bool] { Set(fields.compactMap(\.shownWhen)).sorted().map(isOn) }

    private var fullTitle: String {
        guard let camera else { return title }
        let name = conn?.config?.cameras[camera]?.displayName ?? FrigateFormat.prettyName(camera)
        return "\(title) · \(name)"
    }

    @ViewBuilder
    private func row(_ field: ConfigField) -> some View {
        let isChanged = values[field.path] != original[field.path]
        switch field.kind {
        case .toggle:
            Toggle(isOn: Binding(get: { if case .bool(let b) = values[field.path] { return b }; return false },
                                 set: { values[field.path] = .bool($0) })) {
                Text(field.title).font(.system(size: 15)).foregroundStyle(isChanged ? Theme.accent : Theme.text)
            }
            .tint(Theme.online)
            .disabled(!isAdmin)
            .padding(.horizontal, 14).padding(.vertical, 8)
        case .number(let unit, let step, let lo, let hi):
            let n: Double = { if case .number(let n) = values[field.path] { return n }; return 0 }()
            HStack {
                Text(field.title).font(.system(size: 15))
                Spacer(minLength: 8)
                NumberStepper(value: n, unit: unit, step: step, min: lo, max: hi, highlighted: isChanged, enabled: isAdmin) {
                    values[field.path] = .number($0)
                }
            }
            .padding(.horizontal, 14).padding(.vertical, 8)
        case .labels(let options, let display):
            let selected: [String] = { if case .list(let l) = values[field.path] { return l }; return [] }()
            VStack(alignment: .leading, spacing: 8) {
                Text(field.title).font(.system(size: 15)).foregroundStyle(isChanged ? Theme.accent : Theme.text)
                FlowLayout(spacing: 6) {
                    ForEach(Array(Set(options + selected)).sorted { display($0) < display($1) }, id: \.self) { option in
                        let on = selected.contains(option)
                        Button {
                            values[field.path] = .list((on ? selected.filter { $0 != option } : selected + [option]).sorted())
                        } label: {
                            Text(display(option))
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(on ? Theme.onColor : Theme.text)
                                .padding(.horizontal, 10).padding(.vertical, 5)
                                .background(on ? Theme.accent : Theme.control, in: Capsule())
                                .overlay(Capsule().stroke(on ? .clear : Theme.controlBorder, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                        .disabled(!isAdmin)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 14).padding(.vertical, 10)
        case .email(let placeholder):
            HStack {
                Text(field.title).font(.system(size: 15)).foregroundStyle(isChanged ? Theme.accent : Theme.text)
                Spacer(minLength: 8)
                TextField(placeholder, text: Binding(get: { if case .text(let t) = values[field.path] { return t }; return "" },
                                                     set: { values[field.path] = .text($0.trimmingCharacters(in: .whitespaces)) }))
                    .multilineTextAlignment(.trailing)
                    .textContentType(.emailAddress).keyboardType(.emailAddress)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .font(.system(size: 15))
                    .disabled(!isAdmin)
            }
            .padding(.horizontal, 14).padding(.vertical, 12)
        case .prompt(let placeholder):
            VStack(alignment: .leading, spacing: 6) {
                Text(field.title).font(.system(size: 15)).foregroundStyle(isChanged ? Theme.accent : Theme.text)
                TextField(placeholder, text: Binding(get: { if case .text(let t) = values[field.path] { return t }; return "" },
                                                     set: { values[field.path] = .text($0) }),
                          axis: .vertical)
                    .lineLimit(3...12)
                    .font(.system(size: 14))
                    .foregroundStyle(Theme.text)
                    .disabled(!isAdmin)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 14).padding(.vertical, 10)
        case .choice(let options):
            let current: String = { if case .text(let t) = values[field.path] { return t }; return "" }()
            Menu {
                ForEach(options, id: \.value) { option in
                    MenuCheck(option.title, isOn: current == option.value) { values[field.path] = .text(option.value) }
                }
            } label: {
                HStack {
                    Text(field.title).font(.system(size: 15)).foregroundStyle(isChanged ? Theme.accent : Theme.text)
                    Spacer(minLength: 8)
                    // A value the menu does not offer (a provider since removed) shows as it is.
                    Text(options.first { $0.value == current }?.title ?? current)
                        .font(.system(size: 15)).foregroundStyle(Theme.textSecondary).lineLimit(1)
                    Image(systemName: "chevron.up.chevron.down").font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.textTertiary)
                }
                .padding(.horizontal, 14).padding(.vertical, 12)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!isAdmin)
        case .text(let placeholder):
            HStack {
                Text(field.title).font(.system(size: 15)).foregroundStyle(isChanged ? Theme.accent : Theme.text)
                Spacer(minLength: 8)
                // Spaces stay while typing (a time format has them); the ends are trimmed when saving.
                TextField(placeholder, text: Binding(get: { if case .text(let t) = values[field.path] { return t }; return "" },
                                                     set: { values[field.path] = .text($0) }))
                    .multilineTextAlignment(.trailing)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .font(.system(size: 15))
                    .disabled(!isAdmin)
            }
            .padding(.horizontal, 14).padding(.vertical, 12)
        case .password:
            let saved = original[field.path] == .text(GenAI.savedKey)
            HStack {
                Text(field.title).font(.system(size: 15)).foregroundStyle(isChanged ? Theme.accent : Theme.text)
                Spacer(minLength: 8)
                RevealableField(text: Binding(get: { if case .text(let t) = values[field.path], t != GenAI.savedKey { return t }; return "" },
                                              // Emptied again: the saved one stays.
                                              set: { values[field.path] = .text($0.isEmpty && saved ? GenAI.savedKey : $0) }),
                                prompt: Text(saved ? L("Saved") : ""))
                    .multilineTextAlignment(.trailing)
                    .font(.system(size: 15))
                    .disabled(!isAdmin)
            }
            .padding(.horizontal, 14).padding(.vertical, 12)
        }
    }

    // MARK: Loading and saving

    private var sectionNode: [String: Any]? {
        if section.isEmpty { return config }
        if let camera {
            return ((config?["cameras"] as? [String: Any])?[camera] as? [String: Any])?[section] as? [String: Any]
        }
        return config?[section] as? [String: Any]
    }

    /// For a global form: cameras whose value differs from the saved global one, so a global change does not reach them.
    /// (Frigate's /api/config is resolved: every camera carries every section, so compare values, not keys.)
    private var overridingCameras: [String] {
        guard camera == nil, let cams = config?["cameras"] as? [String: Any] else { return [] }
        return cams.compactMap { name, raw -> String? in
            guard let node = (raw as? [String: Any])?[section] as? [String: Any],
                  fields.contains(where: { field in
                      let v = node.value(at: field.path)
                      guard v != nil, !(v is NSNull) else { return false }
                      return Self.value(v, for: field) != original[field.path]
                  }) else { return nil }
            return conn?.config?.cameras[name]?.displayName ?? FrigateFormat.prettyName(name)
        }.sorted()
    }

    private static func value(_ raw: Any?, for field: ConfigField) -> ConfigValue {
        switch field.kind {
        case .toggle: return .bool((raw as? Bool) ?? field.defaultBool ?? false)
        case .number: return .number((raw as? NSNumber)?.doubleValue ?? field.defaultNumber ?? 0)
        case .labels: return .list(((raw as? [String]) ?? (raw as? String).map { [$0] } ?? []).sorted())
        case .email, .prompt, .password: return .text((raw as? String) ?? "")
        case .choice, .text: return .text((raw as? String) ?? field.defaultText ?? "")
        }
    }

    private func load() async {
        guard let client = conn?.client else { return }
        async let cfg = try? client.rawConfig()
        async let r = client.role()
        guard let c = await cfg else { errorMessage = L("Could not load the settings."); return }
        role = await r
        config = c
        builtGroups = groups(c)
        var v: [String: ConfigValue] = [:]
        let node = sectionNode ?? [:]
        for field in builtGroups.flatMap(\.fields) { v[field.path] = Self.value(node.value(at: field.path), for: field) }
        original = v
        values = v
    }

    private func save(restart: Bool) async {
        guard let conn, let client = conn.client else { return }
        saving = true
        defer { saving = false }
        var node: [String: Any] = [:]
        for field in changed {
            guard let v = values[field.path] else { continue }
            if case .text(let t) = v, case .text = field.kind {
                node.setNested(field.path, t.trimmingCharacters(in: .whitespaces))
            } else {
                node.setNested(field.path, v.json)
            }
        }
        let data: [String: Any] = section.isEmpty ? node : camera.map { ["cameras": [$0: [section: node]]] } ?? [section: node]
        do {
            try await client.setConfig(data, requiresRestart: needsRestart,
                                       updateTopic: needsRestart ? nil : ConfigTopics.topic(section: section, camera: camera))
            if restart { try await client.restart() }
            await load()
            await conn.refresh(reloadConfig: true)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

// MARK: - Pieces

/// The bar at the bottom while a form has unsaved changes.
struct SaveBar: View {
    let count: Int
    var restart = false
    let saving: Bool
    let undo: () -> Void
    /// With `true`: save and restart Frigate.
    let save: (Bool) -> Void
    /// Which save was tapped, so its button shows the spinner.
    @State private var tappedRestart = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(count == 1 ? L("1 change") : L("\(count) changes")).font(.system(size: 14, weight: .semibold))
            Text(restart ? L("Frigate has to restart before this applies.") : L("Applies at once, no restart needed."))
                .font(.system(size: 12)).foregroundStyle(restart ? Theme.warning : Theme.textSecondary)
            if restart {
                // Three choices do not fit side by side on a phone: the one that restarts gets its own row.
                HStack(spacing: 8) {
                    barButton(L("Undo"), primary: false, action: undo)
                    barButton(L("Save only"), primary: false, busy: saving && !tappedRestart) { tappedRestart = false; save(false) }
                }
                barButton(L("Save and restart"), primary: true, busy: saving && tappedRestart) { tappedRestart = true; save(true) }
            } else {
                HStack(spacing: 8) {
                    barButton(L("Undo"), primary: false, action: undo)
                    barButton(L("Save"), primary: true, busy: saving) { save(false) }
                }
            }
        }
        .padding(14)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(Theme.controlBorder, lineWidth: 1))
        .shadow(color: .black.opacity(0.4), radius: 16, y: 6)
        .transition(.move(edge: .bottom).combined(with: .opacity))
    }

    private func barButton(_ title: String, primary: Bool, busy: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Group {
                if busy { ProgressView().tint(primary ? Theme.onColor : Theme.text) } else { Text(title).lineLimit(1).minimumScaleFactor(0.8) }
            }
            .font(.system(size: 14, weight: primary ? .bold : .semibold))
            .foregroundStyle(primary ? Theme.onColor : Theme.text)
            .frame(maxWidth: .infinity, minHeight: 36)
            .background(primary ? Theme.accent : Theme.control, in: RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.plain)
        .disabled(saving)
    }
}

/// − value +, for days, seconds and other whole numbers. A tap on the value lets you type it, for a
/// jump the buttons would take long for (1000 px to 100).
struct NumberStepper: View {
    let value: Double
    let unit: String
    var step: Double = 1
    var min: Double = 0
    var max: Double = .infinity
    var highlighted = false
    var enabled = true
    let set: (Double) -> Void

    @State private var editing = false
    @State private var text = ""
    @FocusState private var focused: Bool
    /// The value the field last passed on: anything else (Undo, − or +) closes the field.
    @State private var expected: Double = 0

    var body: some View {
        HStack(spacing: 0) {
            Button { set(Swift.max(min, value - step)) } label: {
                Image(systemName: "minus").frame(width: 36, height: 30).contentShape(Rectangle())
            }
            .disabled(value <= min)
            Group {
                if editing {
                    HStack(spacing: 3) {
                        // Empty, with the current value as the hint: typing replaces it at once.
                        TextField(currentText, text: $text)
                            .keyboardType(.numbersAndPunctuation)
                            .multilineTextAlignment(.trailing)
                            .focused($focused)
                            .onSubmit(commit)
                            .onChange(of: text) { _, t in typed(t) }
                            .fixedSize()
                        if let typedUnit { Text(typedUnit).foregroundStyle(Theme.textSecondary) }
                    }
                } else {
                    Button(action: startEditing) { Text(label) }
                        .buttonStyle(.plain)
                }
            }
            .font(.system(size: 14, weight: .semibold).monospacedDigit())
            .foregroundStyle(highlighted ? Theme.accent : Theme.text)
            .frame(minWidth: 64)
            Button { set(Swift.min(max, value + step)) } label: {
                Image(systemName: "plus").frame(width: 36, height: 30).contentShape(Rectangle())
            }
            .disabled(value >= max)
        }
        .font(.system(size: 13, weight: .bold))
        .foregroundStyle(Theme.accent)
        .background(Theme.control, in: RoundedRectangle(cornerRadius: 8))
        .overlay(RoundedRectangle(cornerRadius: 8).stroke(editing ? Theme.accent : Theme.controlBorder, lineWidth: 1))
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.5)
        .onChange(of: focused) { _, now in if !now && editing { commit() } }
        .onChange(of: value) { _, now in
            if editing && now != expected { editing = false; focused = false }
        }
    }

    /// Scores are typed as a percentage, as they are shown.
    private var scale: Double { unit == "score" ? 100 : 1 }

    /// The unit after the field while typing: "%" for scores, nothing for days (the label says "days").
    private var typedUnit: String? {
        switch unit {
        case "score": return "%"
        case "", "d": return nil
        default: return unit
        }
    }

    private var currentText: String {
        let n = value * scale
        return n.rounded() == n ? String(Int(n)) : String(n)
    }

    private func startEditing() {
        text = ""
        expected = value
        editing = true
        focused = true
    }

    /// A typed number within the limits counts at once, so leaving the field any way keeps it.
    private func typed(_ t: String) {
        guard let n = Double(t.replacingOccurrences(of: ",", with: ".").trimmingCharacters(in: .whitespaces)) else { return }
        let r = step >= 1 ? (n / scale).rounded() : (n / scale * 100).rounded() / 100
        if r >= min && r <= max && r != value { expected = r; set(r) }
    }

    private func commit() {
        editing = false
        focused = false
        guard let typed = Double(text.replacingOccurrences(of: ",", with: ".").trimmingCharacters(in: .whitespaces)) else { return }
        var n = typed / scale
        // Whole steps take whole numbers; finer ones keep two decimals.
        n = step >= 1 ? n.rounded() : (n * 100).rounded() / 100
        n = Swift.min(max, Swift.max(min, n))
        if n != value { set(n) }
    }

    private var label: String {
        let n = value.rounded() == value ? String(Int(value)) : String(format: "%.2f", value)
        if unit == "d" { return RecordSettingsView.days(value) }
        // Scores are 0…1 in the config, shown as a percentage.
        if unit == "score" { return "\(Int((value * 100).rounded())) %" }
        return unit.isEmpty ? n : "\(n) \(unit)"
    }
}

/// Chips that wrap onto the next line.
struct FlowLayout: Layout {
    var spacing: CGFloat = 6

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        var x: CGFloat = 0, y: CGFloat = 0, rowHeight: CGFloat = 0, widest: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > width { x = 0; y += rowHeight + spacing; rowHeight = 0 }
            x += size.width + spacing
            widest = Swift.max(widest, x - spacing)
            rowHeight = Swift.max(rowHeight, size.height)
        }
        return CGSize(width: proposal.width ?? widest, height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX, y = bounds.minY, rowHeight: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > bounds.minX && x + size.width > bounds.maxX { x = bounds.minX; y += rowHeight + spacing; rowHeight = 0 }
            view.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + spacing
            rowHeight = Swift.max(rowHeight, size.height)
        }
    }
}

extension Dictionary where Key == String, Value == Any {
    /// Any value at a dotted path.
    func value(at path: String) -> Any? {
        var node: Any? = self
        for part in path.split(separator: ".") { node = (node as? [String: Any])?[String(part)] }
        return node
    }
}

// MARK: - The sections

/// The forms of a server's settings, for all cameras (camera nil) or one.
enum ServerSections {
    /// Labels to offer: those the server tracks anywhere, and the common ones.
    static func objectLabels(_ config: [String: Any]) -> [String] {
        var labels: Set<String> = ["person", "car", "bicycle", "motorcycle", "bus", "truck", "dog", "cat", "bird", "horse", "package"]
        for cam in (config["cameras"] as? [String: Any])?.values.compactMap({ $0 as? [String: Any] }) ?? [] {
            labels.formUnion(((cam["objects"] as? [String: Any])?["track"] as? [String]) ?? [])
        }
        labels.formUnion(((config["objects"] as? [String: Any])?["track"] as? [String]) ?? [])
        return Array(labels)
    }

    static func audioLabels(_ config: [String: Any]) -> [String] {
        var labels: Set<String> = ["bark", "fire_alarm", "speech", "yell"]
        for cam in (config["cameras"] as? [String: Any])?.values.compactMap({ $0 as? [String: Any] }) ?? [] {
            labels.formUnion(((cam["audio"] as? [String: Any])?["listen"] as? [String]) ?? [])
        }
        return Array(labels)
    }

    /// Names a camera's zones: their friendly names from the config, or the names tidied up.
    static func zoneName(_ config: [String: Any], camera: String?) -> (String) -> String {
        let cam = camera.flatMap { (config["cameras"] as? [String: Any])?[$0] as? [String: Any] }
        let zones = cam?["zones"] as? [String: Any] ?? [:]
        return { FrigateNames.friendly((zones[$0] as? [String: Any])?["friendly_name"] as? String, $0) }
    }

    static func zones(_ config: [String: Any], camera: String?) -> [String] {
        guard let camera else { return [] }
        let cam = (config["cameras"] as? [String: Any])?[camera] as? [String: Any]
        return ((cam?["zones"] as? [String: Any])?.keys).map(Array.init) ?? []
    }

    private static let label: (String) -> String = { FrigateFormat.labelName($0).capitalizedFirst }

    static func snapshots(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "snapshots", camera: camera, title: L("Snapshots"),
                       intro: L("The still pictures Frigate keeps of every tracked object, for Explore and notifications.")) { _ in
            [ConfigGroup(fields: [ConfigField(path: "enabled", title: L("Snapshots"), kind: .toggle)]),
             ConfigGroup(title: L("Keep"), fields: [
                ConfigField(path: "retain.default", title: L("Days"), kind: .number(unit: "d", step: 1, min: 0, max: 365), defaultNumber: 10)]),
             ConfigGroup(title: L("Picture"), fields: [
                ConfigField(path: "bounding_box", title: L("Box around the object"), kind: .toggle),
                ConfigField(path: "crop", title: L("Crop to the object"), kind: .toggle),
                ConfigField(path: "timestamp", title: L("Time on the picture"), kind: .toggle),
                ConfigField(path: "quality", title: L("Quality"), kind: .number(unit: "%", step: 5, min: 10, max: 100), defaultNumber: 70)])]
        }
    }

    static func detect(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "detect", camera: camera, title: L("Object detection")) { _ in
            [ConfigGroup(fields: [ConfigField(path: "enabled", title: L("Object detection"), kind: .toggle)]),
             ConfigGroup(title: L("Speed"), fields: [
                ConfigField(path: "fps", title: L("Frames per second"), kind: .number(unit: "fps", step: 1, min: 1, max: 30),
                            footer: L("5 is usually enough; more takes more of the detector."), restart: camera != nil, defaultNumber: 5)])]
        }
    }

    static func objects(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "objects", camera: camera, title: L("Objects"),
                       intro: L("What Frigate tracks, and per object how sure it must be and how large it must look.")) { config in
            let node: [String: Any]? = camera.map { ((config["cameras"] as? [String: Any])?[$0] as? [String: Any])?["objects"] as? [String: Any] }
                ?? config["objects"] as? [String: Any]
            let tracked = (node?["track"] as? [String]) ?? []
            let options = objectLabels(config)
            var groups = [ConfigGroup(fields: [ConfigField(path: "track", title: L("Track"), kind: .labels(options: options, display: label),
                                                           footer: L("Minimum score: detections below it are ignored. Score to count: the object's median score must reach it before it is tracked. Smallest size: in pixels of the detect resolution."))])]
            // A section per label that can be tracked, shown while it is picked above.
            for l in Set(options + tracked).sorted(by: { label($0) < label($1) }) {
                groups.append(ConfigGroup(title: label(l), fields: [
                    ConfigField(path: "filters.\(l).min_score", title: L("Minimum score"),
                                kind: .number(unit: "score", step: 0.05, min: 0, max: 1), defaultNumber: 0.5),
                    ConfigField(path: "filters.\(l).threshold", title: L("Score to count"),
                                kind: .number(unit: "score", step: 0.05, min: 0, max: 1), defaultNumber: 0.7),
                    ConfigField(path: "filters.\(l).min_area", title: L("Smallest size"),
                                kind: .number(unit: "px", step: 100, min: 0, max: 1_000_000), defaultNumber: 0),
                ], visible: { values in
                    if case .list(let picked) = values["track"] { return picked.contains(l) }
                    return false
                }))
            }
            return groups
        }
    }

    static func motion(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "motion", camera: camera, title: L("Motion detection"),
                       intro: L("Motion decides where Frigate looks for objects and which recordings count as motion.")) { _ in
            [ConfigGroup(fields: [ConfigField(path: "enabled", title: L("Motion detection"), kind: .toggle, defaultBool: true)]),
             ConfigGroup(title: L("Sensitivity"), fields: [
                ConfigField(path: "threshold", title: L("Threshold"), kind: .number(unit: "", step: 5, min: 1, max: 255),
                            footer: L("Higher means a change in the picture has to be larger to count as motion."), defaultNumber: 30),
                ConfigField(path: "contour_area", title: L("Smallest area"), kind: .number(unit: "", step: 5, min: 1, max: 200), defaultNumber: 10),
                ConfigField(path: "improve_contrast", title: L("Improve contrast"), kind: .toggle, defaultBool: true)])]
        }
    }

    static func review(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "review", camera: camera, title: L("Review"),
                       intro: L("Which objects become an alert and which a detection.")) { config in
            let options = objectLabels(config)
            var alerts = [ConfigField(path: "alerts.enabled", title: L("Alerts"), kind: .toggle),
                          ConfigField(path: "alerts.labels", title: L("Alerts for"), kind: .labels(options: options, display: label),
                                      shownWhen: "alerts.enabled")]
            var detections = [ConfigField(path: "detections.enabled", title: L("Detections"), kind: .toggle)]
            let zones = zones(config, camera: camera)
            if !zones.isEmpty {
                alerts.append(ConfigField(path: "alerts.required_zones", title: L("Only in zones"),
                                          kind: .labels(options: zones, display: zoneName(config, camera: camera)),
                                          footer: L("None selected: anywhere in the picture."), shownWhen: "alerts.enabled"))
                detections.append(ConfigField(path: "detections.required_zones", title: L("Only in zones"),
                                              kind: .labels(options: zones, display: zoneName(config, camera: camera)), shownWhen: "detections.enabled"))
            }
            return [ConfigGroup(title: L("Alerts"), fields: alerts), ConfigGroup(title: L("Detections"), fields: detections)]
        }
    }

    static func audio(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "audio", camera: camera, title: L("Audio detection"),
                       intro: L("Frigate listens for sounds such as barking or a smoke alarm (needs audio in the camera's stream).")) { config in
            [ConfigGroup(fields: [ConfigField(path: "enabled", title: L("Audio detection"), kind: .toggle)]),
             ConfigGroup(fields: [
                ConfigField(path: "listen", title: L("Listen for"), kind: .labels(options: audioLabels(config), display: label)),
                ConfigField(path: "min_volume", title: L("Minimum volume"), kind: .number(unit: "", step: 100, min: 100, max: 5000), defaultNumber: 500)])]
        }
    }

    /// How a camera shows in the app and Frigate's dashboard.
    static func cameraUI(serverID: UUID, camera: String) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "ui", camera: camera, title: L("Display"),
                       extra: AnyView(CameraPlaceCard(serverID: serverID, camera: camera))) { _ in
            [ConfigGroup(fields: [
                ConfigField(path: "dashboard", title: L("On the dashboard"), kind: .toggle,
                            footer: L("Off: the camera is left out of Live, in this app and in Frigate."))])]
        }
    }

    static func notifications(serverID: UUID, camera: String?) -> ConfigFormView {
        ConfigFormView(serverID: serverID, section: "notifications", camera: camera, title: L("Notifications"),
                       intro: L("Frigate's own push notifications, to browsers and devices registered in its web interface.")) { _ in
            // The email is global only, as in Frigate's web interface; Frigate sends nothing without it.
            let email = camera == nil ? [ConfigField(path: "email", title: L("Email"), kind: .email(placeholder: L("e.g. example@email.com")),
                                                     footer: L("A valid email is required and will be used to notify you if there are any issues with the push service."))] : []
            return [ConfigGroup(fields: [
                ConfigField(path: "enabled", title: L("Notifications"), kind: .toggle),
                ConfigField(path: "cooldown", title: L("Wait between notifications"), kind: .number(unit: "s", step: 10, min: 0, max: 3600))] + email)]
        }
    }

}

/// Where a camera stands in the server's order ("4th of 6"), opening the screen to drag them; Frigate
/// keeps the order as a number per camera (ui.order), which says little on its own.
struct CameraPlaceCard: View {
    let serverID: UUID
    let camera: String
    @Environment(AppModel.self) private var model
    @State private var reordering = false

    var body: some View {
        let cams = (model.connection(for: serverID)?.config?.cameras.values.map { $0 } ?? [])
            .filter { $0.enabledInConfig != false }
            .sorted { ($0.ui?.order ?? 0, $0.name) < ($1.ui?.order ?? 0, $1.name) }
        let place = cams.firstIndex { $0.name == camera }.map { $0 + 1 }
        VStack(alignment: .leading, spacing: 8) {
            SectionLabel(text: L("Order")).padding(.top, 10)
            Button { reordering = true } label: {
                SettingsRow(icon: "arrow.up.arrow.down", tint: Theme.accent, title: L("Place"),
                            value: place.map { L("\($0) of \(cams.count)") } ?? "")
            }
            .buttonStyle(.plain)
            .card(radius: 12)
            Text("Drag the cameras into the order you want; Live in this app and Frigate's dashboard follow it.")
                .font(.system(size: 12)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
        }
        .sheet(isPresented: $reordering) { CameraOrderView(serverID: serverID).environment(model) }
    }
}
