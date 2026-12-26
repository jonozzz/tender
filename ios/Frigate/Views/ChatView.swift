import SwiftUI

/// One conversation with Frigate's GenAI chat on a server. Frigate returns the whole
/// conversation (with its system prompt and tool calls) after each answer; it is sent back
/// as is on the next question so the model keeps its context.
@Observable @MainActor
final class ChatSession {
    struct Line: Identifiable {
        enum Kind { case user, assistant, tools, objects }
        let id: Int
        let kind: Kind
        let text: String
        /// For `.objects`: the tracked objects the tools found, by id.
        var objectIDs: [String] = []
    }

    private(set) var chain: [[String: Any]] = []
    /// A tool that changes something in Frigate, waiting for the user's yes or no (Frigate 0.19).
    struct PendingCall: Identifiable {
        let id: String
        let name: String
        let arguments: [(key: String, value: String)]
    }
    private(set) var pending: [PendingCall] = []
    /// Answers given so far to `pending`, by call id: true is approved.
    private(set) var decisions: [String: Bool] = [:]
    /// Every answer given in this conversation, to label the tools line.
    private var resolved: [String: Bool] = [:]
    /// A tracked object to ask about, sent along with the next question (tap one in the
    /// objects a search found), as in Frigate's web chat.
    var attached: String?
    /// Answer text arriving while Frigate streams.
    private(set) var streaming = ""
    private(set) var busy = false
    private(set) var error: String?
    private var task: Task<Void, Never>?

    var isEmpty: Bool { lines.isEmpty && !busy }

    /// What to show: questions, answers and which tools the model used.
    var lines: [Line] {
        var out: [Line] = []
        // Tool results by call id, to show the objects a search found.
        var results: [String: String] = [:]
        for msg in chain where msg["role"] as? String == "tool" {
            if let id = msg["tool_call_id"] as? String, let content = msg["content"] as? String { results[id] = content }
        }
        for (i, msg) in chain.enumerated() {
            let role = msg["role"] as? String
            let content = msg["content"] as? String ?? ""
            switch role {
            case "user":
                // Frigate adds camera frames for the model as user messages without text; skip those.
                if !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    let (attachment, body) = Self.attachment(in: content)
                    out.append(Line(id: i, kind: .user, text: body, objectIDs: attachment.map { [$0] } ?? []))
                }
            case "assistant":
                if let calls = msg["tool_calls"] as? [[String: Any]], !calls.isEmpty {
                    // Waiting for approval: the card shows these, not the tools line.
                    let ids = calls.compactMap { $0["id"] as? String }
                    if ids.contains(where: { id in pending.contains { $0.id == id } }) { continue }
                    if let id = ids.first, let ok = resolved[id] {
                        let names = calls.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }
                        out.append(Line(id: i, kind: .tools, text: names.map(Self.toolName).joined(separator: ", ") + " · " + (ok ? L("Approved") : L("Rejected"))))
                        if !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            out.append(Line(id: i * 1000 + 1, kind: .assistant, text: content))
                        }
                        continue
                    }
                    let names = calls.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }
                    // "Get live context ×7" instead of the same name seven times.
                    var order: [String] = []
                    var counts: [String: Int] = [:]
                    for n in names { if counts[n] == nil { order.append(n) }; counts[n, default: 0] += 1 }
                    let text = order.map { n in counts[n]! > 1 ? "\(Self.toolName(n)) ×\(counts[n]!)" : Self.toolName(n) }
                    out.append(Line(id: i, kind: .tools, text: text.joined(separator: ", ")))
                    let found = Self.objectIDs(calls: calls, results: results)
                    if !found.isEmpty { out.append(Line(id: i * 1000 + 2, kind: .objects, text: "", objectIDs: found)) }
                }
                if !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    out.append(Line(id: i * 1000 + 1, kind: .assistant, text: content))
                }
            default: break
            }
        }
        return out
    }

    /// The tracked objects in the results of search_objects, get_event_image and
    /// find_similar_objects, in order and once each, as Frigate's web chat shows them.
    static func objectIDs(calls: [[String: Any]], results: [String: String]) -> [String] {
        var ids: [String] = []
        func add(_ item: Any?) {
            if let id = (item as? [String: Any])?["id"] as? String, !ids.contains(id) { ids.append(id) }
        }
        for call in calls {
            guard let id = call["id"] as? String,
                  let name = (call["function"] as? [String: Any])?["name"] as? String,
                  let data = results[id]?.data(using: .utf8),
                  let parsed = try? JSONSerialization.jsonObject(with: data) else { continue }
            switch name {
            case "search_objects", "get_event_image":
                if let list = parsed as? [Any] { list.forEach(add) } else { add(parsed) }
            case "find_similar_objects":
                ((parsed as? [String: Any])?["results"] as? [Any])?.forEach(add)
            default: break
            }
        }
        return ids
    }

    /// Frigate's web chat sends an attached object as a marker before the question.
    static func attachment(in content: String) -> (id: String?, body: String) {
        guard let match = content.firstMatch(of: /^\[attached_event:([A-Za-z0-9._-]+)\]\s*\n?/) else { return (nil, content) }
        let body = content[match.range.upperBound...].drop(while: { $0 == "\n" })
        return (String(match.1), String(body))
    }

    static func toolName(_ raw: String) -> String {
        raw.replacingOccurrences(of: "_", with: " ").capitalizedFirst
    }

    func send(_ text: String, client: FrigateClient) {
        let question = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !question.isEmpty, !busy else { return }
        let wire = attached.map { "[attached_event:\($0)]\n\n" + question } ?? question
        attached = nil
        chain.append(["role": "user", "content": wire])
        run(client: client, decisions: nil)
    }

    /// Answers one pending tool call; once all have an answer, the conversation goes on.
    func decide(_ id: String, approve: Bool, client: FrigateClient) {
        guard pending.contains(where: { $0.id == id }) else { return }
        decisions[id] = approve
        guard pending.allSatisfy({ decisions[$0.id] != nil }) else { return }
        let answers = decisions.mapValues { $0 ? "approve" : "reject" }
        resolved.merge(decisions) { $1 }
        pending = []
        decisions = [:]
        run(client: client, decisions: answers)
    }

    private func run(client: FrigateClient, decisions answers: [String: String]?) {
        let messages = chain
        busy = true
        error = nil
        streaming = ""
        task = Task {
            do {
                for try await event in client.chat(messages: messages, toolDecisions: answers) {
                    switch event["type"] as? String {
                    case "content":
                        streaming += event["delta"] as? String ?? ""
                    case "messages":
                        if let list = event["messages"] as? [[String: Any]] {
                            chain = list
                            streaming = ""
                        }
                    case "approval_required":
                        let calls = event["tool_calls"] as? [[String: Any]] ?? []
                        pending = calls.compactMap { call in
                            guard let id = call["id"] as? String, let name = call["name"] as? String else { return nil }
                            let args = (call["arguments"] as? [String: Any] ?? [:]).sorted { $0.key < $1.key }
                                .map { (key: $0.key, value: "\($0.value)") }
                            return PendingCall(id: id, name: name, arguments: args)
                        }
                    case "error":
                        error = event["error"] as? String ?? L("Something went wrong")
                    default: break
                    }
                }
            } catch is CancellationError {
            } catch {
                self.error = error.localizedDescription
            }
            // Keep an answer that streamed but never came back in the conversation.
            if !streaming.isEmpty {
                chain.append(["role": "assistant", "content": streaming])
                streaming = ""
            }
            busy = false
        }
    }

    func stop() {
        task?.cancel()
    }

    func reset() {
        task?.cancel()
        chain = []
        attached = nil
        pending = []
        decisions = [:]
        resolved = [:]
        streaming = ""
        error = nil
        busy = false
    }
}

struct ChatView: View {
    @Environment(AppModel.self) private var model
    @State private var input = ""
    @FocusState private var inputFocused: Bool

    private var connections: [ServerConnection] { model.chatConnections }
    /// The server picked in the chat, else the first server that has chat.
    private var conn: ServerConnection? {
        connections.first { $0.server.id == model.chatServerID } ?? connections.first
    }
    private var session: ChatSession? { conn.map { model.chatSession(for: $0.server.id) } }

    /// Inside another navigation stack (the phone's More tab): no stack of its own, and a
    /// back button.
    var embedded = false

    var body: some View {
        if embedded {
            content
        } else {
            NavigationStack { content.appDestinations() }
        }
    }

    @ViewBuilder
    private var content: some View {
            VStack(spacing: 0) {
                header
                if let session, let conn {
                    if session.isEmpty {
                        intro(session: session, conn: conn)
                    } else {
                        conversation(session)
                    }
                    attachmentBar(session: session, conn: conn)
                    inputBar(session: session, conn: conn)
                } else {
                    Spacer()
                    EmptyStateView(systemImage: "bubble.left.and.text.bubble.right", title: L("Chat is not available"),
                                   message: L("Configure a GenAI provider with the chat role in Frigate to ask questions about your cameras."))
                    Spacer()
                }
            }
            .readableWidth()
            .screenBackground()
            .toolbar(.hidden, for: .navigationBar)
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 10) {
                ScreenTitle(text: L("Chat"), showsBack: embedded)
                Spacer()
                if let session, !session.isEmpty {
                    Button { session.reset() } label: { HeaderIconLabel(systemName: "square.and.pencil") }
                        .buttonStyle(.plain)
                    .accessibilityLabel("New chat")
                }
            }
            // Frigate's chat answers for one server; with several, pick or show which one.
            if let conn, connections.count > 1 {
                Menu {
                    ForEach(connections) { c in
                        MenuCheck(c.server.name, isOn: c.server.id == conn.server.id) { model.chatServerID = c.server.id }
                    }
                } label: {
                    HStack(spacing: 6) {
                        Text("Ask")
                            .foregroundStyle(Theme.textSecondary)
                        ServerBadge(initial: conn.server.initial, tint: conn.server.tint, size: 18)
                        Text(conn.server.name).foregroundStyle(Theme.text)
                        Image(systemName: "chevron.down").font(.system(size: 10, weight: .bold)).foregroundStyle(Theme.textSecondary)
                    }
                    .font(.system(size: 14, weight: .medium))
                }
                .padding(.top, -8)
            } else if model.orderedConnections.count > 1, let conn {
                Text(L("Asking \(conn.server.name), the server with chat."))
                    .font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
                    .padding(.top, -8)
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    private func intro(session: ChatSession, conn: ServerConnection) -> some View {
        ScrollView {
            VStack(spacing: 10) {
                Image(systemName: "sparkles").font(.system(size: 34)).foregroundStyle(Theme.accent)
                    .padding(.top, 60)
                Text("Ask about your cameras").font(.system(size: 20, weight: .semibold))
                Text("Frigate's AI assistant looks at your events, cameras and recordings to answer.")
                    .font(.system(size: 14)).foregroundStyle(Theme.textSecondary)
                    .multilineTextAlignment(.center).padding(.horizontal, 32)
                VStack(spacing: 8) {
                    ForEach([L("Show recent events"), L("Show camera status"), L("What happened while I was away?")], id: \.self) { q in
                        Button { send(q, session: session, conn: conn) } label: {
                            Text(q).font(.system(size: 15, weight: .medium)).foregroundStyle(Theme.text)
                                .padding(.horizontal, 16).frame(height: 40)
                                .card(radius: 20)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.top, 14)
            }
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
    }

    private func conversation(_ session: ChatSession) -> some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    ForEach(session.lines) { line in
                        if line.kind == .objects {
                            objectStrip(line.objectIDs)
                        } else {
                            ChatLineView(line: line, serverID: conn?.server.id)
                        }
                    }
                    ForEach(session.pending) { call in
                        approvalCard(call, session: session)
                    }
                    if session.busy {
                        if session.streaming.isEmpty {
                            HStack(spacing: 8) {
                                ProgressView()
                                Text("Thinking…").font(.system(size: 14)).foregroundStyle(Theme.textSecondary)
                            }
                            .padding(.leading, 4)
                        } else {
                            ChatLineView(line: .init(id: -1, kind: .assistant, text: session.streaming))
                        }
                    }
                    if let error = session.error {
                        Label(error, systemImage: "exclamationmark.triangle")
                            .font(.system(size: 14)).foregroundStyle(Theme.recording)
                    }
                    Color.clear.frame(height: 1).id("bottom")
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            }
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: session.lines.count) { proxy.scrollTo("bottom", anchor: .bottom) }
            .onChange(of: session.streaming) { proxy.scrollTo("bottom", anchor: .bottom) }
            .onChange(of: session.busy) { proxy.scrollTo("bottom", anchor: .bottom) }
        }
    }

    /// The objects a search found, as thumbnails that scroll sideways, like Frigate's web chat.
    /// A tap attaches the object to the next question; the button in its corner opens it.
    @ViewBuilder
    private func objectStrip(_ ids: [String]) -> some View {
        if let conn, let client = conn.client, let session {
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 8) {
                    ForEach(ids, id: \.self) { id in
                        Button { session.attached = id } label: {
                            RemoteImage(url: client.url("api/events/\(id)/thumbnail.webp"), session: client.session)
                                .frame(width: 112, height: 112)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                                .overlay {
                                    if session.attached == id {
                                        RoundedRectangle(cornerRadius: 10).strokeBorder(Theme.accent, lineWidth: 2)
                                    }
                                }
                        }
                        .buttonStyle(.plain)
                        .overlay(alignment: .topTrailing) {
                            NavigationLink(value: ObjectIDRoute(serverID: conn.server.id, eventID: id)) {
                                Image(systemName: "arrow.up.right.square")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(.white)
                                    .frame(width: 28, height: 28)
                                    .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 6))
                                    .padding(4)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(L("Open in Explore"))
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
            .frame(height: 112)
            // Runs to the edge of the screen, past the conversation's padding.
            .padding(.horizontal, -16)
        }
    }

    /// Frigate 0.19 asks before a tool changes something (a camera on or off, a watch).
    private func approvalCard(_ call: ChatSession.PendingCall, session: ChatSession) -> some View {
        let decided = session.decisions[call.id]
        return VStack(alignment: .leading, spacing: 8) {
            Text("Approve \(ChatSession.toolName(call.name))?").font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.text)
            Text("This action changes something in Frigate. Review the details before approving.")
                .font(.system(size: 13)).foregroundStyle(Theme.textSecondary)
            if !call.arguments.isEmpty {
                Text(call.arguments.map { "\($0.key): \($0.value)" }.joined(separator: "\n"))
                    .font(.system(size: 12, design: .monospaced)).foregroundStyle(Theme.text)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(10)
                    .background(Theme.background, in: RoundedRectangle(cornerRadius: 8))
            }
            if let decided {
                Label(decided ? L("Approved") : L("Rejected"), systemImage: decided ? "checkmark" : "xmark")
                    .font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.textSecondary)
            } else {
                HStack(spacing: 8) {
                    Button { decide(call, approve: false, session: session) } label: {
                        Text("Reject").font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.destructive)
                            .frame(maxWidth: .infinity).frame(height: 38)
                            .background(Theme.control, in: RoundedRectangle(cornerRadius: 10))
                            .overlay(RoundedRectangle(cornerRadius: 10).stroke(Theme.controlBorder, lineWidth: 1))
                    }
                    Button { decide(call, approve: true, session: session) } label: {
                        Text("Approve").font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.onColor)
                            .frame(maxWidth: .infinity).frame(height: 38)
                            .background(Theme.accent, in: RoundedRectangle(cornerRadius: 10))
                    }
                }
                .buttonStyle(.plain)
            }
        }
        .padding(12)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(Theme.warning.opacity(0.7), lineWidth: 1))
    }

    private func decide(_ call: ChatSession.PendingCall, approve: Bool, session: ChatSession) {
        guard let client = conn?.client else { return }
        session.decide(call.id, approve: approve, client: client)
    }

    /// The object attached to the next question, with Frigate's quick replies about it.
    @ViewBuilder
    private func attachmentBar(session: ChatSession, conn: ServerConnection) -> some View {
        if let id = session.attached {
            VStack(alignment: .leading, spacing: 8) {
                ChatAttachmentChip(serverID: conn.server.id, eventID: id) { session.attached = nil }
                    .padding(.horizontal, 16)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach([(L("Find similar sightings"), L("Find similar sightings to this.")),
                                 (L("Tell me more about this"), L("Tell me more about this one.")),
                                 (L("When else was it seen?"), L("When else was this seen?"))], id: \.0) { reply in
                            Button { send(reply.1, session: session, conn: conn) } label: {
                                Text(reply.0).font(.system(size: 14, weight: .medium)).foregroundStyle(Theme.text)
                                    .lineLimit(1).fixedSize()
                                    .padding(.horizontal, 14).frame(height: 34)
                                    .card(radius: 17)
                            }
                            .buttonStyle(.plain)
                            .disabled(session.busy || !session.pending.isEmpty)
                        }
                    }
                    .padding(.horizontal, 16)
                }
            }
            .padding(.top, 8)
        }
    }

    private func inputBar(session: ChatSession, conn: ServerConnection) -> some View {
        HStack(alignment: .bottom, spacing: 8) {
            TextField(session.pending.isEmpty ? L("Ask a question…") : L("Approve or reject the pending action to continue"),
                      text: $input, axis: .vertical)
                .disabled(!session.pending.isEmpty)
                .lineLimit(1...5)
                .focused($inputFocused)
                .submitLabel(.send)
                .onSubmit { send(input, session: session, conn: conn) }
                .padding(.horizontal, 14).padding(.vertical, 10)
                .background(Theme.card, in: RoundedRectangle(cornerRadius: 20))
                .overlay(RoundedRectangle(cornerRadius: 20).stroke(inputFocused ? Theme.accent : Theme.controlBorder, lineWidth: 1))
            Button {
                if session.busy { session.stop() } else { send(input, session: session, conn: conn) }
            } label: {
                Image(systemName: session.busy ? "stop.fill" : "arrow.up")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundStyle(Theme.onColor)
                    .frame(width: 40, height: 40)
                    .background(Theme.accent, in: Circle())
            }
            .disabled(!session.busy && input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            .accessibilityLabel(session.busy ? "Stop" : "Send")
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 8)
    }

    private func send(_ text: String, session: ChatSession, conn: ServerConnection) {
        guard let client = conn.client else { return }
        session.send(text, client: client)
        input = ""
    }
}

struct ChatLineView: View {
    let line: ChatSession.Line
    /// The server of the conversation, for an object attached to a question.
    var serverID: UUID? = nil

    var body: some View {
        switch line.kind {
        case .user:
            HStack {
                Spacer(minLength: 48)
                VStack(alignment: .leading, spacing: 8) {
                    if let id = line.objectIDs.first, let serverID {
                        ChatAttachmentChip(serverID: serverID, eventID: id, inBubble: true)
                    }
                    Text(line.text)
                        .font(.system(size: 15))
                        .foregroundStyle(Theme.onColor)
                        .textSelection(.enabled)
                }
                .padding(.horizontal, 14).padding(.vertical, 9)
                .background(Theme.accent, in: RoundedRectangle(cornerRadius: 18))
            }
        case .assistant:
            HStack {
                ChatMarkdownView(text: line.text)
                    .padding(.horizontal, 14).padding(.vertical, 10)
                    .background(Theme.card, in: RoundedRectangle(cornerRadius: 18))
                    .overlay(RoundedRectangle(cornerRadius: 18).stroke(Theme.cardBorder, lineWidth: 1))
                Spacer(minLength: 32)
            }
        case .tools:
            Label(L("Used \(line.text)"), systemImage: "wrench.and.screwdriver")
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(Theme.textSecondary)
                .padding(.horizontal, 10).padding(.vertical, 5)
                .background(Theme.card, in: Capsule())
        case .objects:
            EmptyView() // ChatView draws these: they need the server.
        }
    }
}

/// A tracked object attached to a question, as Frigate's web chat shows it: its thumbnail,
/// "Person on Carport", a button that opens it and, before sending, one that removes it.
struct ChatAttachmentChip: View {
    let serverID: UUID
    let eventID: String
    var inBubble = false
    var onRemove: (() -> Void)? = nil
    @Environment(AppModel.self) private var model
    @State private var event: FrigateEvent?

    var body: some View {
        let conn = model.connection(for: serverID)
        HStack(spacing: 8) {
            RemoteImage(url: conn?.client?.url("api/events/\(eventID)/thumbnail.webp"), session: conn?.client?.session ?? .shared)
                .frame(width: 40, height: 40)
                .clipShape(RoundedRectangle(cornerRadius: 6))
            if let event {
                let camera = conn?.config?.cameras[event.camera]?.displayName ?? FrigateFormat.prettyName(event.camera)
                Text(L("\(FrigateFormat.labelName(event.label).capitalizedFirst) on \(camera)"))
                    .font(.system(size: 13))
                    .foregroundStyle(inBubble ? Theme.onColor : Theme.text)
                    .lineLimit(1)
            } else {
                ProgressView().controlSize(.small)
            }
            NavigationLink(value: ObjectIDRoute(serverID: serverID, eventID: eventID)) {
                Image(systemName: "arrow.up.right.square")
                    .font(.system(size: 15))
                    .foregroundStyle(inBubble ? Theme.onColor.opacity(0.8) : Theme.textSecondary)
                    .frame(width: 30, height: 30)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L("Open in Explore"))
            if let onRemove {
                Button(action: onRemove) {
                    Image(systemName: "xmark")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(Theme.textSecondary)
                        .frame(width: 30, height: 30)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L("Remove attachment"))
            }
        }
        .padding(6).padding(.trailing, 2)
        .background {
            if !inBubble { RoundedRectangle(cornerRadius: 10).fill(Theme.card) }
        }
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(inBubble ? Theme.onColor.opacity(0.3) : Theme.cardBorder, lineWidth: 1))
        .task(id: eventID) {
            event = try? await model.connection(for: serverID)?.client?.event(id: eventID)
        }
    }
}
