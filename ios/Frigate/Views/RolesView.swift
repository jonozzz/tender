import SwiftUI

// Viewer roles, as Frigate's Roles page edits them (auth.roles): someone with a custom role sees
// only the cameras the role lists. Changes apply at once (config/auth).

/// The server's viewer roles: add one, change its cameras, delete it. Admin only.
struct RolesView: View {
    let serverID: UUID
    @Environment(AppModel.self) private var model
    @State private var roles: [Role] = []
    @State private var loaded = false
    @State private var failed = false
    @State private var editing: Role?

    struct Role: Identifiable, Equatable {
        var name: String
        /// Empty: every camera (the built-in viewer).
        var cameras: [String]
        var isNew = false
        var id: String { name }
        /// The built-in roles cannot be changed or deleted.
        var builtIn: Bool { name == "viewer" || name == "admin" }
    }

    private var conn: ServerConnection? { model.connection(for: serverID) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    ScreenTitle(text: L("Roles"), showsBack: true)
                    Spacer()
                    if loaded && !failed {
                        Button { editing = Role(name: "", cameras: [], isNew: true) } label: { HeaderIconLabel(systemName: "plus") }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Add role")
                    }
                }
                .padding(.top, 8)
                Text("A viewer role decides which cameras someone may see. Give a user the role under Users.")
                    .font(.system(size: 13)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
                if !loaded {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 120)
                } else if failed {
                    VStack(spacing: 10) {
                        Text("Could not load the settings.").font(.system(size: 14)).foregroundStyle(Theme.textSecondary)
                        Button("Try again") { loaded = false; Task { await load() } }
                            .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.accent)
                    }
                    .frame(maxWidth: .infinity, minHeight: 120)
                } else {
                    VStack(spacing: 0) {
                        ForEach(Array(roles.enumerated()), id: \.element.id) { i, role in
                            if i > 0 { Divider().overlay(Theme.cardBorder) }
                            if role.builtIn {
                                roleRow(role)
                            } else {
                                Button { editing = role } label: { roleRow(role) }
                                    .buttonStyle(.plain)
                            }
                        }
                    }
                    .card(radius: 12)
                    if roles.allSatisfy(\.builtIn) {
                        Text("No custom roles yet.")
                            .font(.system(size: 13)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)
                    }
                }
            }
            .padding(.horizontal, 16).readableWidth().padding(.bottom, 24)
        }
        .refreshable { await Task { await load() }.value }
        .screenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .task { await load() }
        .sheet(item: $editing) { role in
            RoleEditorView(serverID: serverID, role: role, taken: Set(roles.map(\.name) + ["admin"])) { Task { await load() } }
                .environment(model)
                .largeSheetOnWideScreens()
        }
    }

    private func roleRow(_ role: Role) -> some View {
        HStack(spacing: 12) {
            Image(systemName: role.builtIn ? "eye" : "person.badge.key")
                .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.accent)
                .frame(width: 30, height: 30)
                .background(Theme.control, in: RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 2) {
                Text(role.name == "viewer" ? L("Viewer") : role.name).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                Text(camerasSummary(role.cameras)).font(.system(size: 12)).foregroundStyle(Theme.textSecondary).lineLimit(2)
            }
            Spacer(minLength: 8)
            if !role.builtIn {
                Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.textTertiary)
            }
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
        .contentShape(Rectangle())
    }

    /// "All cameras", the names of a few, or how many.
    private func camerasSummary(_ cameras: [String]) -> String {
        if cameras.isEmpty { return L("All cameras") }
        if cameras.count > 3 { return L("\(cameras.count) cameras") }
        let config = conn?.config
        return cameras.map { config?.cameras[$0]?.displayName ?? FrigateFormat.prettyName($0) }.joined(separator: ", ")
    }

    private func load() async {
        guard let client = conn?.client else { failed = true; loaded = true; return }
        do {
            let cfg = try await client.rawConfig()
            let raw = ((cfg["auth"] as? [String: Any])?["roles"] as? [String: Any]) ?? [:]
            roles = raw.compactMap { name, value in
                name == "admin" ? nil : Role(name: name, cameras: value as? [String] ?? [])
            }
            .sorted { a, b in a.builtIn != b.builtIn ? a.builtIn : a.name.localizedStandardCompare(b.name) == .orderedAscending }
            failed = false
        } catch {
            failed = roles.isEmpty
        }
        loaded = true
    }
}

/// A new role (name and cameras) or an existing one's cameras, in a sheet.
struct RoleEditorView: View {
    let serverID: UUID
    let role: RolesView.Role
    /// Names in use: a new role may not take them.
    let taken: Set<String>
    let onDone: () -> Void

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var cameras: Set<String> = []
    @State private var saving = false
    @State private var deleting = false
    @State private var confirmDelete = false
    @State private var errorMessage: String?
    @FocusState private var nameFocused: Bool

    private var conn: ServerConnection? { model.connection(for: serverID) }
    private var trimmed: String { name.trimmingCharacters(in: .whitespaces) }
    /// Frigate's rule for role names: letters, numbers, periods and underscores.
    private var validName: Bool { trimmed.range(of: "^[A-Za-z0-9._]+$", options: .regularExpression) != nil }
    private var nameProblem: String? {
        guard role.isNew, !trimmed.isEmpty else { return nil }
        if !validName { return L("Only letters, numbers, periods and underscores.") }
        if taken.contains(trimmed) { return L("A role with this name already exists.") }
        return nil
    }
    private var canSave: Bool {
        !saving && !cameras.isEmpty && (!role.isNew || (validName && !taken.contains(trimmed)))
            && (role.isNew || cameras != Set(role.cameras))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Button { closePresented(dismiss) } label: { HeaderTextLabel(title: "Cancel") }
                        .buttonStyle(.plain)
                    Spacer()
                    Text(role.isNew ? L("New role") : role.name).font(.system(size: 16, weight: .semibold)).lineLimit(1)
                    Spacer()
                    Button { Task { await save() } } label: {
                        HeaderTextLabel(title: "Save", loading: saving && !deleting, prominent: true)
                    }
                    .buttonStyle(.plain)
                    .disabled(!canSave)
                    .opacity(canSave || saving ? 1 : 0.4)
                }
                .padding(.top, 12)

                if role.isNew {
                    VStack(spacing: 0) {
                        HStack {
                            Text("Name").font(.system(size: 15)).foregroundStyle(nameFocused ? Theme.accent : Theme.text)
                            TextField(nameFocused ? "" : L("e.g. family"), text: $name)
                                .multilineTextAlignment(formFieldAlignment)
                                .font(.system(size: 15))
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .focused($nameFocused)
                                .focusEffectDisabled()
                        }
                        .padding(.horizontal, 14).padding(.vertical, 11)
                        .contentShape(Rectangle()).onTapGesture { nameFocused = true }
                        .modifier(FocusRow(on: nameFocused))
                    }
                    .card(radius: 12)
                    Text(nameProblem ?? L("Only letters, numbers, periods and underscores."))
                        .font(.system(size: 12)).foregroundStyle(nameProblem == nil ? Theme.textSecondary : Theme.destructive)
                        .padding(.horizontal, 4)
                }

                SectionLabel(text: L("Cameras")).padding(.top, 6)
                VStack(spacing: 0) {
                    let list = conn?.config?.orderedCameras ?? []
                    ForEach(Array(list.enumerated()), id: \.element.name) { i, cam in
                        if i > 0 { Divider().overlay(Theme.cardBorder) }
                        ToggleRow(title: cam.displayName, isOn: cameras.contains(cam.name)) { on in
                            if on { cameras.insert(cam.name) } else { cameras.remove(cam.name) }
                        }
                        .padding(.horizontal, 14).padding(.vertical, 2)
                    }
                }
                .card(radius: 12)
                Text("Someone with this role sees only these cameras. Pick at least one.")
                    .font(.system(size: 12)).foregroundStyle(Theme.textSecondary).padding(.horizontal, 4)

                if !role.isNew {
                    Button(role: .destructive) { confirmDelete = true } label: {
                        HStack(spacing: 8) {
                            if deleting { ProgressView().controlSize(.small) }
                            Text("Delete role")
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
        .onAppear {
            cameras = Set(role.cameras)
            if role.isNew { nameFocused = true }
        }
        .alert(L("Delete \(role.name)?"), isPresented: $confirmDelete) {
            Button("Cancel", role: .cancel) {}
            Button("Delete", role: .destructive) { Task { await delete() } }
        } message: { Text("Users with this role become viewers, who see every camera.") }
        .alert("Not saved", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button("OK", role: .cancel) {}
        } message: { Text(errorMessage ?? "") }
    }

    private func save() async {
        guard let client = conn?.client else { return }
        let key = role.isNew ? trimmed : role.name
        // In the cameras' own order, as Frigate's page writes them.
        let order = conn?.config?.orderedCameras.map(\.name) ?? []
        let list = order.filter { cameras.contains($0) } + cameras.filter { !order.contains($0) }.sorted()
        saving = true
        defer { saving = false }
        do {
            try await client.setConfig(["auth": ["roles": [key: list]]], requiresRestart: false, updateTopic: "config/auth")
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
            // Its users become viewers first, as Frigate's page does.
            for user in (try await client.users()) where user.role == role.name {
                try await client.setRole(user.username, role: "viewer")
            }
            try await client.setConfig(["auth": ["roles": [role.name: ""]]], requiresRestart: false, updateTopic: "config/auth")
            await conn?.refresh(reloadConfig: true)
            onDone()
            closePresented(dismiss)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}
