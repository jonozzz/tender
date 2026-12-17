import SwiftUI

// Triggers, as Frigate's Triggers page edits them (cameras.<camera>.semantic_search.triggers):
// Frigate acts when a tracked object looks like a chosen thumbnail or matches a description. Each
// trigger has search data on the server (the embedding) and an entry in the config; both are
// saved together. They need semantic search and apply at once.

/// A trigger being made or changed.
struct TriggerDraft: Identifiable, Equatable {
    /// The key in the config; for a new one made from the title on saving.
    var name = ""
    var title = ""
    var enabled = true
    /// "description" or "thumbnail".
    var type = "description"
    /// The text of a description trigger, the tracked object's id of a thumbnail trigger.
    var data = ""
    var threshold = 0.5
    /// "notification", "sub_label", "attribute".
    var actions: [String] = []
    var isNew = true
    var id: String { isNew ? "new" : name }

    /// Frigate's own rule for the key: the name in lower case with underscores, or else a fixed
    /// hash of it ("trigger_1a2b3c4d"), as its NameAndIdFields does.
    static func key(for title: String) -> String {
        let normalized = title.replacingOccurrences(of: "\\s+", with: "_", options: .regularExpression).lowercased()
        if isValidKey(normalized) { return normalized }
        var hash: UInt32 = 0x811c9dc5
        for byte in title.utf8 { hash ^= UInt32(byte); hash = hash &* 0x01000193 }
        var hex = String(hash, radix: 16)
        hex = String(repeating: "0", count: 8 - hex.count) + hex
        if hex.first?.isNumber == true { hex = "a" + hex.dropFirst() }
        return "trigger_\(hex)"
    }

    static func isValidKey(_ key: String) -> Bool {
        key.range(of: "^[a-zA-Z0-9_-]+$", options: .regularExpression) != nil
            && key.range(of: "^[0-9]+$", options: .regularExpression) == nil
    }

    static func actionTitle(_ action: String) -> String {
        switch action {
        case "notification": return L("Send a notification")
        case "sub_label": return L("Add a sub label")
        case "attribute": return L("Add an attribute")
        default: return FrigateFormat.prettyName(action)
        }
    }
}

/// Under semantic search: each camera's triggers. Admin only, while semantic search is on.
struct TriggersCard: View {
    let serverID: UUID
    @Environment(AppModel.self) private var model
    @State private var counts: [String: Int] = [:]

    private var conn: ServerConnection? { model.connection(for: serverID) }

    var body: some View {
        if conn?.config?.semanticSearch == true, conn?.isAdmin == true, let cameras = conn?.config?.orderedCameras, !cameras.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                SectionLabel(text: L("Triggers")).padding(.top, 10)
                VStack(spacing: 0) {
                    ForEach(Array(cameras.enumerated()), id: \.element.name) { i, cam in
                        if i > 0 { Divider().overlay(Theme.cardBorder) }
                        NavigationLink { TriggersView(serverID: serverID, camera: cam.name) } label: {
                            SettingsRow(icon: "bolt", tint: Theme.accent, title: cam.displayName,
                                        value: counts[cam.name].map { $0 > 0 ? "\($0)" : "" } ?? "")
                        }
                        .buttonStyle(.plain)
                    }
                }
                .card(radius: 12)
                Text("Frigate acts when a tracked object looks like a chosen thumbnail or matches a description.")
                    .font(.system(size: 12)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
            }
            .onAppear { Task { await load() } }
        }
    }

    private func load() async {
        guard let cams = (try? await conn?.client?.rawConfig())?["cameras"] as? [String: Any] else { return }
        counts = cams.compactMapValues { cam in
            (((cam as? [String: Any])?["semantic_search"] as? [String: Any])?["triggers"] as? [String: Any])?.count ?? 0
        }
    }
}

/// One camera's triggers: when each last fired, add, change, delete.
struct TriggersView: View {
    let serverID: UUID
    let camera: String
    @Environment(AppModel.self) private var model
    @State private var triggers: [TriggerDraft] = []
    @State private var status: [String: (date: Date?, eventID: String?)] = [:]
    @State private var loaded = false
    @State private var failed = false
    @State private var editing: TriggerDraft?

    private var conn: ServerConnection? { model.connection(for: serverID) }
    private var searchOn: Bool { conn?.config?.semanticSearch == true }
    private var cameraTitle: String { conn?.config?.cameras[camera]?.displayName ?? FrigateFormat.prettyName(camera) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    ScreenTitle(text: L("Triggers"), showsBack: true)
                    Spacer()
                    if loaded && !failed && searchOn {
                        Button { editing = TriggerDraft() } label: { HeaderIconLabel(systemName: "plus") }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Add trigger")
                    }
                }
                .padding(.top, 8)
                Text(L("Frigate acts when a tracked object on \(cameraTitle) looks like a chosen thumbnail or matches a description."))
                    .font(.system(size: 13)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
                if !searchOn {
                    Label("Semantic search must be on to use triggers.", systemImage: "exclamationmark.triangle.fill")
                        .font(.system(size: 14)).foregroundStyle(Theme.warning)
                        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
                        .card(radius: 12)
                } else if !loaded {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 120)
                } else if failed {
                    VStack(spacing: 10) {
                        Text("Could not load the settings.").font(.system(size: 14)).foregroundStyle(Theme.textSecondary)
                        Button("Try again") { loaded = false; Task { await load() } }
                            .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.accent)
                    }
                    .frame(maxWidth: .infinity, minHeight: 120)
                } else if triggers.isEmpty {
                    Text("No triggers for this camera yet.")
                        .font(.system(size: 14)).foregroundStyle(Theme.textSecondary)
                        .frame(maxWidth: .infinity, minHeight: 80)
                } else {
                    VStack(spacing: 0) {
                        ForEach(Array(triggers.enumerated()), id: \.element.id) { i, t in
                            if i > 0 { Divider().overlay(Theme.cardBorder) }
                            Button { editing = t } label: { row(t) }
                                .buttonStyle(.plain)
                        }
                    }
                    .card(radius: 12)
                }
            }
            .padding(.horizontal, 16).readableWidth().padding(.bottom, 24)
        }
        .refreshable { await Task { await load() }.value }
        .screenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .task { await load() }
        .sheet(item: $editing) { draft in
            TriggerEditorView(serverID: serverID, camera: camera, draft: draft) { Task { await load() } }
                .environment(model)
                .largeSheetOnWideScreens()
        }
    }

    private func row(_ t: TriggerDraft) -> some View {
        HStack(spacing: 12) {
            Group {
                if t.type == "thumbnail", let client = conn?.client {
                    RemoteImage(url: client.url("api/events/\(t.data)/thumbnail.webp"), session: client.session)
                } else {
                    Image(systemName: "text.quote").font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.accent)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(Theme.control)
                }
            }
            .frame(width: 40, height: 40)
            .clipShape(RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 2) {
                Text(t.title.isEmpty ? t.name : t.title).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                Text(subtitle(t)).font(.system(size: 12)).foregroundStyle(Theme.textSecondary).lineLimit(2)
            }
            .opacity(t.enabled ? 1 : 0.5)
            Spacer(minLength: 8)
            if !t.enabled {
                Text("Off").font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
            }
            Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.textTertiary)
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
        .contentShape(Rectangle())
    }

    /// "Description · Last triggered Today 14:02".
    private func subtitle(_ t: TriggerDraft) -> String {
        let type = t.type == "thumbnail" ? L("Thumbnail") : L("Description")
        let when = status[t.name]?.date.map { "\(FrigateFormat.dayTitle($0)) \(FrigateFormat.time($0))" } ?? L("Never")
        return "\(type) · \(L("Last triggered: \(when)"))"
    }

    private func load() async {
        guard let client = conn?.client else { failed = true; loaded = true; return }
        do {
            let cfg = try await client.rawConfig()
            let cam = (cfg["cameras"] as? [String: Any])?[camera] as? [String: Any]
            let raw = ((cam?["semantic_search"] as? [String: Any])?["triggers"] as? [String: Any]) ?? [:]
            triggers = raw.compactMap { name, value in
                guard let t = value as? [String: Any] else { return nil }
                return TriggerDraft(name: name, title: t["friendly_name"] as? String ?? "", enabled: t["enabled"] as? Bool ?? true,
                                    type: t["type"] as? String ?? "description", data: t["data"] as? String ?? "",
                                    threshold: (t["threshold"] as? NSNumber)?.doubleValue ?? 0.8,
                                    actions: t["actions"] as? [String] ?? [], isNew: false)
            }
            .sorted { ($0.title.isEmpty ? $0.name : $0.title).localizedStandardCompare($1.title.isEmpty ? $1.name : $1.title) == .orderedAscending }
            failed = false
            status = triggers.isEmpty ? [:] : await client.triggerStatus(camera: camera)
        } catch {
            failed = triggers.isEmpty
        }
        loaded = true
    }
}

/// Making or changing a trigger, in a sheet: name, type, what it compares with, how alike, and
/// what Frigate then does.
struct TriggerEditorView: View {
    let serverID: UUID
    let camera: String
    @State var draft: TriggerDraft
    let onDone: () -> Void

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var original: TriggerDraft?
    /// Other triggers' keys and names on this camera: a new one may not take them.
    @State private var takenKeys: Set<String> = []
    @State private var takenTitles: Set<String> = []
    /// Notifications are set up for the camera: only then can a trigger send one.
    @State private var notifies = false
    @State private var objects: [FrigateEvent]?
    @State private var search = ""
    @State private var saving = false
    @State private var deleting = false
    @State private var confirmDelete = false
    @State private var errorMessage: String?
    @FocusState private var focused: Field?

    enum Field { case name, text, search }

    private var conn: ServerConnection? { model.connection(for: serverID) }
    private var trimmedTitle: String { draft.title.trimmingCharacters(in: .whitespaces) }
    private var key: String { draft.isNew ? TriggerDraft.key(for: trimmedTitle) : draft.name }
    private var nameProblem: String? {
        guard !trimmedTitle.isEmpty else { return nil }
        if trimmedTitle.count < 2 { return L("At least 2 characters.") }
        if takenTitles.contains(trimmedTitle) || (draft.isNew && takenKeys.contains(key)) { return L("A trigger with this name already exists for this camera.") }
        return nil
    }
    private var actions: [String] { (notifies ? ["notification"] : []) + ["sub_label", "attribute"] }
    private var canSave: Bool {
        !saving && trimmedTitle.count >= 2 && nameProblem == nil
            && !draft.data.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && (draft.isNew || draft != original)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button { closePresented(dismiss) } label: { HeaderTextLabel(title: "Cancel") }
                        .buttonStyle(.plain)
                    Spacer()
                    Text(draft.isNew ? L("New trigger") : L("Trigger")).font(.system(size: 16, weight: .semibold)).lineLimit(1)
                    Spacer()
                    Button { Task { await save() } } label: {
                        HeaderTextLabel(title: "Save", loading: saving && !deleting, prominent: true)
                    }
                    .buttonStyle(.plain)
                    .disabled(!canSave)
                    .opacity(canSave || saving ? 1 : 0.4)
                }
                .padding(.top, 12)

                VStack(spacing: 0) {
                    HStack {
                        Text("Name").font(.system(size: 15)).foregroundStyle(focused == .name ? Theme.accent : Theme.text)
                        TextField(focused == .name ? "" : L("e.g. Delivery van"), text: $draft.title)
                            .multilineTextAlignment(formFieldAlignment)
                            .font(.system(size: 15))
                            .focused($focused, equals: .name)
                            .focusEffectDisabled()
                    }
                    .padding(.horizontal, 14).padding(.vertical, 11)
                    .contentShape(Rectangle()).onTapGesture { focused = .name }
                    .modifier(FocusRow(on: focused == .name))
                    Divider().overlay(Theme.cardBorder)
                    ToggleRow(title: L("Enabled"), isOn: draft.enabled) { draft.enabled = $0 }
                        .padding(.horizontal, 14).padding(.vertical, 2)
                }
                .card(radius: 12)
                if let nameProblem {
                    Text(nameProblem).font(.system(size: 12)).foregroundStyle(Theme.destructive).padding(.horizontal, 4)
                } else if draft.isNew, !trimmedTitle.isEmpty {
                    Text(L("Saved as \(key) in the config."))
                        .font(.system(size: 12)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
                }

                SectionLabel(text: L("Content")).padding(.top, 6)
                VStack(spacing: 0) {
                    PickerRow(title: L("Type"), options: ["description", "thumbnail"], selection: draft.type,
                              label: { $0 == "thumbnail" ? L("Thumbnail") : L("Description") }) { new in
                        guard new != draft.type else { return }
                        draft.type = new
                        draft.data = new == original?.type ? original?.data ?? "" : ""
                    }
                    .padding(.horizontal, 14)
                    Divider().overlay(Theme.cardBorder)
                    if draft.type == "description" {
                        TextField(L("e.g. a white van in the driveway"), text: $draft.data, axis: .vertical)
                            .lineLimit(2...6)
                            .font(.system(size: 15))
                            .focused($focused, equals: .text)
                            .focusEffectDisabled()
                            .padding(.horizontal, 14).padding(.vertical, 12)
                            .modifier(FocusRow(on: focused == .text))
                    } else {
                        thumbnailPicker
                    }
                }
                .card(radius: 12)
                Text(draft.type == "thumbnail"
                     ? L("Frigate fires when a tracked object looks like this one. Shown are the latest 100 objects of this camera; for an older one, use Add trigger on the object in Explore.")
                     : L("Frigate fires when the description of a tracked object is like this text."))
                    .font(.system(size: 12)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)

                SectionLabel(text: L("When it fires")).padding(.top, 6)
                VStack(spacing: 0) {
                    HStack {
                        Text("Threshold").font(.system(size: 15))
                        Spacer(minLength: 8)
                        NumberStepper(value: draft.threshold, unit: "", step: 0.05, min: 0.05, max: 1) { draft.threshold = ($0 * 100).rounded() / 100 }
                    }
                    .padding(.horizontal, 14).padding(.vertical, 8)
                    ForEach(actions, id: \.self) { action in
                        Divider().overlay(Theme.cardBorder)
                        ToggleRow(title: TriggerDraft.actionTitle(action), isOn: draft.actions.contains(action)) { on in
                            draft.actions = on ? draft.actions + [action] : draft.actions.filter { $0 != action }
                        }
                        .padding(.horizontal, 14).padding(.vertical, 2)
                    }
                }
                .card(radius: 12)
                Text("A higher threshold needs a closer match. Frigate always sends an MQTT message; a sub label adds the trigger's name to the object's label, an attribute stores it with the object for searching.")
                    .font(.system(size: 12)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)

                if !draft.isNew {
                    Button(role: .destructive) { confirmDelete = true } label: {
                        HStack(spacing: 8) {
                            if deleting { ProgressView().controlSize(.small) }
                            Text("Delete trigger")
                        }
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(Theme.destructive)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .card(radius: 12)
                    }
                    .buttonStyle(.plain)
                    .disabled(saving)
                    .padding(.top, 8)
                }
            }
            .padding(.horizontal, 16).readableWidth().padding(.bottom, 24)
        }
        .screenBackground()
        .interactiveDismissDisabled(saving)
        .task {
            if original == nil { original = draft }
            await loadConfig()
            if objects == nil {
                objects = (try? await conn?.client?.searchEvents(cameras: [camera], limit: 100)) ?? []
            }
        }
        .alert(L("Delete \(trimmedTitle.isEmpty ? draft.name : trimmedTitle)?"), isPresented: $confirmDelete) {
            Button("Cancel", role: .cancel) {}
            Button("Delete", role: .destructive) { Task { await delete() } }
        } message: { Text("It is removed from Frigate's config.") }
        .alert("Not saved", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(errorMessage ?? "") }
    }

    /// The chosen object, and the latest ones of this camera to choose from.
    @ViewBuilder
    private var thumbnailPicker: some View {
        VStack(alignment: .leading, spacing: 10) {
            if !draft.data.isEmpty, let client = conn?.client {
                HStack(spacing: 12) {
                    RemoteImage(url: client.url("api/events/\(draft.data)/thumbnail.webp"), session: client.session)
                        .frame(width: 64, height: 64)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                    VStack(alignment: .leading, spacing: 2) {
                        if let e = objects?.first(where: { $0.id == draft.data }) {
                            Text(objectTitle(e)).font(.system(size: 15, weight: .semibold))
                            Text("\(FrigateFormat.dayTitle(Date(timeIntervalSince1970: e.startTime))) \(FrigateFormat.time(Date(timeIntervalSince1970: e.startTime)))")
                                .font(.system(size: 12)).foregroundStyle(Theme.textSecondary)
                        } else {
                            Text("Chosen object").font(.system(size: 15, weight: .semibold))
                        }
                    }
                    Spacer()
                }
            }
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass").font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
                TextField(L("Search by object or sub label"), text: $search)
                    .font(.system(size: 14))
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .focused($focused, equals: .search)
                    .focusEffectDisabled()
            }
            .padding(.horizontal, 10).frame(height: 34)
            .background(Theme.control, in: RoundedRectangle(cornerRadius: 8))
            if let objects {
                let list = filtered(objects)
                if list.isEmpty {
                    Text(objects.isEmpty ? L("No tracked objects for this camera yet.") : L("Nothing found."))
                        .font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
                        .frame(maxWidth: .infinity, minHeight: 60)
                } else if let client = conn?.client {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 64), spacing: 6)], spacing: 6) {
                        ForEach(list) { e in
                            Button { draft.data = e.id } label: {
                                RemoteImage(url: client.thumbnailURL(for: e), session: client.session)
                                    .aspectRatio(1, contentMode: .fill)
                                    .clipShape(RoundedRectangle(cornerRadius: 8))
                                    .overlay(RoundedRectangle(cornerRadius: 8).stroke(Theme.accent, lineWidth: e.id == draft.data ? 3 : 0))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(objectTitle(e))
                        }
                    }
                }
            } else {
                ProgressView().frame(maxWidth: .infinity, minHeight: 60)
            }
        }
        .padding(14)
    }

    private func objectTitle(_ e: FrigateEvent) -> String {
        let label = FrigateFormat.labelName(e.label).capitalizedFirst
        return e.subLabel.map { "\(label) · \($0.name)" } ?? label
    }

    private func filtered(_ list: [FrigateEvent]) -> [FrigateEvent] {
        let q = search.trimmingCharacters(in: .whitespaces).lowercased()
        guard !q.isEmpty else { return list }
        return list.filter {
            $0.label.lowercased().contains(q) || FrigateFormat.labelName($0.label).lowercased().contains(q)
                || ($0.subLabel?.name.lowercased().contains(q) ?? false)
        }
    }

    private func loadConfig() async {
        guard let cfg = try? await conn?.client?.rawConfig(),
              let cam = (cfg["cameras"] as? [String: Any])?[camera] as? [String: Any] else { return }
        let raw = ((cam["semantic_search"] as? [String: Any])?["triggers"] as? [String: Any]) ?? [:]
        let others = raw.filter { $0.key != draft.name || draft.isNew }
        takenKeys = Set(others.keys)
        takenTitles = Set(others.values.compactMap { ($0 as? [String: Any])?["friendly_name"] as? String })
        notifies = (cam["notifications"] as? [String: Any])?["enabled_in_config"] as? Bool ?? false
    }

    private func save() async {
        guard let client = conn?.client else { return }
        let name = key
        let data = draft.data.trimmingCharacters(in: .whitespacesAndNewlines)
        saving = true
        defer { saving = false }
        do {
            // The search data first: a trigger in the config without it never fires.
            if draft.isNew || draft.type != original?.type || data != original?.data || draft.threshold != original?.threshold {
                try await client.saveTriggerEmbedding(camera: camera, name: name, type: draft.type, data: data,
                                                      threshold: draft.threshold, isNew: draft.isNew)
            }
            let value: [String: Any] = ["enabled": draft.enabled, "type": draft.type, "data": data, "threshold": draft.threshold,
                                        "actions": draft.actions.filter { actions.contains($0) }, "friendly_name": trimmedTitle]
            try await client.setConfig(["cameras": [camera: ["semantic_search": ["triggers": [name: value]]]]],
                                       requiresRestart: false, updateTopic: "config/cameras/\(camera)/semantic_search")
            await conn?.refresh(reloadConfig: true)
            onDone()
            closePresented(dismiss)
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func delete() async {
        guard let client = conn?.client else { return }
        saving = true
        deleting = true
        defer { saving = false; deleting = false }
        do {
            do {
                try await client.deleteTriggerEmbedding(camera: camera, name: draft.name)
            } catch FrigateError.http(_, let message) where message?.contains("not found") == true {
                // Only in the config (written by hand): nothing to remove on the server.
            }
            try await client.setConfig(["cameras": [camera: ["semantic_search": ["triggers": [draft.name: ""]]]]],
                                       requiresRestart: false, updateTopic: "config/cameras/\(camera)/semantic_search")
            await conn?.refresh(reloadConfig: true)
            onDone()
            closePresented(dismiss)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}
