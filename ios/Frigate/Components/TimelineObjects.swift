import Foundation

/// An object in an event, for its own icon on a timeline. Frigate joins everything that happens
/// shortly after each other into one review item, so a car that came by halfway had no icon.
struct TimelineObject: Identifiable, Hashable {
    let id: String
    let label: String
    /// When it came into view, in detection time.
    let time: Double
    let review: ReviewItem

    /// Shorter than this is often a parked car or a branch seen for a moment.
    private static let brief = 3.0
    /// A brief object this close to another of its kind goes with that one.
    private static let near = 10.0

    /// The objects of each review item, by its id. An item whose objects are not known (not
    /// loaded yet, or no longer kept) has its labels at its start.
    static func byReview(_ reviews: [ReviewItem], events: [FrigateEvent]) -> [String: [TimelineObject]] {
        let byID = Dictionary(events.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        return Dictionary(reviews.map { ($0.id, objects(of: $0, events: ($0.data.detections ?? []).compactMap { byID[$0] })) },
                          uniquingKeysWith: { a, _ in a })
    }

    static func objects(of review: ReviewItem, events: [FrigateEvent]) -> [TimelineObject] {
        let labels = review.labels
        var out: [TimelineObject] = []
        // "dhl" on a car: the review item names the courier.
        let named = events.map { e in (event: e, label: e.subLabel.map(\.name).flatMap { labels.contains($0) ? $0 : nil } ?? e.label) }
        for (label, group) in Dictionary(grouping: named, by: \.label) {
            let sorted = group.map(\.event).sorted { $0.startTime < $1.startTime }
            let end = { (e: FrigateEvent) in e.endTime ?? .infinity }
            let long = sorted.filter { end($0) - $0.startTime >= brief }
            var lastBrief: FrigateEvent?
            for e in sorted {
                if end(e) - e.startTime < brief {
                    if long.contains(where: { $0.startTime <= end(e) + near && end($0) >= e.startTime - near }) { continue }
                    let previous = lastBrief
                    lastBrief = e
                    if let previous, e.startTime - end(previous) <= near { continue }
                }
                // A parked car that drives off was there long before the event.
                out.append(TimelineObject(id: e.id, label: label, time: max(e.startTime, review.startTime), review: review))
            }
        }
        for label in labels where !out.contains(where: { $0.label == label }) {
            out.append(TimelineObject(id: "\(review.id)-\(label)", label: label, time: review.startTime, review: review))
        }
        // The item's first label first where they start together.
        let order = Dictionary(labels.enumerated().map { ($1, $0) }, uniquingKeysWith: { a, _ in a })
        return out.sorted { ($0.time, order[$0.label] ?? .max, $0.id) < ($1.time, order[$1.label] ?? .max, $1.id) }
    }

    /// Leaves out icons closer than `spacing` seconds to the one before. Over the whole day, not
    /// what is on screen: that changed which icons showed while scrolling.
    static func spaced(_ objects: [TimelineObject], by spacing: Double) -> [TimelineObject] {
        var last = -Double.infinity
        return objects.filter { o in
            guard o.time - last >= spacing else { return false }
            last = o.time
            return true
        }
    }
}
