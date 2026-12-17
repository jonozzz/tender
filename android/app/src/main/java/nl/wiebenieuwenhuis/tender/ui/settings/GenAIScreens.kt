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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.FrigateException
import nl.wiebenieuwenhuis.tender.api.L
import nl.wiebenieuwenhuis.tender.api.get
import nl.wiebenieuwenhuis.tender.api.obj
import nl.wiebenieuwenhuis.tender.api.str
import nl.wiebenieuwenhuis.tender.api.strings
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.components.ConfirmDialog
import nl.wiebenieuwenhuis.tender.ui.components.LoadingBox
import nl.wiebenieuwenhuis.tender.ui.components.MessageDialog
import nl.wiebenieuwenhuis.tender.ui.components.ReadableWidth
import nl.wiebenieuwenhuis.tender.ui.components.ScreenScaffold
import nl.wiebenieuwenhuis.tender.ui.components.SectionCard
import nl.wiebenieuwenhuis.tender.ui.components.SectionLabel
import nl.wiebenieuwenhuis.tender.ui.components.SmallSpinner
import nl.wiebenieuwenhuis.tender.ui.theme.Palette

// Frigate 0.18's Generative AI settings, as its web interface has them: the providers, each with a
// key, a model and the roles it fills (one provider per role), and what they are used for: object
// descriptions and review summaries.

/** One provider's screen; `name` null to add one. */
@Serializable data class GenAIProviderRoute(val serverId: String, val name: String? = null)

object GenAI {
    /** The form's route section: its fields are paths from the root of the config. */
    const val SECTION = "genai"
    val PROVIDERS = listOf("openai", "azure_openai", "gemini", "ollama", "llamacpp")
    val ROLES = listOf("embeddings", "descriptions", "chat", "transcribe")
    /** What /api/config shows in place of a saved API key. */
    const val SAVED_KEY = "__FRIGATE_SAVED_CREDENTIAL__"

    fun providerName(p: String) = when (p) {
        "openai" -> "OpenAI"
        "azure_openai" -> "Azure OpenAI"
        "gemini" -> "Gemini"
        "ollama" -> "Ollama"
        "llamacpp" -> "llama.cpp"
        else -> p
    }

    fun roleName(r: String) = when (r) {
        "embeddings" -> L(R.string.genai_role_embeddings)
        "descriptions" -> L(R.string.genai_role_descriptions)
        "chat" -> L(R.string.genai_role_chat)
        "transcribe" -> L(R.string.genai_role_transcribe)
        else -> r
    }

    /** An example address per provider, for the base URL field. */
    fun urlExample(p: String) = when (p) {
        "ollama" -> "http://ollama:11434"
        "llamacpp" -> "http://llama:8080"
        "azure_openai" -> "https://….openai.azure.com"
        "gemini" -> ""
        else -> "https://api.openai.com/v1"
    }

    /** The providers in a config, by name. */
    fun providers(config: JsonElement?): List<Pair<String, JsonObject>> =
        config["genai"].obj()?.mapNotNull { (name, node) -> node.obj()?.let { name to it } }?.sortedBy { it.first.lowercase() } ?: emptyList()

    /** Options as "key: value" lines; values other than text as JSON. */
    fun optionsText(options: JsonElement?): String =
        options.obj()?.entries?.sortedBy { it.key }?.joinToString("\n") { (k, v) -> "$k: ${text(v)}" } ?: ""

    fun text(v: JsonElement): String = (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: v.toString()

    /** "key: value" lines as options; null when a line is not of that form. Strict JSON, so plain words stay text. */
    fun parseOptions(text: String): Map<String, JsonElement>? {
        val out = linkedMapOf<String, JsonElement>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) return null
            val key = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            if (key.isEmpty()) return null
            out[key] = runCatching { Json.parseToJsonElement(value) }.getOrNull() ?: JsonPrimitive(value)
        }
        return out
    }

    /** Object descriptions and review summaries, for the form below the providers. */
    fun formGroups(config: JsonObject): List<ConfigGroup> {
        val label: (String) -> String = { Format.labelName(it) }
        val objectPrompts = config["objects"]["genai"]["object_prompts"].obj()?.keys?.sorted() ?: emptyList()
        // Frigate uses a label's own prompt in place of the general one.
        val prompts = listOf(ConfigField("objects.genai.prompt", L(R.string.genai_prompt), FieldKind.Prompt(L(R.string.genai_prompt_default)), restart = true)) +
            objectPrompts.map { l ->
                ConfigField("objects.genai.object_prompts.$l", L(R.string.genai_prompt_for, label(l)),
                    FieldKind.Prompt(L(R.string.genai_prompt_above)), restart = true)
            }
        return listOf(
            ConfigGroup(L(R.string.genai_object_descriptions), listOf(
                ConfigField("objects.genai.enabled", L(R.string.genai_describe_objects), FieldKind.Toggle, restart = true),
                ConfigField("objects.genai.objects", L(R.string.genai_objects), FieldKind.Labels(ServerSections.objectLabels(config), label),
                    footer = L(R.string.genai_none_selected), restart = true, shownWhen = "objects.genai.enabled"),
            )),
            ConfigGroup(fields = prompts) { values -> (values["objects.genai.enabled"] as? ConfigValue.B)?.value == true },
            ConfigGroup(L(R.string.genai_review_summaries), listOf(
                ConfigField("review.genai.enabled", L(R.string.genai_summarize_reviews), FieldKind.Toggle, restart = true),
                ConfigField("review.genai.alerts", L(R.string.genai_alerts), FieldKind.Toggle, restart = true, shownWhen = "review.genai.enabled"),
                ConfigField("review.genai.detections", L(R.string.genai_detections), FieldKind.Toggle,
                    footer = L(R.string.genai_review_footer), restart = true, shownWhen = "review.genai.enabled"),
            )),
        )
    }
}

private data class ProviderSummary(val name: String, val provider: String, val model: String, val roles: List<String>)

/** The providers, each opening its own screen, and a row to add one. */
@Composable
fun GenAIProvidersCard(serverId: String) {
    val nav = LocalNav.current
    val conn = AppModel.connection(serverId)
    var providers by remember { mutableStateOf<List<ProviderSummary>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        val client = conn?.client ?: return
        val config = runCatching { client.rawConfig() }.getOrNull()
        if (config == null) { if (providers == null) failed = true; return }
        failed = false
        providers = GenAI.providers(config).map { (name, node) ->
            val roles = node["roles"].strings() ?: emptyList()
            ProviderSummary(name, node["provider"].str() ?: "", node["model"].str() ?: "", GenAI.ROLES.filter { it in roles })
        }
    }
    // Again on coming back from a provider's screen, which may have changed or removed it.
    LaunchedEffect(serverId) { load() }

    SectionLabel(stringResource(R.string.genai_providers), Modifier.padding(top = 10.dp))
    SectionCard {
        val list = providers
        when {
            list != null -> {
                list.forEachIndexed { i, p ->
                    if (i > 0) RowDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable { nav.navigate(GenAIProviderRoute(serverId, p.name)) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOf(GenAI.providerName(p.provider), p.model).filter { it.isNotEmpty() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(p.roles.joinToString(", ") { GenAI.roleName(it) }, Modifier.widthIn(max = 180.dp),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (conn?.isAdmin != false) {
                    if (list.isNotEmpty()) RowDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable { nav.navigate(GenAIProviderRoute(serverId)) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Outlined.Add, null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.genai_add_provider), color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyLarge)
                    }
                } else if (list.isEmpty()) {
                    Text(stringResource(R.string.genai_no_provider), Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            failed -> Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_could_not_load), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { scope.launch { load() } }) { Text(stringResource(R.string.try_again)) }
            }
            else -> LoadingBox()
        }
    }
}

private data class Draft(
    val name: String = "",
    val provider: String = "openai",
    val apiKey: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val roles: List<String> = emptyList(),
    val providerOptions: String = "",
    val runtimeOptions: String = "",
)

/** One provider: which service, its key and address, the model, its roles and extra options. */
@Composable
fun GenAIProviderScreen(route: GenAIProviderRoute) {
    val nav = LocalNav.current
    val conn = AppModel.connection(route.serverId)
    val existing = route.name
    val isNew = existing == null
    val isAdmin = conn?.isAdmin ?: true
    var loaded by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf(Draft()) }
    var draft by remember { mutableStateOf(Draft()) }
    var takenRoles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var otherNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    var hasSavedKey by remember { mutableStateOf(false) }
    var keyShown by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var probing by remember { mutableStateOf(false) }
    var probeMessage by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val name = existing ?: draft.name.trim()

    suspend fun load() {
        val client = conn?.client ?: return
        val config = runCatching { client.rawConfig() }.getOrNull()
        if (config == null) { errorMessage = L(R.string.settings_could_not_load); return }
        val all = GenAI.providers(config)
        val taken = mutableMapOf<String, String>()
        for ((n, node) in all) if (n != existing) node["roles"].strings()?.forEach { taken[it] = n }
        takenRoles = taken
        otherNames = all.map { it.first }.filter { it != existing }.toSet()
        val node = existing?.let { e -> all.firstOrNull { it.first == e }?.second }
        if (node != null) {
            val roles = node["roles"].strings() ?: emptyList()
            val d = Draft(
                name = existing, provider = node["provider"].str() ?: "openai", baseUrl = node["base_url"].str() ?: "",
                model = node["model"].str() ?: "", roles = GenAI.ROLES.filter { it in roles },
                providerOptions = GenAI.optionsText(node["provider_options"]), runtimeOptions = GenAI.optionsText(node["runtime_options"]),
            )
            hasSavedKey = !node["api_key"].str().isNullOrEmpty()
            original = d; draft = d
            models = client.genaiModels()[existing] ?: emptyList()
        } else {
            val d = Draft(roles = listOf("descriptions", "chat").filter { it !in taken })
            original = d; draft = d
        }
        loaded = true
    }
    LaunchedEffect(route) { load() }

    val changes = listOf(
        original.name != draft.name, original.provider != draft.provider, draft.apiKey.isNotEmpty(), original.baseUrl != draft.baseUrl,
        original.model != draft.model, original.roles.toSet() != draft.roles.toSet(),
        original.providerOptions != draft.providerOptions, original.runtimeOptions != draft.runtimeOptions,
    ).count { it }

    fun probe() {
        val client = conn?.client ?: return
        probing = true
        val body = mutableMapOf<String, Any?>("provider" to draft.provider)
        if (existing != null) body["name"] = existing
        val key = draft.apiKey.trim()
        if (key.isNotEmpty()) body["api_key"] = key else if (hasSavedKey) body["api_key"] = GenAI.SAVED_KEY
        draft.baseUrl.trim().takeIf { it.isNotEmpty() }?.let { body["base_url"] = it }
        GenAI.parseOptions(draft.providerOptions)?.takeIf { it.isNotEmpty() }?.let { body["provider_options"] = it }
        scope.launch {
            try {
                models = client.probeGenAI(body)
                probeMessage = null
            } catch (e: FrigateException.Http) {
                models = emptyList(); probeMessage = e.detail ?: e.message
            } catch (e: Exception) {
                models = emptyList(); probeMessage = e.message
            } finally {
                probing = false
            }
        }
    }

    /** The options to send: new and changed values, and an empty value for each removed one. */
    fun diff(new: Map<String, JsonElement>, old: Map<String, JsonElement>): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        for ((k, v) in new) if (old[k]?.let(GenAI::text) != GenAI.text(v)) out[k] = v
        for (k in old.keys) if (k !in new) out[k] = ""
        return out
    }

    fun save() {
        val client = conn?.client ?: return
        val url = draft.baseUrl.trim()
        val model = draft.model.trim()
        if (isNew) {
            if (!Regex("[A-Za-z0-9_-]+").matches(name)) { errorMessage = L(R.string.genai_name_pattern); return }
            if (name in otherNames) { errorMessage = L(R.string.genai_name_taken, name); return }
        }
        if (model.isEmpty()) { errorMessage = L(R.string.genai_choose_model); return }
        val options = GenAI.parseOptions(draft.providerOptions)
        val runtime = GenAI.parseOptions(draft.runtimeOptions)
        if (options == null || runtime == null) { errorMessage = L(R.string.genai_options_format); return }
        val node = linkedMapOf<String, Any?>()
        if (isNew || draft.provider != original.provider) node["provider"] = draft.provider
        // Left empty, the saved key stays.
        draft.apiKey.trim().takeIf { it.isNotEmpty() }?.let { node["api_key"] = it }
        // An empty value removes the key from Frigate's config.
        if (if (isNew) url.isNotEmpty() else url != original.baseUrl) node["base_url"] = url
        if (isNew || model != original.model) node["model"] = model
        if (isNew || draft.roles.toSet() != original.roles.toSet()) node["roles"] = draft.roles
        diff(options, GenAI.parseOptions(original.providerOptions) ?: emptyMap()).takeIf { it.isNotEmpty() }?.let { node["provider_options"] = it }
        diff(runtime, GenAI.parseOptions(original.runtimeOptions) ?: emptyMap()).takeIf { it.isNotEmpty() }?.let { node["runtime_options"] = it }
        saving = true
        scope.launch {
            try {
                client.setConfig(mapOf("genai" to mapOf(name to node)), false, "config/genai")
                conn.refresh(reloadConfig = true)
                if (isNew) nav.popBackStack() else { draft = draft.copy(apiKey = ""); load() }
            } catch (e: Exception) {
                errorMessage = e.message
            } finally {
                saving = false
            }
        }
    }

    fun delete() {
        val client = conn?.client ?: return
        val e = existing ?: return
        deleting = true
        scope.launch {
            try {
                client.setConfig(mapOf("genai" to mapOf(e to "")), false, "config/genai")
                conn.refresh(reloadConfig = true)
                nav.popBackStack()
            } catch (ex: Exception) {
                errorMessage = ex.message
            } finally {
                deleting = false
            }
        }
    }

    ScreenScaffold(
        existing ?: stringResource(R.string.genai_new_provider),
        bottomBar = {
            AnimatedVisibility(changes > 0, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                Box(Modifier.fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                    SaveBar(changes, false, saving, false, onUndo = { draft = original; probeMessage = null }, onSave = { save() },
                        modifier = Modifier.widthIn(max = ReadableWidth).padding(horizontal = 12.dp, vertical = 12.dp))
                }
            }
        },
    ) { inner ->
        SettingsPage(inner) {
            if (!loaded) { LoadingBox(); return@SettingsPage }
            val fieldMod = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
            val plain = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
            SectionCard {
                if (isNew) {
                    OutlinedTextField(draft.name, { draft = draft.copy(name = it) }, fieldMod.padding(top = 4.dp), singleLine = true,
                        label = { Text(stringResource(R.string.genai_name)) }, placeholder = { Text("claude") }, keyboardOptions = plain)
                }
                ChoiceRow(stringResource(R.string.genai_provider), GenAI.PROVIDERS.map { it to GenAI.providerName(it) }, draft.provider,
                    { draft = draft.copy(provider = it) }, enabled = isAdmin)
                OutlinedTextField(
                    draft.apiKey, { draft = draft.copy(apiKey = it) }, fieldMod, singleLine = true, enabled = isAdmin,
                    label = { Text(stringResource(R.string.genai_api_key)) },
                    placeholder = { if (hasSavedKey) Text(stringResource(R.string.genai_saved)) },
                    visualTransformation = if (keyShown) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    trailingIcon = {
                        IconButton(onClick = { keyShown = !keyShown }) {
                            Icon(if (keyShown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                stringResource(if (keyShown) R.string.hide_password else R.string.show_password))
                        }
                    },
                )
                OutlinedTextField(draft.baseUrl, { draft = draft.copy(baseUrl = it) }, fieldMod, singleLine = true, enabled = isAdmin,
                    label = { Text(stringResource(R.string.genai_base_url)) }, placeholder = { Text(GenAI.urlExample(draft.provider)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
                OutlinedTextField(draft.model, { draft = draft.copy(model = it) }, fieldMod.padding(bottom = 8.dp), singleLine = true,
                    enabled = isAdmin, label = { Text(stringResource(R.string.genai_model)) }, placeholder = { Text("gpt-4o") },
                    keyboardOptions = plain,
                    trailingIcon = {
                        if (probing) SmallSpinner() else IconButton(onClick = ::probe, enabled = isAdmin) {
                            Icon(Icons.Outlined.Refresh, stringResource(R.string.genai_get_models), tint = MaterialTheme.colorScheme.primary)
                        }
                    })
            }
            Footnote(probeMessage ?: stringResource(R.string.genai_models_note),
                if (probeMessage != null) Palette.status.warning else MaterialTheme.colorScheme.onSurfaceVariant)

            if (models.isNotEmpty()) {
                SectionLabel(stringResource(R.string.genai_models), Modifier.padding(top = 10.dp))
                SectionCard {
                    models.forEachIndexed { i, m ->
                        if (i > 0) RowDivider()
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = isAdmin) { draft = draft.copy(model = m) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(m, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (draft.model == m) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            SectionLabel(stringResource(R.string.genai_roles), Modifier.padding(top = 10.dp))
            SectionCard {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (role in GenAI.ROLES) {
                        val on = role in draft.roles
                        FilterChip(
                            selected = on, enabled = isAdmin && (on || role !in takenRoles),
                            onClick = { draft = draft.copy(roles = if (on) draft.roles - role else GenAI.ROLES.filter { it in draft.roles || it == role }) },
                            label = { Text(GenAI.roleName(role), maxLines = 1, softWrap = false) },
                        )
                    }
                }
            }
            val taken = GenAI.ROLES.mapNotNull { r -> takenRoles[r]?.let { L(R.string.genai_role_with, GenAI.roleName(r), it) } }
            Footnote(stringResource(R.string.genai_roles_note) + if (taken.isEmpty()) "" else " " + taken.joinToString(", ") + ".")

            SectionLabel(stringResource(R.string.genai_advanced), Modifier.padding(top = 10.dp))
            SectionCard {
                val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                OutlinedTextField(draft.providerOptions, { draft = draft.copy(providerOptions = it) }, fieldMod.padding(top = 4.dp),
                    enabled = isAdmin, maxLines = 8, textStyle = mono, keyboardOptions = plain,
                    label = { Text(stringResource(R.string.genai_provider_options)) }, placeholder = { Text("context_size: 200000", style = mono) })
                OutlinedTextField(draft.runtimeOptions, { draft = draft.copy(runtimeOptions = it) }, fieldMod.padding(bottom = 8.dp),
                    enabled = isAdmin, maxLines = 8, textStyle = mono, keyboardOptions = plain,
                    label = { Text(stringResource(R.string.genai_runtime_options)) }, placeholder = { Text("temperature: 0.2", style = mono) })
            }
            Footnote(stringResource(R.string.genai_options_note))

            if (!isNew && isAdmin) {
                SectionCard(Modifier.padding(top = 16.dp)) {
                    TextButton(onClick = { confirmDelete = true }, Modifier.fillMaxWidth().padding(vertical = 2.dp), enabled = !saving && !deleting) {
                        if (deleting) SmallSpinner()
                        else Text(stringResource(R.string.genai_delete_provider), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog(stringResource(R.string.genai_delete_title, existing ?: ""), stringResource(R.string.genai_delete_message),
            stringResource(R.string.delete), onConfirm = ::delete, onDismiss = { confirmDelete = false })
    }
    errorMessage?.let { MessageDialog(stringResource(R.string.not_saved), it) { errorMessage = null } }
}
