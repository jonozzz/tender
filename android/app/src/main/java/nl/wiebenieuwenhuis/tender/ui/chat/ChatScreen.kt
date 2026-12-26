package nl.wiebenieuwenhuis.tender.ui.chat

import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import nl.wiebenieuwenhuis.tender.ui.theme.Palette

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.ui.graphics.Color
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.ui.ItemCache
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.ObjectRoute
import nl.wiebenieuwenhuis.tender.ui.components.EmptyState
import nl.wiebenieuwenhuis.tender.ui.components.RemoteImage
import nl.wiebenieuwenhuis.tender.ui.components.ReadableWidth
import nl.wiebenieuwenhuis.tender.ui.components.ScreenScaffold
import nl.wiebenieuwenhuis.tender.ui.components.ServerBadge
import nl.wiebenieuwenhuis.tender.ui.components.SmallSpinner

/** Frigate's GenAI chat: questions about the cameras, answered by the server's chat provider. */
@Composable
fun ChatScreen(showsBack: Boolean = true) {
    val connections = AppModel.chatConnections
    // The server picked in the chat, else the first server that has chat.
    val conn = connections.firstOrNull { it.id == ChatSessions.serverId } ?: connections.firstOrNull()
    val session = conn?.let { ChatSessions.session(it.id) }
    var input by rememberSaveable { mutableStateOf("") }

    fun send(text: String) {
        val client = conn?.client ?: return
        session?.send(text, client)
        input = ""
    }

    ScreenScaffold(
        stringResource(R.string.chat), showsBack = showsBack,
        actions = {
            if (session != null && !session.isEmpty) {
                IconButton(onClick = { session.reset() }) { Icon(Icons.Outlined.EditNote, stringResource(R.string.chat_new)) }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = ReadableWidth).fillMaxSize()) {
                if (conn == null || session == null) {
                    Spacer(Modifier.weight(1f))
                    EmptyState(Icons.AutoMirrored.Outlined.Chat, stringResource(R.string.chat_unavailable), stringResource(R.string.chat_unavailable_message))
                    Spacer(Modifier.weight(1f))
                    return@Column
                }
                ServerLine(conn, connections)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (session.isEmpty) Intro { send(it) } else Conversation(session, conn.id) { id, approve ->
                        conn.client?.let { session.decide(id, approve, it) }
                    }
                }
                session.attached?.let { id ->
                    AttachmentBar(conn.id, id, enabled = !session.busy && session.pending.isEmpty(),
                        onRemove = { session.attached = null }, onSend = { send(it) })
                }
                InputBar(input, { input = it }, busy = session.busy, onSend = { send(input) }, onStop = { session.stop() },
                    waiting = session.pending.isNotEmpty())
            }
        }
    }
}

/** Frigate's chat answers for one server; with several, pick or show which one. */
@Composable
private fun ServerLine(conn: ServerConnection, connections: List<ServerConnection>) {
    if (connections.size > 1) {
        var open by remember { mutableStateOf(false) }
        Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp)) {
            Row(
                Modifier.clickable { open = true }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.chat_ask), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ServerBadge(conn.server, size = 18.dp)
                Text(conn.server.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1)
                Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(open, { open = false }) {
                for (c in connections) DropdownMenuItem(
                    text = { Text(c.server.name, maxLines = 1) },
                    leadingIcon = { if (c.id == conn.id) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
                    trailingIcon = { ServerBadge(c.server, size = 18.dp) },
                    onClick = { open = false; ChatSessions.serverId = c.id },
                )
            }
        }
    } else if (AppModel.orderedConnections.size > 1) {
        Text(
            stringResource(R.string.chat_asking, conn.server.name), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp),
        )
    }
}

@Composable
private fun Intro(onAsk: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.size(48.dp))
        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.chat_intro_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(stringResource(R.string.chat_intro_message), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.size(6.dp))
        for (q in listOf(R.string.chat_suggest_events, R.string.chat_suggest_status, R.string.chat_suggest_away)) {
            val text = stringResource(q)
            Surface(
                onClick = { onAsk(text) }, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Conversation(session: ChatSession, serverId: String, decide: (String, Boolean) -> Unit) {
    val lines = session.lines
    val state = rememberLazyListState()
    val itemCount = lines.size + session.pending.size + (if (session.busy) 1 else 0) + (if (session.error != null) 1 else 0)
    // Only for something new: coming back from an object keeps the place in the conversation.
    var scrolledFor by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(itemCount, session.streaming.length, session.busy) {
        val now = "$itemCount/${session.streaming.length}/${session.busy}"
        if (now == scrolledFor) return@LaunchedEffect
        scrolledFor = now
        if (itemCount > 0) state.animateScrollToItem(itemCount - 1, scrollOffset = Int.MAX_VALUE / 2)
    }
    LazyColumn(
        Modifier.fillMaxSize(), state = state,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(lines, key = { it.id }) {
            if (it.kind == ChatLine.Kind.Objects) ObjectStrip(serverId, it.objectIds, session) else ChatLineView(it, serverId)
        }
        items(session.pending, key = { "pending-${it.id}" }) { call -> ApprovalCard(call, session.decisions[call.id], decide) }
        if (session.busy) {
            item(key = "busy") {
                if (session.streaming.isEmpty()) {
                    Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallSpinner()
                        Text(stringResource(R.string.chat_thinking), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    ChatLineView(ChatLine(-1, ChatLine.Kind.Assistant, session.streaming))
                }
            }
        }
        session.error?.let { error ->
            item(key = "error") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.WarningAmber, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                    Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun ChatLineView(line: ChatLine, serverId: String? = null) {
    when (line.kind) {
        ChatLine.Kind.User -> Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f).widthIn(min = 48.dp))
            Column(
                Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val attached = line.objectIds.firstOrNull()
                if (attached != null && serverId != null) AttachmentChip(serverId, attached, inBubble = true)
                SelectionContainer {
                    Text(line.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
        ChatLine.Kind.Assistant -> Row(Modifier.fillMaxWidth()) {
            SelectionContainer(Modifier.weight(1f, fill = false)) {
                ChatMarkdownText(
                    line.text,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(18.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
            Spacer(Modifier.width(32.dp))
        }
        ChatLine.Kind.Objects -> Unit // Conversation draws these: they need the server.
        ChatLine.Kind.Tools -> Row(
            Modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(Icons.Outlined.Build, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.chat_used, line.text), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The objects a search found, as thumbnails that scroll sideways, like Frigate's web chat. A tap
 * attaches the object to the next question; the button in its corner opens the object screen
 * (not its review item, which opening would mark reviewed).
 */
@Composable
private fun ObjectStrip(serverId: String, ids: List<String>, session: ChatSession) {
    val nav = LocalNav.current
    val client = AppModel.connection(serverId)?.client ?: return
    // Runs to the edge of the screen, past the conversation's padding.
    LazyRow(
        Modifier.layout { measurable, constraints ->
            val extra = 32.dp.roundToPx()
            val p = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + extra, minWidth = constraints.minWidth + extra))
            layout(p.width - extra, p.height) { p.place(-extra / 2, 0) }
        },
        contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(ids, key = { it }) { id ->
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier.size(112.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .then(if (session.attached == id) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
                    .clickable { session.attached = id },
            ) {
                RemoteImage(client.thumbnailUrl(id), Modifier.matchParentSize())
                Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(32.dp).clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .clickable { nav.navigate(ObjectRoute(serverId, id, objectOnly = true)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.chat_open_in_explore), Modifier.size(16.dp), tint = Color.White)
                }
            }
        }
    }
}

/** The object attached to the next question, with Frigate's quick replies about it. */
@Composable
private fun AttachmentBar(serverId: String, eventId: String, enabled: Boolean, onRemove: () -> Unit, onSend: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AttachmentChip(serverId, eventId, onRemove = onRemove, modifier = Modifier.padding(horizontal = 16.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val replies = listOf(
                R.string.chat_reply_similar to R.string.chat_reply_similar_text,
                R.string.chat_reply_more to R.string.chat_reply_more_text,
                R.string.chat_reply_when to R.string.chat_reply_when_text,
            )
            items(replies) { (label, text) ->
                val message = stringResource(text)
                OutlinedButton(onClick = { onSend(message) }, enabled = enabled, modifier = Modifier.height(36.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp)) {
                    Text(stringResource(label), maxLines = 1, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * A tracked object attached to a question, as Frigate's web chat shows it: its thumbnail,
 * "Person on Carport", a button that opens it and, before sending, one that removes it.
 */
@Composable
private fun AttachmentChip(serverId: String, eventId: String, modifier: Modifier = Modifier, inBubble: Boolean = false, onRemove: (() -> Unit)? = null) {
    val nav = LocalNav.current
    val conn = AppModel.connection(serverId)
    var event by remember(eventId) { mutableStateOf(ItemCache.events[eventId]) }
    LaunchedEffect(eventId, conn?.client) {
        if (event == null) conn?.client?.let { c -> runCatching { c.event(eventId) }.onSuccess { event = ItemCache.put(it) } }
    }
    val s = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val tint = if (inBubble) s.onPrimary else s.onSurfaceVariant
    Row(
        modifier.then(if (inBubble) Modifier else Modifier.background(s.surfaceContainer, shape))
            .border(1.dp, if (inBubble) s.onPrimary.copy(alpha = 0.3f) else s.outlineVariant.copy(alpha = 0.5f), shape)
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RemoteImage(conn?.client?.thumbnailUrl(eventId), Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)))
        val e = event
        if (e != null) {
            val camera = conn?.camera(e.camera)?.displayName ?: Format.prettyName(e.camera)
            Text(stringResource(R.string.chat_attachment_label, Format.labelName(e.label ?: "object"), camera),
                style = MaterialTheme.typography.bodyMedium, color = if (inBubble) s.onPrimary else s.onSurface,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        } else {
            SmallSpinner()
        }
        IconButton(onClick = { nav.navigate(ObjectRoute(serverId, eventId, objectOnly = true)) }, modifier = Modifier.size(32.dp)) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.chat_open_in_explore), Modifier.size(18.dp), tint = tint)
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Close, stringResource(R.string.chat_remove_attachment), Modifier.size(18.dp), tint = tint)
            }
        }
    }
}

/** Frigate 0.19 asks before a tool changes something (a camera on or off, a watch). */
@Composable
private fun ApprovalCard(call: ChatSession.PendingCall, decided: Boolean?, decide: (String, Boolean) -> Unit) {
    val s = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().background(s.surfaceContainer, shape).border(1.dp, Palette.status.warning.copy(alpha = 0.7f), shape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.chat_approve_title, ChatSession.toolName(call.name)), style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.chat_approve_message), style = MaterialTheme.typography.bodyMedium, color = s.onSurfaceVariant)
        if (call.arguments.isNotEmpty()) {
            SelectionContainer {
                Text(call.arguments.joinToString("\n") { "${it.first}: ${it.second}" }, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().background(s.surface, RoundedCornerShape(8.dp)).padding(10.dp))
            }
        }
        if (decided != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(if (decided) Icons.Filled.Check else Icons.Filled.Close, null, Modifier.size(16.dp), tint = s.onSurfaceVariant)
                Text(stringResource(if (decided) R.string.chat_approved else R.string.chat_rejected), style = MaterialTheme.typography.labelLarge,
                    color = s.onSurfaceVariant)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { decide(call.id, false) }, modifier = Modifier.weight(1f).height(40.dp)) {
                    Text(stringResource(R.string.chat_reject), color = s.error, maxLines = 1)
                }
                Button(onClick = { decide(call.id, true) }, modifier = Modifier.weight(1f).height(40.dp)) {
                    Text(stringResource(R.string.chat_approve), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun InputBar(text: String, onText: (String) -> Unit, busy: Boolean, onSend: () -> Unit, onStop: () -> Unit, waiting: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            text, onText, modifier = Modifier.weight(1f), maxLines = 5, shape = RoundedCornerShape(20.dp), enabled = !waiting,
            placeholder = {
                Text(stringResource(if (waiting) R.string.chat_pending_placeholder else R.string.chat_placeholder), maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (!busy) onSend() }),
        )
        FilledIconButton(
            onClick = { if (busy) onStop() else onSend() },
            enabled = busy || (text.isNotBlank() && !waiting),
            modifier = Modifier.padding(bottom = 4.dp).size(48.dp),
        ) {
            if (busy) Icon(Icons.Filled.Stop, stringResource(R.string.chat_stop))
            else Icon(Icons.Filled.ArrowUpward, stringResource(R.string.chat_send))
        }
    }
}
