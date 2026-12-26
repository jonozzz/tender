package nl.wiebenieuwenhuis.tender.ui

import nl.wiebenieuwenhuis.tender.ui.live.TileCell
import nl.wiebenieuwenhuis.tender.ui.live.TileSize
import nl.wiebenieuwenhuis.tender.ui.live.TileSpan
import nl.wiebenieuwenhuis.tender.ui.live.arranged
import nl.wiebenieuwenhuis.tender.ui.live.nearestTileIndex
import org.junit.Assert.assertEquals
import org.junit.Test

class TileGridTest {
    private val one = TileSpan()
    private val large = TileSpan(2, 2)
    /** The middle of a tile, with cells of 100 by 100. */
    private fun center(c: TileCell) = (c.column + c.span.columns / 2f) * 100 to (c.row + c.span.rows / 2f) * 100

    @Test fun arrangedKeepsNewCamerasLast() {
        assertEquals(listOf("c", "a", "b", "d"), arranged(listOf("a", "b", "c", "d"), listOf("c", "gone", "a")) { it })
    }

    @Test fun sizeOfSpan() {
        TileSize.entries.forEach { assertEquals(it, TileSize.of(it.span)) }
    }

    @Test fun staysWhereItIs() {
        val spans = listOf(one, large, one, one, one)
        val cells = nl.wiebenieuwenhuis.tender.ui.live.placeTiles(spans, 3)
        spans.indices.forEach { i ->
            val (x, y) = center(cells[i])
            assertEquals(i, nearestTileIndex(i, x, y, spans, 3, ::center))
        }
    }

    @Test fun landsNearestToThePoint() {
        val spans = List(6) { one }
        // From the first place to the middle of the second row, and to the top right.
        assertEquals(4, nearestTileIndex(0, 150f, 150f, spans, 3, ::center))
        assertEquals(2, nearestTileIndex(0, 260f, 20f, spans, 3, ::center))
        // A large tile below the first row leaves no gap in it: both small tiles come first.
        assertEquals(2, nearestTileIndex(0, 100f, 200f, listOf(large, one, one, one), 2, ::center))
    }

    @Test fun answerDoesNotDependOnWhereItWas() {
        // The same point gives the same order, whichever place the large tile holds now.
        val rest = listOf("a", "b", "c", "d", "e")
        val results = (0..rest.size).map { at ->
            val names = rest.toMutableList().apply { add(at, "L") }
            val to = nearestTileIndex(at, 140f, 170f, names.map { if (it == "L") large else one }, 3, ::center)
            rest.toMutableList().apply { add(to, "L") }
        }
        assertEquals(1, results.distinct().size)
    }
}
