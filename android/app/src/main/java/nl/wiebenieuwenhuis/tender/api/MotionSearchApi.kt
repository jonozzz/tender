package nl.wiebenieuwenhuis.tender.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import nl.wiebenieuwenhuis.tender.R
import okhttp3.Request

// Frigate's motion search (0.18 and later), as MotionSearchAPI.swift: look for changes inside a
// region of one camera's picture over a time range. Frigate runs it as a job: start it, poll its
// status (which carries the results found so far), cancel it.

data class MotionSearchResult(val timestamp: Double, val changePercentage: Double)

data class MotionSearchMetrics(
    val segmentsScanned: Int = 0,
    val segmentsProcessed: Int = 0,
    val metadataInactiveSegments: Int = 0,
    val heatmapRoiSkipSegments: Int = 0,
    val fallbackFullRangeSegments: Int = 0,
    val framesDecoded: Int = 0,
    val wallTimeSeconds: Double = 0.0,
    val segmentsWithErrors: Int = 0,
) {
    companion object {
        fun from(e: JsonElement?): MotionSearchMetrics? {
            if (e.obj() == null) return null
            return MotionSearchMetrics(
                segmentsScanned = e["segments_scanned"].int() ?: 0,
                segmentsProcessed = e["segments_processed"].int() ?: 0,
                metadataInactiveSegments = e["metadata_inactive_segments"].int() ?: 0,
                heatmapRoiSkipSegments = e["heatmap_roi_skip_segments"].int() ?: 0,
                fallbackFullRangeSegments = e["fallback_full_range_segments"].int() ?: 0,
                framesDecoded = e["frames_decoded"].int() ?: 0,
                wallTimeSeconds = e["wall_time_seconds"].dbl() ?: 0.0,
                segmentsWithErrors = e["segments_with_errors"].int() ?: 0,
            )
        }
    }
}

data class MotionSearchStatus(
    /** "queued", "running", "success", "failed" or "cancelled". */
    val status: String,
    val message: String?,
    val results: List<MotionSearchResult>?,
    val errorMessage: String?,
    val metrics: MotionSearchMetrics?,
    /** The moment of the recordings being scanned now. */
    val scanningTimestamp: Double?,
    /** 0…1. */
    val progress: Double?,
) {
    val isActive: Boolean get() = status == "queued" || status == "running"

    companion object {
        fun from(e: JsonElement): MotionSearchStatus = MotionSearchStatus(
            status = e["status"].str() ?: "running",
            message = e["message"].str(),
            results = e["results"].arr()?.mapNotNull { r ->
                MotionSearchResult(r["timestamp"].dbl() ?: return@mapNotNull null, r["change_percentage"].dbl() ?: 0.0)
            },
            errorMessage = e["error_message"].str(),
            metrics = MotionSearchMetrics.from(e["metrics"]),
            scanningTimestamp = e["scanning_timestamp"].dbl(),
            progress = e["progress"].dbl(),
        )
    }
}

/** Why a motion search did not start, in Frigate's words. */
class MotionSearchException(message: String) : Exception(message)

/** Starts a search and returns the job's id. `polygon`: the region's corners, 0…1 across the picture. */
suspend fun FrigateClient.startMotionSearch(
    camera: String, start: Double, end: Double, polygon: List<Pair<Float, Float>>,
    threshold: Int, minArea: Double, parallel: Boolean, maxResults: Int,
): String {
    val body = mapOf(
        "start_time" to start,
        "end_time" to end,
        "polygon_points" to polygon.map { listOf(it.first.toDouble(), it.second.toDouble()) },
        "threshold" to threshold,
        "min_area" to minArea,
        "parallel" to parallel,
        "max_results" to maxResults,
    )
    val bytes = try {
        post("api/$camera/search/motion", body)
    } catch (e: FrigateException.Http) {
        throw MotionSearchException(when (e.code) {
            409 -> L(R.string.motion_search_already_running)
            429 -> L(R.string.motion_search_too_many)
            else -> L(R.string.motion_search_failed, e.detail ?: L(R.string.motion_search_unknown_error))
        })
    }
    val obj = runCatching { FrigateJson.parseToJsonElement(bytes.decodeToString()) }.getOrNull()
    val id = obj["job_id"].str()
    if (obj["success"].bool() != true || id == null) {
        throw MotionSearchException(L(R.string.motion_search_failed, obj["message"].str() ?: L(R.string.motion_search_unknown_error)))
    }
    return id
}

suspend fun FrigateClient.motionSearchStatus(camera: String, jobId: String): MotionSearchStatus {
    val req = Request.Builder().url(url("api/$camera/search/motion/$jobId"))
        .header("Cache-Control", "no-cache")
        // Frigate's nginx keeps API answers for a few seconds and kept handing back the job's first
        // state; its web UI skips that cache with this header.
        .header("X-CACHE-BYPASS", "1")
        .build()
    val bytes = perform(req, timeoutSeconds = 10)
    return withContext(Dispatchers.Default) { MotionSearchStatus.from(FrigateJson.parseToJsonElement(bytes.decodeToString())) }
}

suspend fun FrigateClient.cancelMotionSearch(camera: String, jobId: String) {
    post("api/$camera/search/motion/$jobId/cancel", emptyMap<String, Any>())
}
