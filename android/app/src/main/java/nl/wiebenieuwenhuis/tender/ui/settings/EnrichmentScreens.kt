package nl.wiebenieuwenhuis.tender.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.FlutterDash
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.L
import nl.wiebenieuwenhuis.tender.api.bool
import nl.wiebenieuwenhuis.tender.api.get
import nl.wiebenieuwenhuis.tender.api.strings
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.components.MessageDialog
import nl.wiebenieuwenhuis.tender.ui.components.ScreenScaffold
import nl.wiebenieuwenhuis.tender.ui.components.SectionCard
import nl.wiebenieuwenhuis.tender.ui.components.SectionLabel

// The enrichments as Frigate's web interface has them under Settings → Enrichments: semantic search,
// face and plate recognition, audio transcription and bird classification, each a top-level section.
// Face and plate recognition and audio transcription also have a few settings per camera.
object EnrichmentSections {
    /** The model sizes Frigate offers for its own models. */
    private val modelSize get() = FieldKind.Choice(listOf("small" to L(R.string.enrich_small), "large" to L(R.string.enrich_large)))

    /** GenAI providers with this role, offered next to Frigate's own models (Frigate 0.18+). */
    private fun providers(config: JsonObject, role: String) =
        GenAI.providers(config).filter { (_, node) -> node["roles"].strings()?.contains(role) == true }.map { (name, _) -> name to name }

    private fun score(path: String, title: String, value: Double, footer: String? = null) =
        ConfigField(path, title, FieldKind.Number("score", 0.05, 0.05, 1.0), footer = footer, defaultNumber = value)

    /** While the section's own switch is on. */
    private val on: (Map<String, ConfigValue>) -> Boolean = { (it["enabled"] as? ConfigValue.B)?.value == true }

    fun title(section: String): String = when (section) {
        "semantic_search" -> L(R.string.settings_semantic_search)
        "face_recognition" -> L(R.string.settings_face_recognition)
        "lpr" -> L(R.string.settings_lpr)
        "audio_transcription" -> L(R.string.enrich_audio_transcription)
        else -> L(R.string.enrich_birds_title)
    }

    fun spec(section: String, camera: String?): FormSpec = when (section) {
        "semantic_search" -> FormSpec(title(section), L(R.string.enrich_semantic_intro)) { config ->
            listOf(
                ConfigGroup(fields = listOf(ConfigField("enabled", title(section), FieldKind.Toggle, restart = true))),
                ConfigGroup(L(R.string.genai_model), listOf(
                    ConfigField("model", L(R.string.genai_model),
                        FieldKind.Choice(listOf("jinav1" to "Jina CLIP v1", "jinav2" to "Jina CLIP v2") + providers(config, "embeddings")),
                        footer = L(R.string.enrich_model_footer), restart = true, defaultText = "jinav1"),
                    ConfigField("model_size", L(R.string.enrich_model_size), modelSize,
                        footer = L(R.string.enrich_size_footer), restart = true, defaultText = "small"),
                ), on),
            )
        }
        "face_recognition" -> FormSpec(title(section), if (camera == null) L(R.string.enrich_face_intro) else null) { _ ->
            val enabled = ConfigField("enabled", title(section), FieldKind.Toggle, restart = camera == null)
            val minArea = ConfigField("min_area", L(R.string.enrich_min_face_area), FieldKind.Number("px", 50.0, 0.0, 100_000.0),
                footer = if (camera == null) null else L(R.string.enrich_min_face_area_footer), defaultNumber = 750.0)
            if (camera != null) listOf(ConfigGroup(fields = listOf(enabled, minArea))) else listOf(
                ConfigGroup(fields = listOf(enabled)),
                ConfigGroup(L(R.string.genai_model), listOf(
                    ConfigField("model_size", L(R.string.enrich_model_size), modelSize,
                        footer = L(R.string.enrich_size_footer), restart = true, defaultText = "small"),
                ), on),
                ConfigGroup(L(R.string.enrich_recognition), listOf(
                    score("unknown_score", L(R.string.enrich_unknown_threshold), 0.8, footer = L(R.string.enrich_unknown_footer)),
                    score("detection_threshold", L(R.string.enrich_detection_threshold), 0.7),
                    score("recognition_threshold", L(R.string.enrich_recognition_threshold), 0.9),
                    minArea,
                    ConfigField("min_faces", L(R.string.enrich_min_faces), FieldKind.Number("", 1.0, 1.0, 6.0),
                        footer = L(R.string.enrich_min_faces_footer), defaultNumber = 1.0),
                    ConfigField("save_attempts", L(R.string.enrich_save_attempts), FieldKind.Number("", 10.0, 0.0, 1000.0),
                        footer = L(R.string.enrich_save_attempts_footer), defaultNumber = 200.0),
                    ConfigField("blur_confidence_filter", L(R.string.enrich_blur_filter), FieldKind.Toggle,
                        footer = L(R.string.enrich_blur_footer), defaultBool = true),
                ), on),
            )
        }
        "lpr" -> FormSpec(title(section), if (camera == null) L(R.string.enrich_lpr_intro) else null) { _ ->
            val enabled = ConfigField("enabled", title(section), FieldKind.Toggle)
            val minArea = ConfigField("min_area", L(R.string.enrich_min_plate_area), FieldKind.Number("px", 100.0, 0.0, 100_000.0), defaultNumber = 1000.0)
            // Global, Frigate loads the enhancement at start; per camera it applies at once.
            val enhancement = ConfigField("enhancement", L(R.string.enrich_enhancement), FieldKind.Number("", 1.0, 0.0, 10.0),
                footer = L(R.string.enrich_enhancement_footer), restart = camera == null, defaultNumber = 0.0)
            if (camera != null) listOf(ConfigGroup(fields = listOf(enabled, minArea, enhancement))) else listOf(
                ConfigGroup(fields = listOf(enabled)),
                ConfigGroup(L(R.string.genai_model), listOf(
                    ConfigField("model_size", L(R.string.enrich_model_size), modelSize,
                        footer = L(R.string.enrich_lpr_size_footer), restart = true, defaultText = "small"),
                ), on),
                ConfigGroup(L(R.string.enrich_recognition), listOf(
                    score("detection_threshold", L(R.string.enrich_detection_threshold), 0.7),
                    minArea,
                    score("recognition_threshold", L(R.string.enrich_recognition_threshold), 0.9, footer = L(R.string.enrich_plate_thresholds_footer)),
                    ConfigField("min_plate_length", L(R.string.enrich_min_plate_length), FieldKind.Number("", 1.0, 1.0, 15.0), defaultNumber = 4.0),
                    ConfigField("format", L(R.string.enrich_format), FieldKind.Text(L(R.string.enrich_any)), footer = L(R.string.enrich_format_footer)),
                    ConfigField("match_distance", L(R.string.enrich_match_distance), FieldKind.Number("", 1.0, 0.0, 5.0),
                        footer = L(R.string.enrich_match_distance_footer), defaultNumber = 1.0),
                    enhancement,
                    ConfigField("debug_save_plates", L(R.string.enrich_debug_plates), FieldKind.Toggle, footer = L(R.string.enrich_debug_plates_footer)),
                ), on),
            )
        }
        "audio_transcription" -> FormSpec(title(section), if (camera == null) L(R.string.enrich_transcription_intro) else null) { config ->
            val enabled = ConfigField("enabled", title(section), FieldKind.Toggle, restart = camera == null)
            if (camera != null) return@FormSpec listOf(ConfigGroup(fields = listOf(enabled)))
            // Picking a GenAI provider for transcription came with Frigate 0.18.
            val model = if (config["audio_transcription"]["model"] == null) emptyList() else listOf(
                ConfigField("model", L(R.string.genai_model), FieldKind.Choice(listOf("whisper" to "Whisper") + providers(config, "transcribe")),
                    footer = L(R.string.enrich_whisper_footer), restart = true, defaultText = "whisper"),
            )
            listOf(
                ConfigGroup(fields = listOf(enabled)),
                ConfigGroup(L(R.string.genai_model), model + listOf(
                    ConfigField("language", L(R.string.enrich_language), FieldKind.Text("auto"),
                        footer = L(R.string.enrich_language_footer), restart = true, defaultText = "auto"),
                    ConfigField("device", L(R.string.enrich_device), FieldKind.Choice(listOf("CPU" to "CPU", "GPU" to "GPU")),
                        footer = L(R.string.enrich_gpu_footer), restart = true, defaultText = "CPU"),
                    ConfigField("model_size", L(R.string.enrich_model_size), modelSize, restart = true, defaultText = "small"),
                ), on),
            )
        }
        else -> FormSpec(title(section), L(R.string.enrich_birds_intro)) { _ ->
            listOf(ConfigGroup(fields = listOf(
                ConfigField("bird.enabled", title(section), FieldKind.Toggle, restart = true),
                ConfigField("bird.threshold", L(R.string.settings_min_score), FieldKind.Number("score", 0.05, 0.05, 1.0),
                    defaultNumber = 0.9, shownWhen = "bird.enabled"),
            )))
        }
    }
}

/** One screen with a row per enrichment, each opening its form. */
@Composable
fun EnrichmentsScreen(route: EnrichmentsRoute) {
    val nav = LocalNav.current
    var config by remember { mutableStateOf<JsonObject?>(null) }
    // Again on coming back from a form, so the rows show what was just saved.
    LaunchedEffect(route) { config = runCatching { AppModel.connection(route.serverId)?.client?.rawConfig() }.getOrNull() }
    fun state(node: kotlinx.serialization.json.JsonElement?): String =
        node["enabled"].bool()?.let { L(if (it) R.string.settings_on else R.string.settings_off) } ?: ""
    ScreenScaffold(stringResource(R.string.settings_enrichments)) { inner ->
        SettingsPage(inner) {
            Text(stringResource(R.string.settings_enrichments_intro), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val c = config
            val rows = buildList {
                add(Triple(Icons.Outlined.Search, "semantic_search", c["semantic_search"]))
                add(Triple(Icons.Outlined.Face, "face_recognition", c["face_recognition"]))
                add(Triple(Icons.Outlined.Pin, "lpr", c["lpr"]))
                // Audio transcription came with Frigate 0.17, bird classification with 0.16.
                c["audio_transcription"]?.let { add(Triple(Icons.Outlined.RecordVoiceOver, "audio_transcription", it)) }
                c["classification"]["bird"]?.let { add(Triple(Icons.Outlined.FlutterDash, "classification", it)) }
            }
            SectionCard {
                rows.forEachIndexed { i, (icon, section, node) ->
                    if (i > 0) RowDivider()
                    SettingsRow(icon, EnrichmentSections.title(section), state(node)) { nav.navigate(ConfigSectionRoute(route.serverId, section)) }
                }
            }
        }
    }
}

/** Frigate's "Reindex now": builds the embeddings of every tracked object again, in the background. */
@Composable
fun ReindexCard(serverId: String) {
    val conn = AppModel.connection(serverId) ?: return
    if (conn.config?.semanticSearch != true || !conn.isAdmin) return
    var confirming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    SectionLabel(stringResource(R.string.enrich_reindex), Modifier.padding(top = 10.dp))
    SectionCard {
        SettingsRow(Icons.Outlined.Refresh, stringResource(R.string.enrich_reindex_now), chevron = false, pending = busy) { confirming = true }
    }
    Footnote(stringResource(R.string.enrich_reindex_footer))
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(stringResource(R.string.enrich_reindex_confirm)) },
        text = { Text(stringResource(R.string.enrich_reindex_confirm_message)) },
        dismissButton = { TextButton({ confirming = false }) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            TextButton({
                confirming = false
                busy = true
                scope.launch {
                    message = try {
                        conn.client?.reindex()
                        L(R.string.enrich_reindex_started)
                    } catch (e: Exception) {
                        e.message ?: e.toString()
                    } finally {
                        busy = false
                    }
                }
            }) { Text(stringResource(R.string.enrich_reindex)) }
        },
    )
    message?.let { MessageDialog(stringResource(R.string.enrich_reindex), it) { message = null } }
}
