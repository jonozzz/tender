import SwiftUI

// Frigate 0.18's Generative AI settings, as its web interface has them: the providers, each with a
// key, a model and the roles it fills (one provider per role), and what they are used for: object
// descriptions and review summaries.

enum GenAI {
    static let providers = ["openai", "azure_openai", "gemini", "ollama", "llamacpp"]
    static let roles = ["embeddings", "descriptions", "chat", "transcribe"]
    /// What /api/config shows in place of a saved API key.
    static let savedKey = "__FRIGATE_SAVED_CREDENTIAL__"

    static func providerName(_ p: String) -> String {
        switch p {
        case "openai": return "OpenAI"
        case "azure_openai": return "Azure OpenAI"
        case "gemini": return "Gemini"
        case "ollama": return "Ollama"
        case "llamacpp": return "llama.cpp"
        default: return p
        }
    }

    static func roleName(_ r: String) -> String {
        switch r {
        case "embeddings": return L("Embedding")
        case "descriptions": return L("Descriptions")
        case "chat": return L("Chat")
        case "transcribe": return L("Transcription")
        default: return r
        }
    }

    /// An example address per provider, for the base URL field.
    static func urlExample(_ p: String) -> String {
        switch p {
        case "ollama": return "http://ollama:11434"
        case "llamacpp": return "http://llama:8080"
        case "azure_openai": return "https://….openai.azure.com"
        case "gemini": return ""
        default: return "https://api.openai.com/v1"
        }
    }

    /// The providers in a config, by name.
    static func providers(in config: [String: Any]) -> [(name: String, node: [String: Any])] {
        ((config["genai"] as? [String: Any]) ?? [:])
            .compactMap { name, node in (node as? [String: Any]).map { (name, $0) } }
            .sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
    }

    /// Options as "key: value" lines; values other than text as JSON.
    static func optionsText(_ options: Any?) -> String {
        guard let dict = options as? [String: Any] else { return "" }
        return dict.keys.sorted().map { "\($0): \(text(dict[$0] as Any))" }.joined(separator: "\n")
    }

    /// "key: value" lines as options; nil when a line is not of that form.
    static func parseOptions(_ text: String) -> [String: Any]? {
        var out: [String: Any] = [:]
        for raw in text.split(whereSeparator: \.isNewline) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty { continue }
            guard let colon = line.firstIndex(of: ":") else { return nil }
            let key = line[..<colon].trimmingCharacters(in: .whitespaces)
            let value = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
            guard !key.isEmpty else { return nil }
            out[key] = (try? JSONSerialization.jsonObject(with: Data(value.utf8), options: .fragmentsAllowed)) ?? value
        }
        return out
    }

    static func text(_ value: Any) -> String {
        if let s = value as? String { return s }
        guard let data = try? JSONSerialization.data(withJSONObject: value, options: [.fragmentsAllowed, .sortedKeys, .withoutEscapingSlashes])
        else { return "\(value)" }
        return String(decoding: data, as: UTF8.self)
    }
}

/// Providers, object descriptions and review summaries on one screen.
struct GenAISettingsView: View {
    let serverID: UUID

    private static let label: (String) -> String = { FrigateFormat.labelName($0).capitalizedFirst }

    var body: some View {
        ConfigFormView(serverID: serverID, section: "", camera: nil, title: L("Generative AI"),
                       intro: L("A language model that describes what the cameras saw and answers questions in Chat."),
                       header: AnyView(GenAIProvidersCard(serverID: serverID))) { config in
            let genai = (config["objects"] as? [String: Any])?["genai"] as? [String: Any]
            let objectPrompts = (genai?["object_prompts"] as? [String: Any]) ?? [:]
            var prompts = [ConfigField(path: "objects.genai.prompt", title: L("Prompt"),
                                       kind: .prompt(placeholder: L("Frigate's own prompt")), restart: true)]
            // Frigate uses a label's own prompt in place of the one above.
            for l in objectPrompts.keys.sorted() {
                prompts.append(ConfigField(path: "objects.genai.object_prompts.\(l)", title: L("Prompt for \(Self.label(l))"),
                                           kind: .prompt(placeholder: L("The prompt above")), restart: true))
            }
            return [
                ConfigGroup(title: L("Object descriptions"), fields: [
                    ConfigField(path: "objects.genai.enabled", title: L("Describe objects"), kind: .toggle, restart: true),
                    ConfigField(path: "objects.genai.objects", title: L("Objects"),
                                kind: .labels(options: ServerSections.objectLabels(config), display: Self.label),
                                footer: L("None selected: every object."), restart: true, shownWhen: "objects.genai.enabled"),
                ]),
                ConfigGroup(fields: prompts, visible: { $0["objects.genai.enabled"] == .bool(true) }),
                ConfigGroup(title: L("Review summaries"), fields: [
                    ConfigField(path: "review.genai.enabled", title: L("Summarize reviews"), kind: .toggle, restart: true),
                    ConfigField(path: "review.genai.alerts", title: L("Alerts"), kind: .toggle, restart: true,
                                shownWhen: "review.genai.enabled"),
                    ConfigField(path: "review.genai.detections", title: L("Detections"), kind: .toggle,
                                footer: L("Both use the provider with the Descriptions role."), restart: true, shownWhen: "review.genai.enabled"),
                ]),
            ]
        }
    }
}

/// The providers, each opening its own screen, and a row to add one.
struct GenAIProvidersCard: View {
    let serverID: UUID
    @Environment(AppModel.self) private var model
    @State private var providers: [GenAIProviderSummary]?
    @State private var failed = false

    private var conn: ServerConnection? { model.connection(for: serverID) }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            SectionLabel(text: L("Providers")).padding(.top, 10)
            VStack(spacing: 0) {
                if let providers {
                    ForEach(providers) { p in
                        NavigationLink { GenAIProviderView(serverID: serverID, existing: p.name) } label: { row(p) }
                            .buttonStyle(.plain)
                        Divider().overlay(Theme.cardBorder)
                    }
                    if conn?.isAdmin ?? false {
                        NavigationLink { GenAIProviderView(serverID: serverID, existing: nil) } label: {
                            Label(L("Add provider"), systemImage: "plus")
                                .font(.system(size: 15)).foregroundStyle(Theme.accent)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.horizontal, 14).padding(.vertical, 12)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    } else if providers.isEmpty {
                        Text("No provider set up.").font(.system(size: 15)).foregroundStyle(Theme.textSecondary)
                            .frame(maxWidth: .infinity, alignment: .leading).padding(14)
                    }
                } else if failed {
                    HStack {
                        Text("Could not load the settings.").font(.system(size: 14)).foregroundStyle(Theme.textSecondary)
                        Spacer()
                        Button(L("Try again")) { Task { await load() } }.font(.system(size: 14, weight: .semibold))
                    }
                    .padding(14)
                } else {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 60)
                }
            }
            .card(radius: 12)
        }
        // Again on coming back from a provider's screen, which may have changed or removed it.
        .onAppear { Task { await load() } }
    }

    private func row(_ p: GenAIProviderSummary) -> some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(p.name).font(.system(size: 15)).foregroundStyle(Theme.text).lineLimit(1)
                Text([GenAI.providerName(p.provider), p.model].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(.system(size: 12)).foregroundStyle(Theme.textSecondary).lineLimit(1)
            }
            Spacer(minLength: 8)
            Text(p.roles.map(GenAI.roleName).joined(separator: ", "))
                .font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
                .multilineTextAlignment(.trailing).lineLimit(2)
            Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.textTertiary)
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
        .contentShape(Rectangle())
    }

    private func load() async {
        guard let client = conn?.client else { return }
        guard let config = try? await client.rawConfig() else {
            if providers == nil { failed = true }
            return
        }
        failed = false
        providers = GenAI.providers(in: config).map {
            GenAIProviderSummary(name: $0.name, provider: $0.node["provider"] as? String ?? "",
                                 model: $0.node["model"] as? String ?? "", roles: GenAI.roles.filter(($0.node["roles"] as? [String] ?? []).contains))
        }
    }
}

struct GenAIProviderSummary: Identifiable, Equatable {
    var name: String
    var provider: String
    var model: String
    var roles: [String]
    var id: String { name }
}

/// One provider: which service, its key and address, the model, its roles and extra options.
struct GenAIProviderView: View {
    let serverID: UUID
    /// The provider's name in the config; nil to add one.
    let existing: String?

    struct Draft: Equatable {
        var name = ""
        var provider = "openai"
        var apiKey = ""
        var baseURL = ""
        var model = ""
        var roles: [String] = []
        var providerOptions = ""
        var runtimeOptions = ""
    }
    enum Field: Hashable { case name, key, url, model, providerOptions, runtimeOptions }

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var loaded = false
    @State private var original = Draft()
    @State private var draft = Draft()
    /// Roles another provider fills, with its name.
    @State private var takenRoles: [String: String] = [:]
    @State private var otherNames: Set<String> = []
    @State private var hasSavedKey = false
    @State private var models: [String] = []
    @State private var probing = false
    @State private var probeMessage: String?
    @State private var saving = false
    @State private var deleting = false
    @State private var confirmDelete = false
    @State private var errorMessage: String?
    @FocusState private var focus: Field?

    private var conn: ServerConnection? { model.connection(for: serverID) }
    private var isAdmin: Bool { conn?.isAdmin ?? false }
    private var isNew: Bool { existing == nil }
    private var name: String { existing ?? draft.name.trimmingCharacters(in: .whitespaces) }

    /// The fields that differ from what is saved.
    private var changes: Int {
        let o = original, d = draft
        return [o.name != d.name, o.provider != d.provider, !d.apiKey.isEmpty, o.baseURL != d.baseURL, o.model != d.model,
                Set(o.roles) != Set(d.roles), o.providerOptions != d.providerOptions, o.runtimeOptions != d.runtimeOptions]
            .filter { $0 }.count
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    ScreenTitle(text: existing ?? L("New provider"), showsBack: true).padding(.top, 8)
                    if loaded { form } else { ProgressView().frame(maxWidth: .infinity, minHeight: 120) }
                }
                .padding(.horizontal, 16).readableWidth()
                .padding(.bottom, changes == 0 ? 24 : 150)
            }
            if changes > 0 {
                SaveBar(count: changes, saving: saving, undo: { draft = original; probeMessage = nil },
                        save: { _ in Task { await save() } })
                    .padding(.horizontal, 12).readableWidth().padding(.bottom, 12)
            }
        }
        .animation(.easeOut(duration: 0.2), value: changes == 0)
        .screenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .task { await load() }
        .alert("Not saved", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(errorMessage ?? "") }
        .alert(L("Delete \(existing ?? "")?"), isPresented: $confirmDelete) {
            Button("Cancel", role: .cancel) {}
            Button("Delete", role: .destructive) { Task { await delete() } }
        } message: {
            Text("What uses its roles stops working until another provider takes them.")
        }
    }

    @ViewBuilder private var form: some View {
        VStack(spacing: 0) {
            if isNew {
                textRow(L("Name"), text: $draft.name, prompt: "claude", id: .name)
                divider
            }
            Menu {
                ForEach(GenAI.providers, id: \.self) { p in
                    MenuCheck(GenAI.providerName(p), isOn: draft.provider == p) { draft.provider = p }
                }
            } label: {
                HStack {
                    Text("Provider").font(.system(size: 15)).foregroundStyle(draft.provider != original.provider ? Theme.accent : Theme.text)
                    Spacer()
                    Text(GenAI.providerName(draft.provider)).font(.system(size: 15)).foregroundStyle(Theme.textSecondary)
                    Image(systemName: "chevron.up.chevron.down").font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.textTertiary)
                }
                .padding(.horizontal, 14).padding(.vertical, 12)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!isAdmin)
            divider
            HStack {
                Text("API key").font(.system(size: 15)).foregroundStyle(focus == .key ? Theme.accent : Theme.text).formLabel()
                RevealableField(text: $draft.apiKey, prompt: Text(hasSavedKey ? L("Saved") : ""))
                    .multilineTextAlignment(formFieldAlignment).font(.system(size: 15))
                    .focused($focus, equals: .key)
                    .focusEffectDisabled()
                    .disabled(!isAdmin)
            }
            .padding(.horizontal, 14).padding(.vertical, 8)
            .modifier(FocusRow(on: focus == .key))
            divider
            textRow(L("Base URL"), text: $draft.baseURL, prompt: GenAI.urlExample(draft.provider), keyboard: .URL, id: .url)
            divider
            HStack {
                Text("Model").font(.system(size: 15)).foregroundStyle(focus == .model ? Theme.accent : Theme.text).formLabel()
                TextField(focus == .model ? "" : "gpt-4o", text: $draft.model).multilineTextAlignment(formFieldAlignment).font(.system(size: 15))
                    .autocorrectionDisabled().textInputAutocapitalization(.never)
                    .focused($focus, equals: .model)
                    .focusEffectDisabled()
                    .disabled(!isAdmin)
                Button { Task { await probe() } } label: {
                    Group {
                        if probing { ProgressView().controlSize(.small) } else { Image(systemName: "arrow.clockwise") }
                    }
                    .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.accent)
                    .frame(width: 30, height: 30).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(probing || !isAdmin)
                .accessibilityLabel(L("Get the models"))
            }
            .padding(.horizontal, 14).padding(.vertical, 6)
            .modifier(FocusRow(on: focus == .model))
        }
        .card(radius: 12)
        note(probeMessage ?? L("↻ asks the provider which models it has. You can always type a name."), warning: probeMessage != nil)

        if !models.isEmpty {
            SectionLabel(text: L("Models")).padding(.top, 10)
            VStack(spacing: 0) {
                ForEach(Array(models.enumerated()), id: \.element) { i, m in
                    if i > 0 { divider }
                    Button { draft.model = m } label: {
                        HStack {
                            Text(m).font(.system(size: 15)).foregroundStyle(Theme.text).lineLimit(1)
                            Spacer()
                            if draft.model == m { Image(systemName: "checkmark").font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.accent) }
                        }
                        .padding(.horizontal, 14).padding(.vertical, 11)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .disabled(!isAdmin)
                }
            }
            .card(radius: 12)
        }

        SectionLabel(text: L("Roles")).padding(.top, 10)
        FlowLayout(spacing: 6) {
            ForEach(GenAI.roles, id: \.self) { role in
                let on = draft.roles.contains(role)
                let taken = takenRoles[role]
                Button {
                    draft.roles = on ? draft.roles.filter { $0 != role } : GenAI.roles.filter { draft.roles.contains($0) || $0 == role }
                } label: {
                    Text(GenAI.roleName(role))
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(on ? Theme.onColor : Theme.text)
                        .padding(.horizontal, 10).padding(.vertical, 5)
                        .background(on ? Theme.accent : Theme.control, in: Capsule())
                        .overlay(Capsule().stroke(on ? .clear : Theme.controlBorder, lineWidth: 1))
                        .opacity(taken != nil && !on ? 0.45 : 1)
                }
                .buttonStyle(.plain)
                .disabled(!isAdmin || (taken != nil && !on))
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 14).padding(.vertical, 12)
        .card(radius: 12)
        note(rolesNote, warning: false)

        SectionLabel(text: L("Advanced")).padding(.top, 10)
        VStack(spacing: 0) {
            optionsRow(L("Provider options"), text: $draft.providerOptions, prompt: "context_size: 200000", id: .providerOptions)
            divider
            optionsRow(L("Runtime options"), text: $draft.runtimeOptions, prompt: "temperature: 0.2", id: .runtimeOptions)
        }
        .card(radius: 12)
        note(L("One option per line, as key: value. Provider options go to the provider's client, runtime options with every request."), warning: false)

        if !isNew && isAdmin {
            Button { confirmDelete = true } label: {
                Group {
                    if deleting { ProgressView() } else { Text("Delete provider").font(.system(size: 15, weight: .semibold)) }
                }
                .foregroundStyle(Theme.destructive)
                .frame(maxWidth: .infinity, minHeight: 46)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(deleting || saving)
            .card(radius: 12)
            .padding(.top, 16)
        }
    }

    private var rolesNote: String {
        let taken = GenAI.roles.compactMap { r in takenRoles[r].map { L("\(GenAI.roleName(r)) is with \($0)") } }
        let base = L("Descriptions writes object descriptions and review summaries, Chat answers in Chat. Each role belongs to one provider.")
        return taken.isEmpty ? base : base + " " + taken.joined(separator: ", ") + "."
    }

    private var divider: some View { Divider().overlay(Theme.cardBorder) }

    private func note(_ text: String, warning: Bool) -> some View {
        Text(text).font(.system(size: 12)).foregroundStyle(warning ? Theme.warning : Theme.textSecondary).padding(.horizontal, 4)
    }

    private func textRow(_ title: String, text: Binding<String>, prompt: String, keyboard: UIKeyboardType = .default, id: Field) -> some View {
        HStack {
            Text(title).font(.system(size: 15)).foregroundStyle(focus == id ? Theme.accent : Theme.text).formLabel()
            TextField(focus == id ? "" : prompt, text: text).multilineTextAlignment(formFieldAlignment).font(.system(size: 15))
                .autocorrectionDisabled().textInputAutocapitalization(.never).keyboardType(keyboard)
                .focused($focus, equals: id)
                .focusEffectDisabled()
                .disabled(!isAdmin)
        }
        .padding(.horizontal, 14).padding(.vertical, 11)
        .contentShape(Rectangle())
        .onTapGesture { focus = id }
        .modifier(FocusRow(on: focus == id))
    }

    private func optionsRow(_ title: String, text: Binding<String>, prompt: String, id: Field) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.system(size: 15)).foregroundStyle(focus == id ? Theme.accent : Theme.text)
            TextField(prompt, text: text, axis: .vertical)
                .lineLimit(1...8)
                .font(.system(size: 13).monospaced())
                .autocorrectionDisabled().textInputAutocapitalization(.never)
                .focused($focus, equals: id)
                .focusEffectDisabled()
                .disabled(!isAdmin)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 14).padding(.vertical, 10)
        .contentShape(Rectangle())
        .onTapGesture { focus = id }
        .modifier(FocusRow(on: focus == id))
    }

    // MARK: Loading and saving

    private func load() async {
        guard let client = conn?.client, let config = try? await client.rawConfig() else {
            errorMessage = L("Could not load the settings.")
            return
        }
        let all = GenAI.providers(in: config)
        var taken: [String: String] = [:]
        for p in all where p.name != existing {
            for r in p.node["roles"] as? [String] ?? [] { taken[r] = p.name }
        }
        takenRoles = taken
        otherNames = Set(all.map(\.name).filter { $0 != existing })
        var d = Draft()
        if let existing, let node = all.first(where: { $0.name == existing })?.node {
            d.name = existing
            d.provider = node["provider"] as? String ?? "openai"
            d.baseURL = node["base_url"] as? String ?? ""
            d.model = node["model"] as? String ?? ""
            d.roles = GenAI.roles.filter((node["roles"] as? [String] ?? []).contains)
            d.providerOptions = GenAI.optionsText(node["provider_options"])
            d.runtimeOptions = GenAI.optionsText(node["runtime_options"])
            hasSavedKey = !((node["api_key"] as? String) ?? "").isEmpty
            models = await client.genaiModels()[existing] ?? []
        } else if isNew {
            d.roles = ["descriptions", "chat"].filter { taken[$0] == nil }
            original = Draft(name: "", provider: d.provider, roles: d.roles)
        }
        if !isNew { original = d }
        draft = d
        loaded = true
    }

    private func probe() async {
        guard let client = conn?.client else { return }
        probing = true
        defer { probing = false }
        var body: [String: Any] = ["provider": draft.provider]
        if let existing { body["name"] = existing }
        let key = draft.apiKey.trimmingCharacters(in: .whitespaces)
        if !key.isEmpty { body["api_key"] = key } else if hasSavedKey { body["api_key"] = GenAI.savedKey }
        let url = draft.baseURL.trimmingCharacters(in: .whitespaces)
        if !url.isEmpty { body["base_url"] = url }
        if let options = GenAI.parseOptions(draft.providerOptions), !options.isEmpty { body["provider_options"] = options }
        do {
            models = try await client.probeGenAI(body)
            probeMessage = nil
        } catch FrigateError.http(_, let message?) {
            models = []
            probeMessage = message
        } catch {
            models = []
            probeMessage = error.localizedDescription
        }
    }

    private func save() async {
        guard let conn, let client = conn.client else { return }
        let url = draft.baseURL.trimmingCharacters(in: .whitespaces)
        let modelName = draft.model.trimmingCharacters(in: .whitespaces)
        if isNew {
            if name.wholeMatch(of: /[A-Za-z0-9_-]+/) == nil {
                errorMessage = L("Use only letters, numbers, hyphens, and underscores (no spaces)"); return
            }
            if otherNames.contains(name) { errorMessage = L("There is already a provider named \(name)."); return }
        }
        if modelName.isEmpty { errorMessage = L("Choose a model."); return }
        guard let options = GenAI.parseOptions(draft.providerOptions), let runtime = GenAI.parseOptions(draft.runtimeOptions) else {
            errorMessage = L("Write each option on its own line, as key: value."); return
        }
        var node: [String: Any] = [:]
        if isNew || draft.provider != original.provider { node["provider"] = draft.provider }
        let key = draft.apiKey.trimmingCharacters(in: .whitespaces)
        // Left empty, the saved key stays.
        if !key.isEmpty { node["api_key"] = key }
        // An empty value removes the key from Frigate's config.
        if isNew ? !url.isEmpty : url != original.baseURL { node["base_url"] = url }
        if isNew || modelName != original.model { node["model"] = modelName }
        if isNew || Set(draft.roles) != Set(original.roles) { node["roles"] = draft.roles }
        let changedOptions = Self.diff(options, GenAI.parseOptions(original.providerOptions) ?? [:])
        if !changedOptions.isEmpty { node["provider_options"] = changedOptions }
        let changedRuntime = Self.diff(runtime, GenAI.parseOptions(original.runtimeOptions) ?? [:])
        if !changedRuntime.isEmpty { node["runtime_options"] = changedRuntime }
        saving = true
        defer { saving = false }
        do {
            try await client.setConfig(["genai": [name: node]], requiresRestart: false, updateTopic: "config/genai")
            await conn.refresh(reloadConfig: true)
            if isNew { dismiss() } else { draft.apiKey = ""; await load() }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    /// The options to send: new and changed values, and an empty value for each removed one.
    private static func diff(_ new: [String: Any], _ old: [String: Any]) -> [String: Any] {
        var out: [String: Any] = [:]
        for (k, v) in new where old[k].map(GenAI.text) != GenAI.text(v) { out[k] = v }
        for k in old.keys where new[k] == nil { out[k] = "" }
        return out
    }

    private func delete() async {
        guard let existing, let conn, let client = conn.client else { return }
        deleting = true
        defer { deleting = false }
        do {
            try await client.setConfig(["genai": [existing: ""]], requiresRestart: false, updateTopic: "config/genai")
            await conn.refresh(reloadConfig: true)
            dismiss()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}
