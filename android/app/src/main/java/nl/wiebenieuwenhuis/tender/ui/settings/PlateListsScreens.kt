package nl.wiebenieuwenhuis.tender.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.arr
import nl.wiebenieuwenhuis.tender.api.get
import nl.wiebenieuwenhuis.tender.api.obj
import nl.wiebenieuwenhuis.tender.api.str
import nl.wiebenieuwenhuis.tender.api.strings
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.components.LoadingBox
import nl.wiebenieuwenhuis.tender.ui.components.MessageDialog
import nl.wiebenieuwenhuis.tender.ui.components.ReadableWidth
import nl.wiebenieuwenhuis.tender.ui.components.ScreenScaffold
import nl.wiebenieuwenhuis.tender.ui.components.SectionCard
import nl.wiebenieuwenhuis.tender.ui.components.SectionLabel
import java.util.UUID

// License plate recognition's two lists, as Frigate's web interface edits them: known plates
// (a name per car with its plates, or regular expressions) and replacement rules (regular
// expressions that tidy a read plate before it is compared). Both apply at once (config/lpr).

@Serializable data class KnownPlatesRoute(val serverId: String)
@Serializable data class ReplaceRulesRoute(val serverId: String)

/** The rows to both lists, below the server's plate recognition settings. Admin only. */
@Composable
fun PlateListsCard(serverId: String) {
    val conn = AppModel.connection(serverId) ?: return
    if (!conn.isAdmin) return
    val nav = LocalNav.current
    var known by remember { mutableStateOf<Int?>(null) }
    var rules by remember { mutableStateOf<Int?>(null) }
    // Again on coming back from one of the lists.
    LaunchedEffect(Unit) {
        val lpr = runCatching { conn.client?.rawConfig() }.getOrNull()?.get("lpr") ?: return@LaunchedEffect
        known = lpr["known_plates"].obj()?.size ?: 0
        rules = lpr["replace_rules"].arr()?.size ?: 0
    }
    SectionLabel(stringResource(R.string.plates_section), Modifier.padding(top = 10.dp))
    SectionCard {
        SettingsRow(Icons.Outlined.DirectionsCar, stringResource(R.string.plates_known), known?.toString() ?: "") {
            nav.navigate(KnownPlatesRoute(serverId))
        }
        RowDivider()
        SettingsRow(Icons.Outlined.SwapHoriz, stringResource(R.string.plates_rules), rules?.toString() ?: "") {
            nav.navigate(ReplaceRulesRoute(serverId))
        }
    }
}

/** Plates in capitals on the keyboard, no corrections. */
private val plateKeyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done)
private val mono = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace)

/** The frame of both lists: title, introduction, loading states, the save bar. */
@Composable
private fun ListScreen(
    title: String,
    intro: String,
    loaded: Boolean,
    failed: Boolean,
    changes: Int,
    saving: Boolean,
    retry: () -> Unit,
    undo: () -> Unit,
    save: () -> Unit,
    errorMessage: String?,
    dismissError: () -> Unit,
    content: @Composable () -> Unit,
) {
    ScreenScaffold(
        title,
        bottomBar = {
            AnimatedVisibility(changes > 0, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                Box(Modifier.fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                    SaveBar(changes, false, saving, false, onUndo = undo, onSave = { save() },
                        modifier = Modifier.widthIn(max = ReadableWidth).padding(horizontal = 12.dp, vertical = 12.dp))
                }
            }
        },
    ) { inner ->
        SettingsPage(inner) {
            Text(intro, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                loaded -> content()
                failed -> SectionCard {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.settings_could_not_load), Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(retry) { Text(stringResource(R.string.try_again)) }
                    }
                }
                else -> LoadingBox()
            }
        }
    }
    errorMessage?.let { MessageDialog(stringResource(R.string.not_saved), it, dismissError) }
}

/** A button below a list that adds an item to it. */
@Composable
private fun AddRow(title: String, onClick: () -> Unit) {
    SectionCard {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Outlined.Add, null, tint = MaterialTheme.colorScheme.primary)
            Text(title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
        }
    }
}

private data class PlateEntry(val id: String = UUID.randomUUID().toString(), val name: String, val plates: List<String>)

@Composable
fun KnownPlatesScreen(route: KnownPlatesRoute) {
    val conn = AppModel.connection(route.serverId)
    val entries = remember { mutableStateListOf<PlateEntry>() }
    var original by remember { mutableStateOf<List<PlateEntry>>(emptyList()) }
    // What is typed in an entry's plate field and not added yet: it counts as added.
    val typing = remember { mutableStateMapOf<String, String>() }
    var recognized by remember { mutableStateOf<List<String>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    /** The lists as Frigate keeps them: name → plates, without empty names or plates. */
    fun lists(list: List<PlateEntry>, typed: Map<String, String> = emptyMap()): Map<String, List<String>> {
        val out = linkedMapOf<String, List<String>>()
        for (e in list) {
            val name = e.name.trim()
            val plates = (e.plates + (typed[e.id]?.trim() ?: "")).filter { it.isNotEmpty() }
            if (name.isNotEmpty() && plates.isNotEmpty()) out[name] = (out[name] ?: emptyList()) + plates
        }
        return out
    }
    // The names that changed: a new list, or "" where Frigate is to remove one.
    val now = lists(entries, typing)
    val was = lists(original)
    val changes: Map<String, Any> = now.filter { (k, v) -> was[k] != v } + (was.keys - now.keys).associateWith { "" }

    suspend fun load() {
        val client = conn?.client ?: return
        failed = false
        val config = runCatching { client.rawConfig() }.getOrNull()
        if (config == null) { failed = true; return }
        val list = config["lpr"]["known_plates"].obj()?.map { (name, raw) ->
            PlateEntry(name = name, plates = raw.strings() ?: raw.str()?.let { listOf(it) } ?: emptyList())
        }?.sortedBy { it.name.lowercase() } ?: emptyList()
        entries.clear(); entries.addAll(list)
        original = list
        typing.clear()
        loaded = true
        if (recognized.isEmpty()) recognized = runCatching { client.recognizedPlates() }.getOrDefault(emptyList())
    }
    LaunchedEffect(route) { load() }

    fun add(index: Int, plate: String) {
        val e = entries.getOrNull(index) ?: return
        val p = plate.trim()
        typing[e.id] = ""
        if (p.isNotEmpty() && p !in e.plates) entries[index] = e.copy(plates = e.plates + p)
    }

    ListScreen(
        stringResource(R.string.plates_known), stringResource(R.string.plates_known_intro),
        loaded, failed, changes.size, saving,
        retry = { scope.launch { load() } },
        undo = { entries.clear(); entries.addAll(original); typing.clear() },
        save = {
            val client = conn?.client ?: return@ListScreen
            saving = true
            scope.launch {
                try {
                    client.setConfig(mapOf("lpr" to mapOf("known_plates" to changes)), false, "config/lpr")
                    load()
                    conn.refresh(reloadConfig = true)
                } catch (e: Exception) {
                    errorMessage = e.message
                } finally {
                    saving = false
                }
            }
        },
        errorMessage = errorMessage, dismissError = { errorMessage = null },
    ) {
        if (entries.isEmpty()) {
            Text(stringResource(R.string.plates_known_none), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
        }
        entries.forEachIndexed { index, entry ->
            SectionCard {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(entry.name, { entries[index] = entry.copy(name = it) }, Modifier.weight(1f),
                        enabled = !saving, singleLine = true, label = { Text(stringResource(R.string.plates_name_placeholder)) })
                    IconButton({ entries.removeAt(index); typing.remove(entry.id) }, enabled = !saving) {
                        Icon(Icons.Outlined.Delete, stringResource(R.string.remove), tint = MaterialTheme.colorScheme.error)
                    }
                }
                if (entry.plates.isNotEmpty()) {
                    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (plate in entry.plates) {
                            InputChip(
                                selected = false, enabled = !saving,
                                onClick = { entries[index] = entry.copy(plates = entry.plates - plate) },
                                label = { Text(plate, style = mono) },
                                trailingIcon = { Icon(Icons.Outlined.Close, stringResource(R.string.plates_remove_plate, plate), Modifier.size(16.dp)) },
                            )
                        }
                    }
                }
                val typed = typing[entry.id] ?: ""
                // Plates Frigate has read that no entry has yet; with text typed, those that contain it.
                val used = entries.flatMap { it.plates }.toSet()
                val suggestions = recognized.filter { it !in used && (typed.isBlank() || it.contains(typed.trim(), ignoreCase = true)) }
                var menu by remember(entry.id) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(typed, { typing[entry.id] = it }, Modifier.weight(1f),
                        enabled = !saving, singleLine = true, textStyle = mono,
                        label = { Text(stringResource(R.string.plates_plate)) },
                        keyboardOptions = plateKeyboard, keyboardActions = KeyboardActions(onDone = { add(index, typed) }))
                    if (suggestions.isNotEmpty()) Box {
                        IconButton({ menu = true }, enabled = !saving) {
                            Icon(Icons.AutoMirrored.Outlined.List, stringResource(R.string.plates_recognized), tint = MaterialTheme.colorScheme.primary)
                        }
                        DropdownMenu(menu, { menu = false }) {
                            Text(stringResource(R.string.plates_recognized), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                            for (plate in suggestions.take(50)) DropdownMenuItem(
                                text = { Text(plate, style = mono) }, onClick = { menu = false; add(index, plate) })
                        }
                    }
                    IconButton({ add(index, typed) }, enabled = !saving && typed.isNotBlank()) {
                        Icon(Icons.Outlined.AddCircle, stringResource(R.string.plates_add_plate), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        AddRow(stringResource(R.string.plates_add_name)) { entries.add(PlateEntry(name = "", plates = emptyList())) }
    }
}

private data class ReplaceRule(val id: String = UUID.randomUUID().toString(), val pattern: String, val replacement: String)

@Composable
fun ReplaceRulesScreen(route: ReplaceRulesRoute) {
    val conn = AppModel.connection(route.serverId)
    val rules = remember { mutableStateListOf<ReplaceRule>() }
    var original by remember { mutableStateOf<List<ReplaceRule>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    /** The rules as Frigate keeps them, in order, without ones that have no pattern. */
    fun cleaned(list: List<ReplaceRule>) = list.filter { it.pattern.isNotEmpty() }.map { mapOf("pattern" to it.pattern, "replacement" to it.replacement) }
    val now = cleaned(rules)
    val was = cleaned(original)
    // How many rules differ, for the save bar.
    val changes = now.zip(was).count { (a, b) -> a != b } + kotlin.math.abs(now.size - was.size)

    suspend fun load() {
        val client = conn?.client ?: return
        failed = false
        val config = runCatching { client.rawConfig() }.getOrNull()
        if (config == null) { failed = true; return }
        val list = config["lpr"]["replace_rules"].arr()?.map {
            ReplaceRule(pattern = it["pattern"].str() ?: "", replacement = it["replacement"].str() ?: "")
        } ?: emptyList()
        rules.clear(); rules.addAll(list)
        original = list
        loaded = true
    }
    LaunchedEffect(route) { load() }

    ListScreen(
        stringResource(R.string.plates_rules), stringResource(R.string.plates_rules_intro),
        loaded, failed, changes, saving,
        retry = { scope.launch { load() } },
        undo = { rules.clear(); rules.addAll(original) },
        save = {
            val client = conn?.client ?: return@ListScreen
            saving = true
            scope.launch {
                try {
                    client.setConfig(mapOf("lpr" to mapOf("replace_rules" to cleaned(rules))), false, "config/lpr")
                    load()
                    conn.refresh(reloadConfig = true)
                } catch (e: Exception) {
                    errorMessage = e.message
                } finally {
                    saving = false
                }
            }
        },
        errorMessage = errorMessage, dismissError = { errorMessage = null },
    ) {
        if (rules.isEmpty()) {
            Text(stringResource(R.string.plates_rules_none), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
        }
        rules.forEachIndexed { index, rule ->
            SectionCard {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(rule.pattern, { rules[index] = rule.copy(pattern = it) }, Modifier.fillMaxWidth(),
                            enabled = !saving, singleLine = true, textStyle = mono, keyboardOptions = plateKeyboard,
                            label = { Text(stringResource(R.string.plates_pattern)) }, placeholder = { Text("[O]", style = mono) })
                        OutlinedTextField(rule.replacement, { rules[index] = rule.copy(replacement = it) }, Modifier.fillMaxWidth(),
                            enabled = !saving, singleLine = true, textStyle = mono, keyboardOptions = plateKeyboard,
                            label = { Text(stringResource(R.string.plates_replace_with)) }, placeholder = { Text("0", style = mono) })
                    }
                    IconButton({ rules.removeAt(index) }, enabled = !saving) {
                        Icon(Icons.Outlined.Delete, stringResource(R.string.remove), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        AddRow(stringResource(R.string.plates_add_rule)) { rules.add(ReplaceRule(pattern = "", replacement = "")) }
    }
}
