package nl.wiebenieuwenhuis.tender.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.app.Prefs
import java.util.Locale

// Frigate 0.19: recordings of the sub stream, notices, review descriptions on request.

// MARK: - Recording quality

/** Which recordings exist in a time range, per stream (Frigate 0.19, `/recordings/coverage`). */
data class RecordingCoverage(
    val spans: List<Span>,
    val streams: Map<String, Stream>,
    /**
     * The segments each way of playing plays, in order: "auto" (main, gaps filled with sub),
     * "main" and "sub". The player's timeline must follow the one it plays.
     */
    val timelines: Map<String, List<RecordingSegment>>?,
) {
    data class Span(val startTime: Double, val endTime: Double, val streams: List<String>)
    data class Stream(val videoCodec: String?, val audioCodec: String?, val audioRate: Double?, val hasAudio: Boolean?, val bitrate: Double?)

    /** Spans with only the low quality stream (the main recordings are gone, or were never made). */
    val subOnly: List<Span> get() = spans.filter { "main" !in it.streams }
    val hasSub: Boolean get() = spans.any { "sub" in it.streams }

    /** "H.265 · AAC 16 kHz", "H.264 · No audio": what a stream holds, as Frigate's quality menu shows. */
    fun summary(stream: String): String? {
        val s = streams[stream] ?: return null
        val video = s.videoCodec?.let { c ->
            when (c.lowercase()) { "hevc", "h265" -> "H.265"; "h264" -> "H.264"; else -> c.uppercase() }
        }
        var audio = L(R.string.playback_no_audio)
        if (s.hasAudio == true) {
            val codec = s.audioCodec?.uppercase()
            val rate = s.audioRate?.let { if (it >= 1000) it / 1000 else it }?.let {
                if (it % 1.0 == 0.0) String.format(Locale.getDefault(), "%.0f", it) else String.format(Locale.getDefault(), "%.1f", it)
            }
            audio = when {
                codec != null && rate != null -> L(R.string.playback_audio_codec_rate, codec, rate)
                rate != null -> L(R.string.playback_audio_rate, rate)
                codec != null -> codec
                else -> L(R.string.playback_audio)
            }
        }
        return listOfNotNull(video, audio).joinToString(" · ")
    }

    companion object {
        fun from(e: JsonElement): RecordingCoverage {
            val spans = e["spans"].arr()?.mapNotNull { s ->
                Span(s["start_time"].dbl() ?: return@mapNotNull null, s["end_time"].dbl() ?: return@mapNotNull null,
                    s["streams"].strings() ?: emptyList())
            } ?: emptyList()
            val streams = e["streams"].obj()?.mapValues { (_, v) ->
                Stream(v["video_codec"].str(), v["audio_codec"].str(), v["audio_rate"].dbl(), v["has_audio"].bool(), v["bitrate"].dbl())
            } ?: emptyMap()
            val timelines = e["timelines"].obj()?.mapValues { (_, v) ->
                (v as? JsonArray)?.mapNotNull(RecordingSegment::from) ?: emptyList()
            }
            return RecordingCoverage(spans, streams, timelines)
        }
    }
}

/** How recordings play when a camera records its sub stream too, as in Frigate's History. */
enum class RecordingQuality(val raw: String) {
    /** The main stream, with the sub stream where main is gone; low quality when the connection cannot keep up. */
    Auto("auto"),
    /** Only the main stream. */
    Main("main"),
    /** Only the sub stream. */
    Sub("sub");

    val title: String
        get() = L(when (this) { Auto -> R.string.quality_auto; Main -> R.string.quality_original; Sub -> R.string.quality_low })

    companion object {
        /** The chosen quality, for every camera (Frigate keeps one choice too). */
        var current: RecordingQuality
            get() = entries.firstOrNull { it.raw == Prefs.string("recordingQuality") } ?: Auto
            set(value) { Prefs.setString("recordingQuality", value.raw) }
    }
}

/** Which recordings exist per stream, with the segments each way of playing plays. */
suspend fun FrigateClient.recordingCoverage(camera: String, after: Double, before: Double): RecordingCoverage =
    RecordingCoverage.from(json("api/$camera/recordings/coverage",
        mapOf("after" to after.toString(), "before" to before.toString(), "timelines" to "true")))

// MARK: - Review descriptions on request

/** Asks GenAI to describe a finished review item (admins); the description arrives later in the item's metadata. */
suspend fun FrigateClient.requestReviewDescription(id: String) {
    send("PUT", "api/review/$id/regenerate_description", null)
}

/**
 * A GenAI provider that writes review descriptions is set up, with room for the frames
 * (Frigate's web UI asks for a context of at least 32,000 tokens).
 */
suspend fun FrigateClient.describesReviewsOnRequest(): Boolean =
    runCatching { (json("api/genai/roles")["descriptions"]["context_size"].int() ?: 0) >= 32000 }.getOrDefault(false)

// MARK: - Notices (admins)

/** Something Frigate noticed that needs attention (Frigate 0.19's System › Health › Notices). */
data class FrigateNotice(
    val id: String,
    val kind: String,
    val severity: String,
    val category: String?,
    /** The camera, for camera notices. */
    val scope: String?,
    val params: Map<String, JsonElement>,
    val firstSeen: Double,
    val lastSeen: Double,
    val count: Int,
    /** Can be hidden until it happens again; otherwise only muted for good. */
    val acknowledgeable: Boolean,
    val acknowledgedAt: Double?,
    val mutedAt: Double?,
) {
    val isHidden: Boolean get() = acknowledgedAt != null || mutedAt != null

    private fun param(key: String): String {
        val p = params[key] as? JsonPrimitive ?: return "?"
        if (p.isNull()) return "?"
        if (p.isString) return p.content
        p.booleanOrNull?.let { return it.toString() }
        val n = p.content.toDoubleOrNull() ?: return p.content
        return if (n % 1.0 == 0.0) n.toLong().toString() else String.format(Locale.getDefault(), "%.1f", n)
    }

    /** Frigate's wording for the notice; null for kinds this app does not know, which are left out as Frigate's web UI does. */
    val text: String?
        get() = when (kind) {
            "detector_stuck" -> L(R.string.notice_detector_stuck, param("detector"))
            "model_download_failed" -> L(R.string.notice_model_download_failed, param("file"), param("model"), param("error"))
            "skipped_detections" -> L(R.string.notice_skipped_detections, param("pct"))
            "ffmpeg_high_cpu" -> L(R.string.notice_ffmpeg_high_cpu, param("cpu"))
            "detect_high_cpu" -> L(R.string.notice_detect_high_cpu, param("cpu"))
            "shm_too_low" -> L(R.string.notice_shm_too_low, param("total"), param("min"))
            "object_processing_behind" -> L(R.string.notice_object_processing_behind)
            "failed_login" -> L(if (count == 1) R.string.notice_failed_login else R.string.notice_failed_logins, param("user"))
            "update_available" -> L(R.string.notice_update_available, param("version"))
            "analytics_prompt" -> L(R.string.notice_analytics_prompt)
            else -> null
        }

    companion object {
        fun from(e: JsonElement): FrigateNotice? {
            val o = e.obj() ?: return null
            return FrigateNotice(
                id = o["id"].str() ?: return null,
                kind = o["kind"].str() ?: return null,
                severity = o["severity"].str() ?: "info",
                category = o["category"].str(),
                scope = o["scope"].str(),
                params = o["params"].obj() ?: emptyMap(),
                firstSeen = o["first_seen"].dbl() ?: 0.0,
                lastSeen = o["last_seen"].dbl() ?: o["first_seen"].dbl() ?: 0.0,
                count = o["count"].int() ?: 1,
                acknowledgeable = o["acknowledgeable"].bool() ?: false,
                acknowledgedAt = o["acknowledged_at"].dbl(),
                mutedAt = o["muted_at"].dbl(),
            )
        }

        fun list(e: JsonElement?): List<FrigateNotice>? = (e as? JsonArray)?.mapNotNull(::from)
    }
}

/** Active notices, errors first; with `hidden`, also the acknowledged and muted ones. */
suspend fun FrigateClient.notices(hidden: Boolean = false): List<FrigateNotice> =
    FrigateNotice.list(json("api/notices", if (hidden) mapOf("include_hidden" to "true") else emptyMap())) ?: emptyList()

/** Hides a notice until it happens again. */
suspend fun FrigateClient.acknowledgeNotice(id: String) =
    noticeAction("acknowledge", id) { post("api/notices/$id/acknowledge", emptyMap<String, Any>()) }
/** Hides a notice for good. */
suspend fun FrigateClient.muteNotice(id: String) =
    noticeAction("mute", id) { post("api/notices/$id/mute", emptyMap<String, Any>()) }
/** Shows a hidden notice again. */
suspend fun FrigateClient.unhideNotice(id: String) =
    noticeAction("unhide", id) { send("DELETE", "api/notices/$id/hidden", null) }

/**
 * Frigate takes the notice id in the body since December 2026: in the path, nginx mangled ids
 * with a colon, slashes or dots (failed logins, zmq detectors). Builds from before only know the
 * path form, so on their "route not found" the app falls back to it.
 */
private suspend fun FrigateClient.noticeAction(action: String, id: String, legacy: suspend () -> ByteArray) {
    try {
        post("api/notices/$action", mapOf("id" to id))
    } catch (e: FrigateException.Http) {
        if (e.code != 404 || e.detail != "Not Found") throw e
        legacy()
    }
}

// MARK: - Telemetry

/** What the next usage report holds, pretty-printed, exactly as Frigate would send it. */
suspend fun FrigateClient.analyticsPreview(): String {
    val e = json("api/analytics/preview")
    return PrettyJson.encodeToString(JsonElement.serializer(), e.sorted())
}

private val PrettyJson = kotlinx.serialization.json.Json { prettyPrint = true }

/** The same JSON with object keys in order, as the iOS app shows it. */
private fun JsonElement.sorted(): JsonElement = when (this) {
    is kotlinx.serialization.json.JsonObject -> kotlinx.serialization.json.JsonObject(entries.sortedBy { it.key }.associate { it.key to it.value.sorted() })
    is JsonArray -> JsonArray(map { it.sorted() })
    else -> this
}
