package nl.wiebenieuwenhuis.tender.ui.live

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.wiebenieuwenhuis.tender.api.CameraConfig

/** A tile's size in grid cells, as Frigate's dashboard (LiveDashboardView) shapes its cameras:
 *  wider than 2:1 takes two columns, standing (narrower than 1:1) two rows, the rest one 16:9 cell. */
data class TileSpan(val columns: Int = 1, val rows: Int = 1)

/** A size chosen for one camera's tile in Live, like resizing a camera on Frigate's dashboard; without one a
 *  tile takes the camera's shape (whole picture) or one cell. `raw` matches the iOS app. */
enum class TileSize(val raw: String, val span: TileSpan, val title: Int) {
    Small("small", TileSpan(), nl.wiebenieuwenhuis.tender.R.string.tile_size_small),
    Wide("wide", TileSpan(columns = 2), nl.wiebenieuwenhuis.tender.R.string.tile_size_wide),
    Tall("tall", TileSpan(rows = 2), nl.wiebenieuwenhuis.tender.R.string.tile_size_tall),
    Large("large", TileSpan(columns = 2, rows = 2), nl.wiebenieuwenhuis.tender.R.string.tile_size_large);

    companion object {
        /** The size with this shape. */
        fun of(span: TileSpan) = entries.first { it.span == TileSpan(minOf(span.columns, 2), minOf(span.rows, 2)) }
    }
}

val CameraConfig.tileSpan: TileSpan
    get() = when {
        aspectRatio > 2f -> TileSpan(columns = 2)
        aspectRatio < 1f -> TileSpan(rows = 2)
        else -> TileSpan()
    }

/** Where a tile sits in the grid, in cells. */
data class TileCell(val row: Int, val column: Int, val span: TileSpan)

/** Places tiles in order the way a CSS grid does (row by row, never going back): each tile in the
 *  first free spot after the previous one where all its cells are free. */
fun placeTiles(spans: List<TileSpan>, columns: Int): List<TileCell> {
    val taken = HashSet<Pair<Int, Int>>()
    var row = 0
    var column = 0
    return spans.map { wanted ->
        val span = TileSpan(minOf(wanted.columns, columns), wanted.rows)
        while (true) {
            if (column + span.columns > columns) { row++; column = 0; continue }
            val free = (0 until span.rows).all { r -> (0 until span.columns).all { c -> (row + r to column + c) !in taken } }
            if (free) break
            column++
        }
        for (r in 0 until span.rows) for (c in 0 until span.columns) taken += row + r to column + c
        TileCell(row, column, span).also { column += span.columns }
    }
}

/** Where in the order the tile at `moving` belongs for it to land nearest to (`x`, `y`), its middle while it is
 *  dragged. Worked out from every place it could take, so the answer depends only on the point and tiles of
 *  different sizes do not jump back and forth. A wide tile can land on one spot from several places in the order:
 *  the last of them, so the tiles before it fill the gap next to it. */
fun nearestTileIndex(moving: Int, x: Float, y: Float, spans: List<TileSpan>, columns: Int, center: (TileCell) -> Pair<Float, Float>): Int {
    val rest = spans.toMutableList()
    val span = rest.removeAt(moving)
    fun distance(index: Int): Float {
        val (cx, cy) = center(placeTiles(rest.toMutableList().apply { add(index, span) }, columns)[index])
        return kotlin.math.hypot(cx - x, cy - y)
    }
    val distances = (0..rest.size).map(::distance)
    val nearest = distances.min()
    return distances.indexOfLast { it < nearest + 0.5f }
}

/** `items` in the order of `names`; those not in it (a new camera) come last, as they were. */
fun <T> arranged(items: List<T>, names: List<String>, name: (T) -> String): List<T> {
    val place = names.withIndex().associate { it.value to it.index }
    return items.sortedBy { place[name(it)] ?: Int.MAX_VALUE }
}

/** The tiles (indices into `cells`) grouped in bands of rows that no tile crosses, so each band can
 *  be one item of the lazy grid. */
fun tileBands(cells: List<TileCell>): List<List<Int>> {
    val bands = mutableListOf<MutableList<Int>>()
    var end = -1
    cells.forEachIndexed { i, cell ->
        if (bands.isEmpty() || cell.row > end) bands += mutableListOf(i) else bands.last() += i
        end = maxOf(end, cell.row + cell.span.rows - 1)
    }
    return bands
}

/** One band of the tile grid: rows of 16:9 cells, each with room for the tile's caption below the
 *  picture, the tiles (one per cell in `cells`, rows counted from the band's top) stretched over
 *  their span. */
@Composable
fun TileBand(columns: Int, spacing: Dp, rowSpacing: Dp, cells: List<TileCell>, content: @Composable () -> Unit) {
    // The caption's height, as CameraTile draws it: one line of titleSmall under a 6 dp gap.
    val captionStyle = MaterialTheme.typography.titleSmall
    SubcomposeLayout { constraints ->
        val width = constraints.maxWidth
        val gap = spacing.roundToPx()
        val rowGap = rowSpacing.roundToPx()
        val cell = (width - gap * (columns - 1)).coerceAtLeast(0) / columns
        val caption = subcompose("caption") { Text("Ag", style = captionStyle, maxLines = 1) }
            .first().measure(Constraints()).height + 6.dp.roundToPx()
        val rowHeight = cell * 9 / 16 + caption
        val rows = cells.maxOfOrNull { it.row + it.span.rows } ?: 0
        val placeables = subcompose("tiles", content).zip(cells).map { (m, c) ->
            val w = c.span.columns * cell + (c.span.columns - 1) * gap
            val h = c.span.rows * rowHeight + (c.span.rows - 1) * rowGap
            m.measure(Constraints.fixed(w, h)) to c
        }
        layout(width, rows * rowHeight + (rows - 1).coerceAtLeast(0) * rowGap) {
            for ((p, c) in placeables) p.place(c.column * (cell + gap), c.row * (rowHeight + rowGap))
        }
    }
}
