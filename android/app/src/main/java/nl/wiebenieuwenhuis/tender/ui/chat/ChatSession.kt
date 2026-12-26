package nl.wiebenieuwenhuis.tender.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.FrigateClient
import nl.wiebenieuwenhuis.tender.api.L
import nl.wiebenieuwenhuis.tender.api.arr
import nl.wiebenieuwenhuis.tender.api.get
import nl.wiebenieuwenhuis.tender.api.jsonOf
import nl.wiebenieuwenhuis.tender.api.obj
import nl.wiebenieuwenhuis.tender.api.str
import nl.wiebenieuwenhuis.tender.app.AppModel

/** A line of the conversation as shown: a question, an answer, the tools the model used, or the objects they found. */
data class ChatLine(val id: Int, val kind: Kind, val text: String, val objectIds: List<String> = emptyList()) {
    enum class Kind { User, Assistant, Tools, Objects }
}

/**
 * One conversation with Frigate's GenAI chat on a server. Frigate returns the whole conversation
 * (with its system prompt and tool calls) after each answer; it is sent back as is on the next
 * question so the model keeps its context. It runs in the app's scope, so an answer keeps
 * arriving while another screen is open.
 */
class ChatSession {
    val chain = mutableStateListOf<JsonElement>()
    /** A tool that changes something in Frigate, waiting for the user's yes or no (Frigate 0.19). */
    data class PendingCall(val id: String, val name: String, val arguments: List<Pair<String, String>>)
    var pending by mutableStateOf<List<PendingCall>>(emptyList()); private set
    /** Answers given so far to `pending`, by call id: true is approved. */
    val decisions = mutableStateMapOf<String, Boolean>()
    /** Every answer given in this conversation, to label the tools line. */
    private val resolved = mutableStateMapOf<String, Boolean>()
    /**
     * A tracked object to ask about, sent along with the next question (tap one in the objects a
     * search found), as in Frigate's web chat.
     */
    var attached by mutableStateOf<String?>(null)
    /** Answer text arriving while Frigate streams. */
    var streaming by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    private var job: Job? = null

    val isEmpty: Boolean get() = lines.isEmpty() && !busy

    /** What to show: questions, answers and which tools the model used. */
    val lines: List<ChatLine>
        get() {
            val out = mutableListOf<ChatLine>()
            // Tool results by call id, to show the objects a search found.
            val results = chain.filter { it["role"].str() == "tool" }
                .mapNotNull { m -> m["tool_call_id"].str()?.let { id -> m["content"].str()?.let { id to it } } }.toMap()
            chain.forEachIndexed { i, msg ->
                val content = msg["content"].str() ?: ""
                when (msg["role"].str()) {
                    // Frigate adds camera frames for the model as user messages without text; skip those.
                    "user" -> if (content.isNotBlank()) {
                        val (attachment, body) = attachment(content)
                        out.add(ChatLine(i * 1000, ChatLine.Kind.User, body, listOfNotNull(attachment)))
                    }
                    "assistant" -> {
                        val calls = msg["tool_calls"].arr() ?: emptyList()
                        val names = calls.mapNotNull { it["function"]["name"].str() }
                        val ids = calls.mapNotNull { it["id"].str() }
                        // Waiting for approval: the card shows these, not the tools line.
                        if (ids.any { id -> pending.any { it.id == id } }) return@forEachIndexed
                        val answer = ids.firstOrNull()?.let { resolved[it] }
                        if (names.isNotEmpty() && answer != null) {
                            out.add(ChatLine(i * 1000, ChatLine.Kind.Tools, names.joinToString(", ") { toolName(it) } + " · " +
                                L(if (answer) R.string.chat_approved else R.string.chat_rejected)))
                        } else if (names.isNotEmpty()) {
                            // "Get live context ×7" instead of the same name seven times.
                            val counts = names.groupingBy { it }.eachCount()
                            val text = names.distinct().joinToString(", ") { n ->
                                val c = counts[n] ?: 1
                                if (c > 1) "${toolName(n)} ×$c" else toolName(n)
                            }
                            out.add(ChatLine(i * 1000, ChatLine.Kind.Tools, text))
                            val found = objectIds(calls, results)
                            if (found.isNotEmpty()) out.add(ChatLine(i * 1000 + 2, ChatLine.Kind.Objects, "", found))
                        }
                        if (content.isNotBlank()) out.add(ChatLine(i * 1000 + 1, ChatLine.Kind.Assistant, content))
                    }
                }
            }
            return out
        }

    fun send(text: String, client: FrigateClient) {
        val question = text.trim()
        if (question.isEmpty() || busy) return
        val wire = attached?.let { "[attached_event:$it]\n\n$question" } ?: question
        attached = null
        chain.add(jsonOf(mapOf("role" to "user", "content" to wire)))
        run(client, null)
    }

    /** Answers one pending tool call; once all have an answer, the conversation goes on. */
    fun decide(id: String, approve: Boolean, client: FrigateClient) {
        if (pending.none { it.id == id }) return
        decisions[id] = approve
        if (!pending.all { decisions[it.id] != null }) return
        val answers = decisions.mapValues { if (it.value) "approve" else "reject" }
        resolved.putAll(decisions)
        pending = emptyList()
        decisions.clear()
        run(client, answers)
    }

    private fun run(client: FrigateClient, answers: Map<String, String>?) {
        val messages = chain.toList()
        busy = true
        error = null
        streaming = ""
        job = AppModel.scope.launch {
            try {
                client.chat(messages, answers).collect { event ->
                    when (event["type"].str()) {
                        "content" -> streaming += event["delta"].str() ?: ""
                        "messages" -> event["messages"].arr()?.let { list ->
                            chain.clear(); chain.addAll(list); streaming = ""
                        }
                        "approval_required" -> pending = event["tool_calls"].arr()?.mapNotNull { call ->
                            val id = call["id"].str() ?: return@mapNotNull null
                            val name = call["name"].str() ?: return@mapNotNull null
                            val args = call["arguments"].obj()?.entries?.sortedBy { it.key }
                                ?.map { (k, v) -> k to (v.str() ?: v.toString()) } ?: emptyList()
                            PendingCall(id, name, args)
                        } ?: emptyList()
                        "error" -> error = event["error"].str() ?: L(R.string.chat_something_wrong)
                    }
                }
            } catch (e: CancellationException) {
                // Stopped by the user.
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }
            // Keep an answer that streamed but never came back in the conversation.
            if (streaming.isNotEmpty()) {
                chain.add(jsonOf(mapOf("role" to "assistant", "content" to streaming)))
                streaming = ""
            }
            busy = false
        }
    }

    fun stop() { job?.cancel() }

    fun reset() {
        job?.cancel()
        chain.clear()
        attached = null
        pending = emptyList()
        decisions.clear()
        resolved.clear()
        streaming = ""
        error = null
        busy = false
    }

    companion object {
        /**
         * The tracked objects in the results of search_objects, get_event_image and
         * find_similar_objects, in order and once each, as Frigate's web chat shows them.
         */
        fun objectIds(calls: List<JsonElement>, results: Map<String, String>): List<String> {
            val ids = LinkedHashSet<String>()
            fun add(item: JsonElement?) { item?.get("id")?.str()?.let { ids.add(it) } }
            for (call in calls) {
                val result = call["id"].str()?.let { results[it] } ?: continue
                val parsed = runCatching { Json.parseToJsonElement(result) }.getOrNull() ?: continue
                when (call["function"]["name"].str()) {
                    "search_objects", "get_event_image" -> parsed.arr()?.forEach { add(it) } ?: add(parsed)
                    "find_similar_objects" -> parsed["results"].arr()?.forEach { add(it) }
                }
            }
            return ids.toList()
        }

        private val attachedMarker = Regex("""^\[attached_event:([A-Za-z0-9._-]+)]\s*\n?""")

        /** Frigate's web chat sends an attached object as a marker before the question. */
        fun attachment(content: String): Pair<String?, String> {
            val m = attachedMarker.find(content) ?: return null to content
            return m.groupValues[1] to content.substring(m.range.last + 1).trimStart('\n')
        }

        fun toolName(raw: String): String = raw.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
}

/** The conversations per server and the server picked, kept while switching screens. */
object ChatSessions {
    private val sessions = mutableMapOf<String, ChatSession>()
    var serverId by mutableStateOf<String?>(null)

    fun session(serverId: String): ChatSession = sessions.getOrPut(serverId) { ChatSession() }
}

/** `[text](url)` with a scheme (https://…, mailto:…). */
private val markdownLink = Regex("""^\[([^\]\n]+)]\(((?:[a-zA-Z][a-zA-Z0-9+.-]*://|mailto:)[^\s)]+)\)""")

/**
 * Inline Markdown from the model within one block (see [ChatMarkdown]): bold, italics,
 * strikethrough, code and links. Links are tappable and drawn in `linkColor`, underlined.
 */
fun chatMarkdown(s: String, linkColor: Color = Color.Unspecified): AnnotatedString {
    val linkStyles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    return buildAnnotatedString {
        var i = 0
        while (i < s.length) {
            val rest = s.substring(i)
            fun span(marker: String, style: SpanStyle): Boolean {
                if (!rest.startsWith(marker)) return false
                val end = s.indexOf(marker, i + marker.length)
                if (end < 0 || end == i + marker.length || s.substring(i + marker.length, end).contains('\n')) return false
                withStyle(style) { append(s.substring(i + marker.length, end)) }
                i = end + marker.length
                return true
            }
            if (rest.startsWith("[")) {
                val m = markdownLink.find(rest)
                if (m != null) {
                    withLink(LinkAnnotation.Url(m.groupValues[2], linkStyles)) { append(m.groupValues[1]) }
                    i += m.value.length
                    continue
                }
            }
            if (span("**", SpanStyle(fontWeight = FontWeight.Bold))) continue
            if (span("__", SpanStyle(fontWeight = FontWeight.Bold))) continue
            if (span("~~", SpanStyle(textDecoration = TextDecoration.LineThrough))) continue
            if (span("`", SpanStyle(fontFamily = FontFamily.Monospace))) continue
            if (span("*", SpanStyle(fontStyle = FontStyle.Italic))) continue
            append(s[i])
            i++
        }
    }
}
