import SwiftUI

// License plate recognition's two lists, as Frigate's web interface edits them: known plates
// (a name per car with its plates, or regular expressions) and replacement rules (regular
// expressions that tidy a read plate before it is compared). Both apply at once (config/lpr).

/// The rows to both lists, below the server's plate recognition settings. Admin only.
struct PlateListsCard: View {
    let serverID: UUID
    @Environment(AppModel.self) private var model
    @State private var known: Int?
    @State private var rules: Int?

    private var conn: ServerConnection? { model.connection(for: serverID) }

    var body: some View {
        if conn?.isAdmin == true {
            VStack(alignment: .leading, spacing: 8) {
                SectionLabel(text: L("Plates")).padding(.top, 10)
                VStack(spacing: 0) {
                    NavigationLink { KnownPlatesView(serverID: serverID) } label: {
                        SettingsRow(icon: "car", tint: Theme.accent, title: L("Known plates"), value: known.map { "\($0)" } ?? "")
                    }
                    .buttonStyle(.plain)
                    Divider().overlay(Theme.cardBorder)
                    NavigationLink { ReplaceRulesView(serverID: serverID) } label: {
                        SettingsRow(icon: "arrow.left.arrow.right", tint: Theme.accent, title: L("Replacement rules"),
                                    value: rules.map { "\($0)" } ?? "")
                    }
                    .buttonStyle(.plain)
                }
                .card(radius: 12)
            }
            // Again on coming back from one of the lists.
            .onAppear { Task { await load() } }
        }
    }

    private func load() async {
        guard let lpr = (try? await conn?.client?.rawConfig())?["lpr"] as? [String: Any] else { return }
        known = (lpr["known_plates"] as? [String: Any])?.count ?? 0
        rules = (lpr["replace_rules"] as? [Any])?.count ?? 0
    }
}

/// Text fields in these lists: plates in capitals, no corrections.
private extension View {
    func plateField() -> some View {
        textInputAutocapitalization(.characters).autocorrectionDisabled().font(.system(size: 15, design: .monospaced))
    }
}

/// The bottom of a list: its add button, the save bar and the loading states.
private struct ListScreen<Content: View>: View {
    let title: String
    let intro: String
    let loaded: Bool
    let failed: Bool
    let changes: Int
    let saving: Bool
    let retry: () -> Void
    let undo: () -> Void
    let save: () -> Void
    @Binding var errorMessage: String?
    @ViewBuilder let content: () -> Content

    var body: some View {
        ZStack(alignment: .bottom) {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    ScreenTitle(text: title, showsBack: true).padding(.top, 8)
                    Text(intro).font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
                    if loaded {
                        content()
                    } else if failed {
                        HStack {
                            Text("Could not load the settings.").font(.system(size: 14)).foregroundStyle(Theme.textSecondary)
                            Spacer()
                            Button(L("Try again"), action: retry).font(.system(size: 14, weight: .semibold))
                        }
                        .padding(14)
                        .card(radius: 12)
                    } else {
                        ProgressView().frame(maxWidth: .infinity, minHeight: 120)
                    }
                }
                .padding(.horizontal, 16).readableWidth()
                .padding(.bottom, changes == 0 ? 24 : 150)
            }
            if changes > 0 {
                SaveBar(count: changes, saving: saving, undo: undo, save: { _ in save() })
                    .padding(.horizontal, 12).readableWidth().padding(.bottom, 12)
            }
        }
        .animation(.easeOut(duration: 0.2), value: changes == 0)
        .screenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .alert("Not saved", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(errorMessage ?? "") }
    }
}

/// A button below a list that adds an item to it.
private struct AddRow: View {
    let title: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Label(title, systemImage: "plus")
                .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.accent)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 14).padding(.vertical, 12).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .card(radius: 12)
    }
}

struct KnownPlatesView: View {
    let serverID: UUID
    @Environment(AppModel.self) private var model

    struct Entry: Identifiable, Equatable {
        let id = UUID()
        var name: String
        var plates: [String]
    }
    private enum Field: Hashable { case name(UUID), plate(UUID) }

    @State private var entries: [Entry] = []
    @State private var original: [Entry] = []
    /// What is typed in an entry's plate field and not added yet: it counts as added.
    @State private var typing: [UUID: String] = [:]
    @State private var recognized: [String] = []
    @State private var loaded = false
    @State private var failed = false
    @State private var saving = false
    @State private var errorMessage: String?
    @FocusState private var focus: Field?

    private var conn: ServerConnection? { model.connection(for: serverID) }

    /// The lists as Frigate keeps them: name → plates, without empty names or plates.
    private func lists(_ entries: [Entry], typing: [UUID: String] = [:]) -> [String: [String]] {
        var out: [String: [String]] = [:]
        for e in entries {
            let name = e.name.trimmingCharacters(in: .whitespaces)
            let typed = typing[e.id]?.trimmingCharacters(in: .whitespaces) ?? ""
            let plates = (e.plates + [typed]).filter { !$0.isEmpty }
            if !name.isEmpty && !plates.isEmpty { out[name, default: []] += plates }
        }
        return out
    }

    /// The names that changed: a new list, or "" where Frigate is to remove one.
    private var changes: [String: Any] {
        let now = lists(entries, typing: typing), was = lists(original)
        var out: [String: Any] = [:]
        for (name, plates) in now where was[name] != plates { out[name] = plates }
        for name in was.keys where now[name] == nil { out[name] = "" }
        return out
    }

    /// Plates Frigate has read that no entry has yet, to pick from; with text typed, those that contain it.
    private func suggestions(_ id: UUID) -> [String] {
        let used = Set(entries.flatMap(\.plates))
        let typed = (typing[id] ?? "").trimmingCharacters(in: .whitespaces)
        return recognized.filter { !used.contains($0) && (typed.isEmpty || $0.localizedCaseInsensitiveContains(typed)) }
    }

    var body: some View {
        ListScreen(title: L("Known plates"),
                   intro: L("Give plates a name: Frigate shows it with the car in Review and Explore. A plate can also be a regular expression."),
                   loaded: loaded, failed: failed, changes: changes.count, saving: saving,
                   retry: { Task { await load() } },
                   undo: { entries = original; typing = [:]; focus = nil },
                   save: { Task { await save() } },
                   errorMessage: $errorMessage) {
            if entries.isEmpty {
                Text("No known plates yet.").font(.system(size: 14)).foregroundStyle(Theme.textSecondary).padding(.vertical, 6)
            }
            ForEach($entries) { $entry in card($entry) }
            AddRow(title: L("Add a name")) {
                let e = Entry(name: "", plates: [])
                entries.append(e)
                focus = .name(e.id)
            }
            .padding(.top, 4)
        }
        .task { await load() }
    }

    private func card(_ entry: Binding<Entry>) -> some View {
        let id = entry.wrappedValue.id
        return VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 8) {
                TextField(L("Name, e.g. My car"), text: entry.name)
                    .font(.system(size: 15, weight: .semibold))
                    .focused($focus, equals: .name(id))
                    .onSubmit { focus = .plate(id) }
                Button { entries.removeAll { $0.id == id }; typing[id] = nil } label: {
                    Image(systemName: "trash").font(.system(size: 14)).foregroundStyle(Theme.destructive)
                        .frame(width: 30, height: 30).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L("Remove"))
            }
            .padding(.leading, 14).padding(.trailing, 8).padding(.vertical, 8)
            .modifier(FocusRow(on: focus == .name(id)))
            Divider().overlay(Theme.cardBorder)
            if !entry.wrappedValue.plates.isEmpty {
                FlowLayout(spacing: 6) {
                    ForEach(entry.wrappedValue.plates, id: \.self) { plate in
                        Button { entry.wrappedValue.plates.removeAll { $0 == plate } } label: {
                            HStack(spacing: 5) {
                                Text(plate).font(.system(size: 13, weight: .semibold, design: .monospaced))
                                Image(systemName: "xmark").font(.system(size: 10, weight: .bold)).foregroundStyle(Theme.textSecondary)
                            }
                            .foregroundStyle(Theme.text)
                            .padding(.horizontal, 10).padding(.vertical, 5)
                            .background(Theme.control, in: Capsule())
                            .overlay(Capsule().stroke(Theme.controlBorder, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(L("Remove \(plate)"))
                    }
                }
                .padding(.horizontal, 14).padding(.vertical, 10)
                Divider().overlay(Theme.cardBorder)
            }
            HStack(spacing: 8) {
                TextField(L("Plate or regular expression"), text: Binding(get: { typing[id] ?? "" }, set: { typing[id] = $0 }))
                    .plateField()
                    .focused($focus, equals: .plate(id))
                    .onSubmit { add(typing[id] ?? "", to: entry); focus = .plate(id) }
                if !suggestions(id).isEmpty {
                    Menu {
                        Section(L("Recognized plates")) {
                            ForEach(suggestions(id).prefix(50), id: \.self) { plate in
                                Button(plate) { add(plate, to: entry) }
                            }
                        }
                    } label: {
                        Image(systemName: "list.bullet").font(.system(size: 15)).foregroundStyle(Theme.accent)
                            .frame(width: 30, height: 30).contentShape(Rectangle())
                    }
                    .accessibilityLabel(L("Recognized plates"))
                }
                Button { add(typing[id] ?? "", to: entry) } label: {
                    Image(systemName: "plus.circle.fill").font(.system(size: 20)).foregroundStyle(Theme.accent)
                        .frame(width: 30, height: 30).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled((typing[id] ?? "").trimmingCharacters(in: .whitespaces).isEmpty)
                .accessibilityLabel(L("Add plate"))
            }
            .padding(.leading, 14).padding(.trailing, 8).padding(.vertical, 6)
            .modifier(FocusRow(on: focus == .plate(id)))
        }
        .card(radius: 12)
        .disabled(saving)
    }

    private func add(_ plate: String, to entry: Binding<Entry>) {
        let p = plate.trimmingCharacters(in: .whitespaces)
        let id = entry.wrappedValue.id
        typing[id] = ""
        guard !p.isEmpty, !entry.wrappedValue.plates.contains(p) else { return }
        entry.wrappedValue.plates.append(p)
    }

    private func load() async {
        guard let client = conn?.client else { return }
        failed = false
        guard let config = try? await client.rawConfig() else { failed = true; return }
        let known = ((config["lpr"] as? [String: Any])?["known_plates"] as? [String: Any]) ?? [:]
        let list = known.map { name, raw in Entry(name: name, plates: (raw as? [String]) ?? (raw as? String).map { [$0] } ?? []) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        entries = list
        original = list
        typing = [:]
        loaded = true
        if recognized.isEmpty { recognized = (try? await client.recognizedPlates()) ?? [] }
    }

    private func save() async {
        guard let conn, let client = conn.client else { return }
        saving = true
        defer { saving = false }
        do {
            try await client.setConfig(["lpr": ["known_plates": changes]], requiresRestart: false, updateTopic: "config/lpr")
            focus = nil
            await load()
            await conn.refresh(reloadConfig: true)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

struct ReplaceRulesView: View {
    let serverID: UUID
    @Environment(AppModel.self) private var model

    struct Rule: Identifiable, Equatable {
        let id = UUID()
        var pattern: String
        var replacement: String
    }
    private enum Field: Hashable { case pattern(UUID), replacement(UUID) }

    @State private var rules: [Rule] = []
    @State private var original: [Rule] = []
    @State private var loaded = false
    @State private var failed = false
    @State private var saving = false
    @State private var errorMessage: String?
    @FocusState private var focus: Field?

    private var conn: ServerConnection? { model.connection(for: serverID) }

    /// The rules as Frigate keeps them, in order, without ones that have no pattern.
    private func cleaned(_ rules: [Rule]) -> [[String: String]] {
        rules.filter { !$0.pattern.isEmpty }.map { ["pattern": $0.pattern, "replacement": $0.replacement] }
    }

    /// How many rules differ, for the save bar.
    private var changes: Int {
        let now = cleaned(rules), was = cleaned(original)
        return zip(now, was).filter { $0 != $1 }.count + abs(now.count - was.count)
    }

    var body: some View {
        ListScreen(title: L("Replacement rules"),
                   intro: L("Frigate applies these in order to every plate it reads, before comparing it with known plates. The pattern is a regular expression; e.g. pattern O with 0 reads every O as a zero."),
                   loaded: loaded, failed: failed, changes: changes, saving: saving,
                   retry: { Task { await load() } },
                   undo: { rules = original; focus = nil },
                   save: { Task { await save() } },
                   errorMessage: $errorMessage) {
            if rules.isEmpty {
                Text("No replacement rules yet.").font(.system(size: 14)).foregroundStyle(Theme.textSecondary).padding(.vertical, 6)
            }
            ForEach($rules) { $rule in card($rule) }
            AddRow(title: L("Add a rule")) {
                let r = Rule(pattern: "", replacement: "")
                rules.append(r)
                focus = .pattern(r.id)
            }
            .padding(.top, 4)
        }
        .task { await load() }
    }

    private func card(_ rule: Binding<Rule>) -> some View {
        let id = rule.wrappedValue.id
        return VStack(spacing: 0) {
            HStack(spacing: 8) {
                Text("Pattern").font(.system(size: 15)).formLabel()
                TextField("[O]", text: rule.pattern)
                    .plateField()
                    .multilineTextAlignment(formFieldAlignment)
                    .focused($focus, equals: .pattern(id))
                    .onSubmit { focus = .replacement(id) }
                Button { rules.removeAll { $0.id == id } } label: {
                    Image(systemName: "trash").font(.system(size: 14)).foregroundStyle(Theme.destructive)
                        .frame(width: 30, height: 30).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L("Remove"))
            }
            .padding(.leading, 14).padding(.trailing, 8).padding(.vertical, 8)
            .modifier(FocusRow(on: focus == .pattern(id)))
            Divider().overlay(Theme.cardBorder)
            HStack(spacing: 8) {
                Text("Replace with").font(.system(size: 15)).formLabel()
                TextField("0", text: rule.replacement)
                    .plateField()
                    .multilineTextAlignment(formFieldAlignment)
                    .focused($focus, equals: .replacement(id))
                // Lines up with the field above, which has the remove button.
                Color.clear.frame(width: 30, height: 30)
            }
            .padding(.leading, 14).padding(.trailing, 8).padding(.vertical, 8)
            .modifier(FocusRow(on: focus == .replacement(id)))
        }
        .card(radius: 12)
        .disabled(saving)
    }

    private func load() async {
        guard let client = conn?.client else { return }
        failed = false
        guard let config = try? await client.rawConfig() else { failed = true; return }
        let raw = ((config["lpr"] as? [String: Any])?["replace_rules"] as? [[String: Any]]) ?? []
        let list = raw.map { Rule(pattern: $0["pattern"] as? String ?? "", replacement: $0["replacement"] as? String ?? "") }
        rules = list
        original = list
        loaded = true
    }

    private func save() async {
        guard let conn, let client = conn.client else { return }
        saving = true
        defer { saving = false }
        do {
            try await client.setConfig(["lpr": ["replace_rules": cleaned(rules)]], requiresRestart: false, updateTopic: "config/lpr")
            focus = nil
            await load()
            await conn.refresh(reloadConfig: true)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}
