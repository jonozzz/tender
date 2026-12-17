import Foundation
import CoreGraphics

// Frigate's motion search (0.18 and later): look for changes inside a region of one camera's
// picture over a time range. Frigate runs it as a job: start it, poll its status (which carries
// the results found so far), cancel it.

struct MotionSearchResult: Decodable, Hashable {
    let timestamp: Double
    /// Percentage of the region that changed.
    let changePercentage: Double

    enum CodingKeys: String, CodingKey {
        case timestamp
        case changePercentage = "change_percentage"
    }
}

struct MotionSearchMetrics: Decodable, Hashable {
    var segmentsScanned = 0
    var segmentsProcessed = 0
    var metadataInactiveSegments = 0
    var heatmapRoiSkipSegments = 0
    var fallbackFullRangeSegments = 0
    var framesDecoded = 0
    var wallTimeSeconds = 0.0
    var segmentsWithErrors = 0

    enum CodingKeys: String, CodingKey {
        case segmentsScanned = "segments_scanned"
        case segmentsProcessed = "segments_processed"
        case metadataInactiveSegments = "metadata_inactive_segments"
        case heatmapRoiSkipSegments = "heatmap_roi_skip_segments"
        case fallbackFullRangeSegments = "fallback_full_range_segments"
        case framesDecoded = "frames_decoded"
        case wallTimeSeconds = "wall_time_seconds"
        case segmentsWithErrors = "segments_with_errors"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        segmentsScanned = try c.decodeIfPresent(Int.self, forKey: .segmentsScanned) ?? 0
        segmentsProcessed = try c.decodeIfPresent(Int.self, forKey: .segmentsProcessed) ?? 0
        metadataInactiveSegments = try c.decodeIfPresent(Int.self, forKey: .metadataInactiveSegments) ?? 0
        heatmapRoiSkipSegments = try c.decodeIfPresent(Int.self, forKey: .heatmapRoiSkipSegments) ?? 0
        fallbackFullRangeSegments = try c.decodeIfPresent(Int.self, forKey: .fallbackFullRangeSegments) ?? 0
        framesDecoded = try c.decodeIfPresent(Int.self, forKey: .framesDecoded) ?? 0
        wallTimeSeconds = try c.decodeIfPresent(Double.self, forKey: .wallTimeSeconds) ?? 0
        segmentsWithErrors = try c.decodeIfPresent(Int.self, forKey: .segmentsWithErrors) ?? 0
    }
}

struct MotionSearchStatus: Decodable {
    /// "queued", "running", "success", "failed" or "cancelled".
    let status: String
    let message: String?
    let results: [MotionSearchResult]?
    let errorMessage: String?
    let metrics: MotionSearchMetrics?
    /// The moment of the recordings being scanned now.
    let scanningTimestamp: Double?
    /// 0…1.
    let progress: Double?

    var isActive: Bool { status == "queued" || status == "running" }

    enum CodingKeys: String, CodingKey {
        case status, message, results, metrics, progress
        case errorMessage = "error_message"
        case scanningTimestamp = "scanning_timestamp"
    }
}

/// Why a motion search did not start, in Frigate's words.
enum MotionSearchError: LocalizedError {
    case alreadyRunning
    case tooManySearches
    case failed(String)

    var errorDescription: String? {
        switch self {
        case .alreadyRunning: return L("You already have a motion search running. Wait for it to finish or cancel it.")
        case .tooManySearches: return L("Too many motion searches are running. Try again when one finishes.")
        case .failed(let message): return L("Search failed: \(message)")
        }
    }
}

extension FrigateClient {
    /// Starts a search and returns the job's id. `polygon` holds the region's corners, 0…1 across
    /// the picture, as Frigate's web UI sends them.
    func startMotionSearch(camera: String, start: Double, end: Double, polygon: [CGPoint],
                           threshold: Int, minArea: Double, parallel: Bool, maxResults: Int) async throws -> String {
        let body: [String: Any] = [
            "start_time": start,
            "end_time": end,
            "polygon_points": polygon.map { [Double($0.x), Double($0.y)] },
            "threshold": threshold,
            "min_area": minArea,
            "parallel": parallel,
            "max_results": maxResults,
        ]
        let data: Data
        do {
            data = try await post("api/\(camera)/search/motion", json: body)
        } catch FrigateError.http(409, _) {
            throw MotionSearchError.alreadyRunning
        } catch FrigateError.http(429, _) {
            throw MotionSearchError.tooManySearches
        } catch FrigateError.http(_, let detail) {
            throw MotionSearchError.failed(detail ?? L("Unknown error"))
        }
        let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        guard obj?["success"] as? Bool == true, let id = obj?["job_id"] as? String else {
            throw MotionSearchError.failed(obj?["message"] as? String ?? L("Unknown error"))
        }
        return id
    }

    func motionSearchStatus(camera: String, jobID: String) async throws -> MotionSearchStatus {
        var req = URLRequest(url: url("api/\(camera)/search/motion/\(jobID)"))
        req.timeoutInterval = 10
        // Frigate's nginx keeps API answers for a few seconds and kept handing back the job's first
        // state; its web UI skips that cache with this header.
        req.setValue("1", forHTTPHeaderField: "X-CACHE-BYPASS")
        return try JSONDecoder().decode(MotionSearchStatus.self, from: try await performPublic(req))
    }

    func cancelMotionSearch(camera: String, jobID: String) async throws {
        try await post("api/\(camera)/search/motion/\(jobID)/cancel", json: [String: Any]())
    }
}
