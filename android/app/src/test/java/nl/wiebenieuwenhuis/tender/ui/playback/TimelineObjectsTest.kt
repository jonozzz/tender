package nl.wiebenieuwenhuis.tender.ui.playback

import kotlinx.serialization.json.Json
import nl.wiebenieuwenhuis.tender.api.FrigateEvent
import nl.wiebenieuwenhuis.tender.api.ReviewItem
import nl.wiebenieuwenhuis.tender.api.Severity
import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineObjectsTest {
    private fun review(objects: List<String>, ids: List<String>, start: Double = 100.0) = ReviewItem(
        id = "r", camera = "gate", startTime = start, endTime = 200.0, severity = Severity.Detection,
        thumbPath = null, detections = ids, objects = objects, subLabels = emptyList(),
        zones = emptyList(), audio = emptyList(), thumbTime = null, metadata = null, hasBeenReviewed = false,
    )

    private fun event(id: String, label: String, start: Double, end: Double?, sub: String? = null): FrigateEvent =
        FrigateEvent.from(Json.parseToJsonElement(
            """{"id":"$id","camera":"gate","label":"$label","start_time":$start,"end_time":$end,"sub_label":${sub?.let { "\"$it\"" }}}"""))!!

    private fun moments(r: ReviewItem, vararg events: FrigateEvent) =
        TimelineObject.byReview(listOf(r), events.toList())["r"]!!.map { it.label to it.time }

    /** Parked cars seen for two seconds go with the car that drove in ten seconds later. */
    @Test fun everyObjectHasItsOwnMoment() {
        val r = review(listOf("car", "person"), listOf("a", "b", "c", "d", "e", "f"))
        assertEquals(
            listOf("car" to 100.0, "person" to 114.0, "person" to 128.0, "car" to 142.0),
            moments(r, event("a", "car", 99.5, 117.0), event("b", "person", 114.0, 132.0), event("c", "person", 128.0, 144.0),
                event("d", "car", 132.0, 134.0), event("e", "car", 140.0, 141.0), event("f", "car", 142.0, 158.0),
                event("other", "car", 150.0, 160.0)),
        )
    }

    @Test fun briefObjectsAloneStayOnce() {
        val r = review(listOf("car"), listOf("a", "b", "c"))
        assertEquals(listOf("car" to 100.0, "car" to 150.0),
            moments(r, event("a", "car", 100.0, 101.0), event("b", "car", 105.0, 106.0), event("c", "car", 150.0, 151.0)))
    }

    /** Not loaded, or a car parked since yesterday: the item's labels at its start. */
    @Test fun unknownObjectsShowAtTheStart() {
        val r = review(listOf("car", "person-verified"), listOf("a", "b"))
        assertEquals(listOf("car" to 100.0, "person" to 100.0), moments(r))
        assertEquals(listOf("car" to 100.0, "person" to 120.0), moments(r, event("b", "person", 120.0, null)))
        assertEquals(listOf("car" to 100.0, "person" to 120.0), moments(r, event("a", "car", 5.0, 130.0), event("b", "person", 120.0, 130.0)))
    }

    @Test fun courierKeepsItsName() {
        val r = review(listOf("dhl"), listOf("a"))
        assertEquals(listOf("dhl" to 110.0), moments(r, event("a", "car", 110.0, 130.0, "dhl")))
    }

    @Test fun iconsKeepTheirDistance() {
        val r = review(listOf("car"), emptyList())
        val all = listOf(0.0, 5.0, 10.0, 12.0, 30.0).map { TimelineObject("$it", "car", it, r) }
        assertEquals(listOf(0.0, 10.0, 30.0), TimelineObject.spaced(all, 8.0).map { it.time })
    }
}
