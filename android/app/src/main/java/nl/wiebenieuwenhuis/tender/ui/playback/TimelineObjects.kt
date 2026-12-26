package nl.wiebenieuwenhuis.tender.ui.playback

import nl.wiebenieuwenhuis.tender.api.FrigateEvent
import nl.wiebenieuwenhuis.tender.api.ReviewItem
import kotlin.math.max

/**
 * An object in an event, for its own icon on a timeline. Frigate joins everything that happens
 * shortly after each other into one review item, so a car that came by halfway had no icon.
 * `time`: when it came into view, in detection time.
 */
data class TimelineObject(val id: String, val label: String, val time: Double, val review: ReviewItem) {
    companion object {
        /** Shorter than this is often a parked car or a branch seen for a moment. */
        private const val BRIEF = 3.0
        /** A brief object this close to another of its kind goes with that one. */
        private const val NEAR = 10.0

        /**
         * The objects of each review item, by its id. An item whose objects are not known (not
         * loaded yet, or no longer kept) has its labels at its start.
         */
        fun byReview(reviews: List<ReviewItem>, events: List<FrigateEvent>): Map<String, List<TimelineObject>> {
            val byId = events.associateBy { it.id }
            return reviews.associate { r -> r.id to objectsOf(r, r.detections.mapNotNull(byId::get)) }
        }

        fun objectsOf(review: ReviewItem, events: List<FrigateEvent>): List<TimelineObject> {
            val labels = review.labels
            val out = ArrayList<TimelineObject>()
            fun end(e: FrigateEvent) = e.endTime ?: Double.POSITIVE_INFINITY
            // "dhl" on a car: the review item names the courier.
            for ((label, group) in events.groupBy { e -> e.subLabel?.takeIf { it in labels } ?: e.label }) {
                val sorted = group.sortedBy { it.startTime }
                val long = sorted.filter { end(it) - it.startTime >= BRIEF }
                var lastBrief: FrigateEvent? = null
                for (e in sorted) {
                    if (end(e) - e.startTime < BRIEF) {
                        if (long.any { it.startTime <= end(e) + NEAR && end(it) >= e.startTime - NEAR }) continue
                        val previous = lastBrief
                        lastBrief = e
                        if (previous != null && e.startTime - end(previous) <= NEAR) continue
                    }
                    // A parked car that drives off was there long before the event.
                    out.add(TimelineObject(e.id, label, max(e.startTime, review.startTime), review))
                }
            }
            for (label in labels) if (out.none { it.label == label }) {
                out.add(TimelineObject("${review.id}-$label", label, review.startTime, review))
            }
            // The item's first label first where they start together.
            return out.sortedWith(compareBy({ it.time }, { o -> labels.indexOf(o.label).let { if (it < 0) Int.MAX_VALUE else it } }, { it.id }))
        }

        /**
         * Leaves out icons closer than `spacing` seconds to the one before. Over the whole day,
         * not what is on screen: that changed which icons showed while scrolling.
         */
        fun spaced(objects: List<TimelineObject>, spacing: Double): List<TimelineObject> {
            var last = Double.NEGATIVE_INFINITY
            return objects.filter { o -> (o.time - last >= spacing).also { if (it) last = o.time } }
        }
    }
}
