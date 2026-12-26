package nl.wiebenieuwenhuis.tender.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.FrigateClient
import nl.wiebenieuwenhuis.tender.api.FrigateEvent
import nl.wiebenieuwenhuis.tender.api.FrigateException
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.bool
import nl.wiebenieuwenhuis.tender.api.dbl
import nl.wiebenieuwenhuis.tender.api.get
import nl.wiebenieuwenhuis.tender.api.obj
import nl.wiebenieuwenhuis.tender.api.str
import nl.wiebenieuwenhuis.tender.api.strings
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.api.L
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.components.ConfirmDialog
import nl.wiebenieuwenhuis.tender.ui.components.LoadingBox
import nl.wiebenieuwenhuis.tender.ui.components.MessageDialog
import nl.wiebenieuwenhuis.tender.ui.components.ProgressButton
import nl.wiebenieuwenhuis.tender.ui.components.RemoteImage
import nl.wiebenieuwenhuis.tender.ui.components.ScreenScaffold
import nl.wiebenieuwenhuis.tender.ui.components.SectionCard
import nl.wiebenieuwenhuis.tender.ui.components.SectionLabel
import nl.wiebenieuwenhuis.tender.ui.components.SmallSpinner
import java.util.Date

// Viewer roles and triggers, as Frigate's Roles and Triggers pages edit them. A custom role
// (auth.roles) sees only the cameras it lists. A trigger (cameras.<camera>.semantic_search.triggers)
// makes Frigate act when a tracked object looks like a chosen thumbnail or matches a description;
// it has search data on the server (the embedding) and an entry in the config, saved together.
// Both apply at once.

@Serializable data class RolesRoute(val serverId: String)
/** `role` "" for a new one. */
@Serializable data class RoleEditRoute(val serverId: String, val role: String = "")
@Serializable data class TriggersRoute(val serverId: String, val camera: String)
/** `name` "" for a new trigger; `eventId` starts a new one as a thumbnail trigger on that object. */
@Serializable data class TriggerEditRoute(val serverId: String, val camera: String, val name: String = "", val eventId: String = "")

private fun JsonObject?.roles(): Map<String, List<String>> =
    this["auth"]["roles"].obj()?.mapValues { (_, v) -> v.strings() ?: emptyList() } ?: emptyMap()

// MARK: - Roles

/** The server's viewer roles: add one, change its cameras, delete it. Admin only. */
@Composable
fun RolesScreen(route: RolesRoute) {
    val conn = AppModel.connection(route.serverId)
    val nav = LocalNav.current
    var roles by remember { mutableStateOf<List<Pair<String, List<String>>>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    suspend fun load() {
        val client = conn?.client ?: run { failed = true; loaded = true; return }
        try {
            roles = client.rawConfig().roles().filterKeys { it != "admin" }.toList()
                .sortedWith(compareBy({ it.first != "viewer" }, { it.first.lowercase() }))
            failed = false
        } catch (_: Exception) { failed = roles.isEmpty() }
        loaded = true
    }

    ScreenScaffold(
        stringResource(R.string.roles_title),
        actions = {
            if (loaded && !failed) IconButton(onClick = { nav.navigate(RoleEditRoute(route.serverId)) }) {
                Icon(Icons.Outlined.Add, stringResource(R.string.roles_add))
            }
        },
    ) { inner ->
        SettingsPage(inner, onRefresh = { load() }) {
            Footnote(stringResource(R.string.roles_intro))
            when {
                !loaded -> LoadingBox()
                failed -> RetryBox { loaded = false }
                else -> {
                    SectionCard {
                        roles.forEachIndexed { i, (name, cameras) ->
                            if (i > 0) RowDivider()
                            val builtIn = name == "viewer"
                            ItemRow(
                                icon = { RowIcon(if (builtIn) Icons.Outlined.Visibility else Icons.Outlined.Key) },
                                title = if (builtIn) stringResource(R.string.settings_role_viewer) else name,
                                subtitle = camerasSummary(route.serverId, cameras),
                                onClick = if (builtIn) null else ({ nav.navigate(RoleEditRoute(route.serverId, name)) }),
                            )
                        }
                    }
                    if (roles.all { it.first == "viewer" }) Footnote(stringResource(R.string.roles_none))
                }
            }
        }
    }
    // Again after an edit: the list comes back from the config.
    LaunchedEffect(loaded) { if (!loaded) load() }
}

/** "All cameras", the names of a few, or how many. */
@Composable
private fun camerasSummary(serverId: String, cameras: List<String>): String = when {
    cameras.isEmpty() -> stringResource(R.string.explore_all_cameras)
    cameras.size > 3 -> pluralStringResource(R.plurals.n_cameras, cameras.size, cameras.size)
    else -> cameras.joinToString(", ") { AppModel.connection(serverId)?.camera(it)?.displayName ?: Format.prettyName(it) }
}

/** A new role (name and cameras) or an existing one's cameras. */
@Composable
fun RoleEditScreen(route: RoleEditRoute) {
    val conn = AppModel.connection(route.serverId)
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val isNew = route.role.isEmpty()
    var name by remember { mutableStateOf("") }
    var cameras by remember { mutableStateOf<Set<String>?>(null) }
    var original by remember { mutableStateOf<Set<String>>(emptySet()) }
    var taken by remember { mutableStateOf<Set<String>>(setOf("admin", "viewer")) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val order = orderedCameras(route.serverId).map { it.name }

    LaunchedEffect(route) {
        val all = runCatching { conn?.client?.rawConfig() }.getOrNull().roles()
        taken = all.keys + setOf("admin", "viewer")
        original = all[route.role]?.toSet() ?: emptySet()
        cameras = original
    }

    val trimmed = name.trim()
    val validName = Regex("^[A-Za-z0-9._]+$").matches(trimmed)
    val nameProblem = when {
        !isNew || trimmed.isEmpty() -> null
        !validName -> stringResource(R.string.roles_name_rule)
        trimmed in taken -> stringResource(R.string.roles_name_taken)
        else -> null
    }
    val chosen = cameras ?: emptySet()
    val canSave = cameras != null && !saving && chosen.isNotEmpty() &&
        (if (isNew) validName && trimmed !in taken else chosen != original)

    fun save() {
        val c = conn ?: return
        val client = c.client ?: return
        val key = if (isNew) trimmed else route.role
        // In the cameras' own order, as Frigate's page writes them.
        val list = order.filter { it in chosen } + chosen.filter { it !in order }.sorted()
        saving = true
        scope.launch {
            try {
                client.setConfig(mapOf("auth" to mapOf("roles" to mapOf(key to list))), requiresRestart = false, updateTopic = "config/auth")
                c.refresh(reloadConfig = true)
                nav.popBackStack()
            } catch (e: Exception) { errorMessage = e.message } finally { saving = false }
        }
    }

    fun delete() {
        val c = conn ?: return
        val client = c.client ?: return
        saving = true
        deleting = true
        scope.launch {
            try {
                // Its users become viewers first, as Frigate's page does.
                for (user in client.users()) if (user.role == route.role) client.setRole(user.username, "viewer")
                client.setConfig(mapOf("auth" to mapOf("roles" to mapOf(route.role to ""))), requiresRestart = false, updateTopic = "config/auth")
                c.refresh(reloadConfig = true)
                nav.popBackStack()
            } catch (e: Exception) { errorMessage = e.message } finally { saving = false; deleting = false }
        }
    }

    ScreenScaffold(
        if (isNew) stringResource(R.string.roles_new) else route.role,
        actions = {
            ProgressButton(stringResource(R.string.save), busy = saving && !deleting, onClick = { save() }, enabled = canSave,
                modifier = Modifier.padding(end = 8.dp))
        },
    ) { inner ->
        SettingsPage(inner) {
            if (cameras == null) { LoadingBox(); return@SettingsPage }
            if (isNew) {
                SectionCard {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.setup_name)) },
                        placeholder = { Text(stringResource(R.string.roles_name_placeholder)) }, singleLine = true,
                        isError = nameProblem != null,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().padding(14.dp))
                }
                Footnote(nameProblem ?: stringResource(R.string.roles_name_rule),
                    color = if (nameProblem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SectionLabel(stringResource(R.string.settings_cameras), Modifier.padding(top = 6.dp))
            SectionCard {
                orderedCameras(route.serverId).forEachIndexed { i, cam ->
                    if (i > 0) RowDivider()
                    ToggleRow(cam.displayName, cam.name in chosen, { on -> cameras = if (on) chosen + cam.name else chosen - cam.name })
                }
            }
            Footnote(stringResource(R.string.roles_cameras_footer))
            if (!isNew) DeleteButton(stringResource(R.string.roles_delete), deleting, !saving) { confirmDelete = true }
        }
    }

    if (confirmDelete) ConfirmDialog(
        title = stringResource(R.string.setup_delete_shape_title, route.role),
        message = stringResource(R.string.roles_delete_message),
        confirmText = stringResource(R.string.delete),
        onConfirm = { delete() },
        onDismiss = { confirmDelete = false },
    )
    errorMessage?.let { MessageDialog(stringResource(R.string.not_saved), it) { errorMessage = null } }
}

// MARK: - Triggers

/** A trigger being made or changed. */
data class TriggerDraft(
    /** The key in the config; for a new one made from the title on saving. */
    val name: String = "",
    val title: String = "",
    val enabled: Boolean = true,
    /** "description" or "thumbnail". */
    val type: String = "description",
    /** The text of a description trigger, the tracked object's id of a thumbnail trigger. */
    val data: String = "",
    val threshold: Double = 0.5,
    /** "notification", "sub_label", "attribute". */
    val actions: List<String> = emptyList(),
    val isNew: Boolean = true,
) {
    val shownTitle get() = title.ifEmpty { name }

    companion object {
        /** Frigate's own rule for the key: the name in lower case with underscores, or else a
         *  fixed hash of it ("trigger_1a2b3c4d"), as its NameAndIdFields does. */
        fun key(title: String): String {
            val normalized = title.replace(Regex("\\s+"), "_").lowercase()
            if (isValidKey(normalized)) return normalized
            var hash = 0x811c9dc5.toInt()
            for (b in title.toByteArray(Charsets.UTF_8)) { hash = hash xor (b.toInt() and 0xff); hash *= 0x01000193 }
            var hex = (hash.toLong() and 0xffffffffL).toString(16).padStart(8, '0')
            if (hex.first().isDigit()) hex = "a" + hex.drop(1)
            return "trigger_$hex"
        }

        fun isValidKey(key: String) = Regex("^[a-zA-Z0-9_-]+$").matches(key) && !Regex("^[0-9]+$").matches(key)

        fun from(name: String, t: kotlinx.serialization.json.JsonElement?) = TriggerDraft(
            name = name, title = t["friendly_name"].str()?.takeIf { it.isNotBlank() } ?: "", enabled = t["enabled"].bool() ?: true,
            type = t["type"].str() ?: "description", data = t["data"].str() ?: "", threshold = t["threshold"].dbl() ?: 0.8,
            actions = t["actions"].strings() ?: emptyList(), isNew = false,
        )
    }
}

private fun actionTitle(action: String) = when (action) {
    "notification" -> L(R.string.triggers_action_notification)
    "sub_label" -> L(R.string.triggers_action_sub_label)
    "attribute" -> L(R.string.triggers_action_attribute)
    else -> Format.prettyName(action)
}

private fun cameraTriggers(cfg: JsonObject?, camera: String) = cfg["cameras"][camera]["semantic_search"]["triggers"].obj()

/** Under semantic search: each camera's triggers. Admin only, while semantic search is on. */
@Composable
fun TriggersCard(serverId: String) {
    val conn = AppModel.connection(serverId) ?: return
    if (conn.config?.semanticSearch != true || !conn.isAdmin) return
    val nav = LocalNav.current
    val cameras = orderedCameras(serverId)
    if (cameras.isEmpty()) return
    var counts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    LaunchedEffect(Unit) {
        val cfg = runCatching { conn.client?.rawConfig() }.getOrNull()
        counts = cameras.associate { it.name to (cameraTriggers(cfg, it.name)?.size ?: 0) }
    }
    SectionLabel(stringResource(R.string.triggers_title), Modifier.padding(top = 10.dp))
    SectionCard {
        cameras.forEachIndexed { i, cam ->
            if (i > 0) RowDivider()
            SettingsRow(Icons.Outlined.Bolt, cam.displayName, counts[cam.name]?.takeIf { it > 0 }?.toString() ?: "") {
                nav.navigate(TriggersRoute(serverId, cam.name))
            }
        }
    }
    Footnote(stringResource(R.string.triggers_card_footer))
}

/** One camera's triggers: when each last fired, add, change, delete. */
@Composable
fun TriggersScreen(route: TriggersRoute) {
    val conn = AppModel.connection(route.serverId)
    val nav = LocalNav.current
    var triggers by remember { mutableStateOf<List<TriggerDraft>>(emptyList()) }
    var status by remember { mutableStateOf<Map<String, FrigateClient.TriggerStatus>>(emptyMap()) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val searchOn = conn?.config?.semanticSearch == true
    val cameraTitle = conn?.camera(route.camera)?.displayName ?: Format.prettyName(route.camera)

    suspend fun load() {
        val client = conn?.client ?: run { failed = true; loaded = true; return }
        try {
            triggers = cameraTriggers(client.rawConfig(), route.camera)?.map { (name, t) -> TriggerDraft.from(name, t) }
                ?.sortedBy { it.shownTitle.lowercase() } ?: emptyList()
            failed = false
            status = if (triggers.isEmpty()) emptyMap() else client.triggerStatus(route.camera)
        } catch (_: Exception) { failed = triggers.isEmpty() }
        loaded = true
    }
    LaunchedEffect(loaded) { if (!loaded) load() }

    ScreenScaffold(
        stringResource(R.string.triggers_title),
        subtitle = cameraTitle,
        actions = {
            if (loaded && !failed && searchOn) IconButton(onClick = { nav.navigate(TriggerEditRoute(route.serverId, route.camera)) }) {
                Icon(Icons.Outlined.Add, stringResource(R.string.triggers_add))
            }
        },
    ) { inner ->
        SettingsPage(inner, onRefresh = { load() }) {
            Footnote(stringResource(R.string.triggers_intro, cameraTitle))
            when {
                !searchOn -> SectionCard {
                    Text(stringResource(R.string.triggers_needs_search), Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
                }
                !loaded -> LoadingBox()
                failed -> RetryBox { loaded = false }
                triggers.isEmpty() -> Text(stringResource(R.string.triggers_none), Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                else -> SectionCard {
                    triggers.forEachIndexed { i, t ->
                        if (i > 0) RowDivider()
                        val type = stringResource(if (t.type == "thumbnail") R.string.explore_source_thumbnail else R.string.explore_source_description)
                        val when_ = status[t.name]?.lastTriggered?.let { "${Format.dayTitle(Date((it * 1000).toLong()))} ${Format.time(it)}" }
                            ?: stringResource(R.string.triggers_never)
                        ItemRow(
                            icon = { TriggerIcon(t, conn?.client) },
                            title = t.shownTitle,
                            subtitle = "$type · ${stringResource(R.string.triggers_last, when_)}",
                            dimmed = !t.enabled,
                            trailing = if (t.enabled) null else stringResource(R.string.settings_off),
                            onClick = { nav.navigate(TriggerEditRoute(route.serverId, route.camera, t.name)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TriggerIcon(t: TriggerDraft, client: FrigateClient?) {
    if (t.type == "thumbnail" && client != null) {
        RemoteImage(client.urlString("api/events/${t.data}/thumbnail.webp"), Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)))
    } else {
        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.FormatQuote, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Making or changing a trigger: name, type, what it compares with, how alike, and what Frigate then does. */
@Composable
fun TriggerEditScreen(route: TriggerEditRoute) {
    val conn = AppModel.connection(route.serverId)
    val camera = route.camera
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<TriggerDraft?>(null) }
    var original by remember { mutableStateOf<TriggerDraft?>(null) }
    var takenKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var takenTitles by remember { mutableStateOf<Set<String>>(emptySet()) }
    /** Notifications are set up for the camera: only then can a trigger send one. */
    var notifies by remember { mutableStateOf(false) }
    var objects by remember { mutableStateOf<List<FrigateEvent>?>(null) }
    var search by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(route) {
        val client = conn?.client ?: return@LaunchedEffect
        val cfg = runCatching { client.rawConfig() }.getOrNull()
        val raw = cameraTriggers(cfg, camera) ?: JsonObject(emptyMap())
        val d = if (route.name.isNotEmpty()) raw[route.name]?.let { TriggerDraft.from(route.name, it) } ?: TriggerDraft()
            else if (route.eventId.isNotEmpty()) TriggerDraft(type = "thumbnail", data = route.eventId) else TriggerDraft()
        val others = raw.filterKeys { d.isNew || it != d.name }
        takenKeys = others.keys
        takenTitles = others.values.mapNotNull { it["friendly_name"].str() }.toSet()
        notifies = cfg["cameras"][camera]["notifications"]["enabled_in_config"].bool() ?: false
        original = d
        draft = d
        objects = runCatching { client.searchEvents(cameras = listOf(camera), limit = 100) }.getOrNull() ?: emptyList()
    }

    val d = draft
    val title = d?.title?.trim() ?: ""
    val key = if (d?.isNew == true) TriggerDraft.key(title) else d?.name ?: ""
    val nameProblem = when {
        title.isEmpty() -> null
        title.length < 2 -> stringResource(R.string.triggers_name_short)
        title in takenTitles || (d?.isNew == true && key in takenKeys) -> stringResource(R.string.triggers_name_taken)
        else -> null
    }
    val actions = (if (notifies) listOf("notification") else emptyList()) + listOf("sub_label", "attribute")
    val canSave = d != null && !saving && title.length >= 2 && nameProblem == null && d.data.isNotBlank() && (d.isNew || d != original)

    fun save() {
        val t = draft ?: return
        val c = conn ?: return
        val client = c.client ?: return
        val name = key
        val data = t.data.trim()
        val o = original
        saving = true
        scope.launch {
            try {
                // The search data first: a trigger in the config without it never fires.
                if (t.isNew || t.type != o?.type || data != o.data || t.threshold != o.threshold) {
                    client.saveTriggerEmbedding(camera, name, t.type, data, t.threshold, t.isNew)
                }
                val value = linkedMapOf<String, Any?>("enabled" to t.enabled, "type" to t.type, "data" to data, "threshold" to t.threshold,
                    "actions" to t.actions.filter { it in actions }, "friendly_name" to title)
                client.setConfig(mapOf("cameras" to mapOf(camera to mapOf("semantic_search" to mapOf("triggers" to mapOf(name to value))))),
                    requiresRestart = false, updateTopic = "config/cameras/$camera/semantic_search")
                c.refresh(reloadConfig = true)
                nav.popBackStack()
            } catch (e: Exception) { errorMessage = e.message } finally { saving = false }
        }
    }

    fun delete() {
        val t = draft ?: return
        val c = conn ?: return
        val client = c.client ?: return
        saving = true
        deleting = true
        scope.launch {
            try {
                try {
                    client.deleteTriggerEmbedding(camera, t.name)
                } catch (e: FrigateException.Http) {
                    // Only in the config (written by hand): nothing to remove on the server.
                    if (e.detail?.contains("not found") != true) throw e
                }
                client.setConfig(mapOf("cameras" to mapOf(camera to mapOf("semantic_search" to mapOf("triggers" to mapOf(t.name to ""))))),
                    requiresRestart = false, updateTopic = "config/cameras/$camera/semantic_search")
                c.refresh(reloadConfig = true)
                nav.popBackStack()
            } catch (e: Exception) { errorMessage = e.message } finally { saving = false; deleting = false }
        }
    }

    ScreenScaffold(
        stringResource(if (d?.isNew != false) R.string.triggers_new else R.string.triggers_trigger),
        subtitle = conn?.camera(camera)?.displayName ?: Format.prettyName(camera),
        actions = {
            ProgressButton(stringResource(R.string.save), busy = saving && !deleting, onClick = { save() }, enabled = canSave,
                modifier = Modifier.padding(end = 8.dp))
        },
    ) { inner ->
        SettingsPage(inner) {
            if (d == null) { LoadingBox(); return@SettingsPage }
            SectionCard {
                OutlinedTextField(d.title, { v -> draft = draft?.copy(title = v) }, label = { Text(stringResource(R.string.setup_name)) },
                    placeholder = { Text(stringResource(R.string.triggers_name_placeholder)) }, singleLine = true, isError = nameProblem != null,
                    modifier = Modifier.fillMaxWidth().padding(14.dp))
                RowDivider()
                ToggleRow(stringResource(R.string.settings_enabled), d.enabled, { v -> draft = draft?.copy(enabled = v) })
            }
            if (nameProblem != null) Footnote(nameProblem, color = MaterialTheme.colorScheme.error)
            else if (d.isNew && title.isNotEmpty()) Footnote(stringResource(R.string.setup_saved_as, key))

            SectionLabel(stringResource(R.string.triggers_content), Modifier.padding(top = 6.dp))
            SectionCard {
                ChoiceRow(stringResource(R.string.settings_type),
                    listOf("description" to L(R.string.explore_source_description), "thumbnail" to L(R.string.explore_source_thumbnail)),
                    d.type, { new ->
                        if (new != d.type) draft = draft?.copy(type = new, data = if (new == original?.type) original?.data ?: "" else "")
                    })
                RowDivider()
                if (d.type == "description") {
                    OutlinedTextField(d.data, { v -> draft = draft?.copy(data = v) },
                        placeholder = { Text(stringResource(R.string.triggers_text_placeholder)) }, minLines = 2, maxLines = 6,
                        modifier = Modifier.fillMaxWidth().padding(14.dp))
                } else {
                    ThumbnailPicker(conn?.client, d.data, objects, search, { search = it }) { id -> draft = draft?.copy(data = id) }
                }
            }
            Footnote(stringResource(if (d.type == "thumbnail") R.string.triggers_thumbnail_footer else R.string.triggers_text_footer))

            SectionLabel(stringResource(R.string.triggers_when_fires), Modifier.padding(top = 6.dp))
            SectionCard {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.settings_threshold), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    NumberStepper(d.threshold, "", step = 0.05, min = 0.05, max = 1.0) { v ->
                        draft = draft?.copy(threshold = Math.round(v * 100) / 100.0)
                    }
                }
                for (action in actions) {
                    RowDivider()
                    ToggleRow(actionTitle(action), action in d.actions, { on ->
                        draft = draft?.let { it.copy(actions = if (on) it.actions + action else it.actions - action) }
                    })
                }
            }
            Footnote(stringResource(R.string.triggers_actions_footer))
            if (!d.isNew) DeleteButton(stringResource(R.string.triggers_delete), deleting, !saving) { confirmDelete = true }
        }
    }

    if (confirmDelete && d != null) ConfirmDialog(
        title = stringResource(R.string.setup_delete_shape_title, d.shownTitle),
        message = stringResource(R.string.setup_delete_shape_message),
        confirmText = stringResource(R.string.delete),
        onConfirm = { delete() },
        onDismiss = { confirmDelete = false },
    )
    errorMessage?.let { MessageDialog(stringResource(R.string.not_saved), it) { errorMessage = null } }
}

/** The chosen object, and the latest ones of this camera to choose from. */
@Composable
private fun ThumbnailPicker(
    client: FrigateClient?, chosen: String, objects: List<FrigateEvent>?, search: String, onSearch: (String) -> Unit, onPick: (String) -> Unit,
) {
    fun objectTitle(e: FrigateEvent) = Format.labelName(e.label).replaceFirstChar { it.uppercase() } + (e.subLabel?.let { " · $it" } ?: "")
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (chosen.isNotEmpty() && client != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RemoteImage(client.urlString("api/events/$chosen/thumbnail.webp"), Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)))
                val e = objects?.firstOrNull { it.id == chosen }
                Column {
                    Text(e?.let { objectTitle(it) } ?: stringResource(R.string.triggers_chosen_object),
                        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    e?.let {
                        Text("${Format.dayTitle(Date((it.startTime * 1000).toLong()))} ${Format.time(it.startTime)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        OutlinedTextField(search, onSearch, placeholder = { Text(stringResource(R.string.triggers_search_placeholder)) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        when {
            objects == null -> Box(Modifier.fillMaxWidth().heightIn(min = 60.dp), contentAlignment = Alignment.Center) { SmallSpinner() }
            else -> {
                val q = search.trim().lowercase()
                val list = if (q.isEmpty()) objects else objects.filter {
                    it.label.lowercase().contains(q) || Format.labelName(it.label).lowercase().contains(q) || it.subLabel?.lowercase()?.contains(q) == true
                }
                if (list.isEmpty()) {
                    Text(stringResource(if (objects.isEmpty()) R.string.triggers_no_objects else R.string.triggers_nothing_found),
                        Modifier.fillMaxWidth().padding(vertical = 16.dp), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                } else if (client != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (e in list) {
                            val on = e.id == chosen
                            RemoteImage(client.thumbnailUrl(e),
                                Modifier.size(64.dp).clip(RoundedCornerShape(8.dp))
                                    .border(if (on) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                                    .clickable { onPick(e.id) },
                                contentDescription = objectTitle(e))
                        }
                    }
                }
            }
        }
    }
}

// MARK: - Parts

/** A row with an icon, a title and a line under it; a chevron when it opens something. */
@Composable
private fun ItemRow(
    icon: @Composable () -> Unit, title: String, subtitle: String, dimmed: Boolean = false, trailing: String? = null, onClick: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon()
        Column(Modifier.weight(1f).alpha(if (dimmed) 0.5f else 1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        trailing?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (onClick != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RetryBox(retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.settings_could_not_load), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = retry) { Text(stringResource(R.string.try_again)) }
    }
}

/** A wide button that removes something: red text on a faint red card. */
@Composable
private fun DeleteButton(text: String, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val red = MaterialTheme.colorScheme.error
    Box(
        Modifier.fillMaxWidth().padding(top = 18.dp)
            .background(red.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .border(1.dp, red.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .clickable(enabled = enabled && !busy, onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) SmallSpinner()
            Text(text, color = red, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
