package nl.wiebenieuwenhuis.tender.ui.playback

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.ui.components.MonoDigits
import nl.wiebenieuwenhuis.tender.ui.components.Tv
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A span picked on a timeline to save, as Frigate's "Select from timeline": a start and an end
 * moved with handles instead of a fixed 30 seconds or minutes around the playhead.
 */
data class ClipRange(val start: Double, val end: Double) {
    val duration: Double get() = end - start

    enum class Edge { Start, End }

    /** One edge moved to `t`, kept inside `bounds` and at least [MINIMUM] from the other edge. */
    fun moved(edge: Edge, t: Double, bounds: ClosedFloatingPointRange<Double>): ClipRange = when (edge) {
        Edge.Start -> copy(start = min(max(t, bounds.start), end - MINIMUM))
        Edge.End -> copy(end = max(min(t, bounds.endInclusive), start + MINIMUM))
    }

    fun at(edge: Edge): Double = if (edge == Edge.Start) start else end

    companion object {
        /** Shortest span the handles allow. */
        const val MINIMUM = 1.0
    }
}

/**
 * What takes the place of the playback buttons while a span is picked: Cancel, the span with its
 * length, and Save with where to. `onVideo`: in full screen, white on the picture.
 */
@Composable
fun ClipRangeBar(
    range: ClipRange,
    busy: Boolean,
    onCancel: () -> Unit,
    onSaveLocal: () -> Unit,
    onSaveToFrigate: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    onVideo: Boolean = false,
    onMenuOpen: () -> Unit = {},
    onMenuClose: () -> Unit = {},
    /** In place of the three choices: the Save menu's own items; `close` first in each. */
    items: (@Composable (close: () -> Unit) -> Unit)? = null,
) {
    val text = if (onVideo) Color.White else MaterialTheme.colorScheme.onSurface
    Row(modifier.height(BarButtonSize + 4.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 14.dp)) {
            Text(stringResource(R.string.cancel), color = text, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${Format.time(range.start, seconds = true)} – ${Format.time(range.end, seconds = true)}",
                color = text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = MonoDigits, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(Format.duration(range.duration), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, style = MonoDigits, maxLines = 1)
        }
        var open by remember { mutableStateOf(false) }
        fun close() { if (open) { open = false; onMenuClose() } }
        Box {
            Button(onClick = { open = true; onMenuOpen() }, enabled = !busy, contentPadding = PaddingValues(horizontal = 16.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.save), fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            DropdownMenu(open, onDismissRequest = ::close) {
                if (items != null) { items(::close); return@DropdownMenu }
                // A TV has no gallery and nothing to share to.
                if (!Tv.isTv) DropdownMenuItem(text = { Text(stringResource(R.string.playback_to_gallery)) },
                    leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null) }, onClick = { close(); onSaveLocal() })
                DropdownMenuItem(text = { Text(stringResource(R.string.playback_save_to_frigate)) },
                    leadingIcon = { Icon(Icons.Outlined.Storage, null) }, onClick = { close(); onSaveToFrigate() })
                if (!Tv.isTv) DropdownMenuItem(text = { Text(stringResource(R.string.review_share)) },
                    leadingIcon = { Icon(Icons.Outlined.Share, null) }, onClick = { close(); onShare() })
            }
        }
    }
}

/**
 * The picked span drawn over a timeline whose playhead is in its middle: a tinted band with a
 * handle at each edge. `fromCenter`: how far a time lies from the playhead along the timeline, in
 * px; `secondsPerPx`: seconds per px of drag, signed so that a drag towards later times is
 * positive. `crossInset`: where the band starts across the timeline (the vertical one keeps its
 * time labels clear). Only the handles take touches; the rest of the timeline still scrolls.
 */
@Composable
internal fun ClipRangeOverlay(
    range: ClipRange,
    onChange: (ClipRange) -> Unit,
    bounds: ClosedFloatingPointRange<Double>,
    vertical: Boolean,
    fromCenter: (Double) -> Float,
    secondsPerPx: () -> Double,
    modifier: Modifier = Modifier,
    onMove: (Double) -> Unit = {},
    crossInset: Dp = 0.dp,
) {
    val accent = MaterialTheme.colorScheme.primary
    val current = rememberUpdatedState(range)
    val change = rememberUpdatedState(onChange)
    val move = rememberUpdatedState(onMove)
    val spp = rememberUpdatedState(secondsPerPx)
    val toCenter = rememberUpdatedState(fromCenter)
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val axis = with(density) { (if (vertical) maxHeight else maxWidth).toPx() }
        val crossTotal = with(density) { (if (vertical) maxWidth else maxHeight).toPx() }
        val inset = with(density) { crossInset.toPx() }
        val cross = crossTotal - inset
        fun along(t: Double) = axis / 2 + toCenter.value(t)

        Canvas(Modifier.fillMaxSize()) {
            val a = along(current.value.start)
            val b = along(current.value.end)
            val lo = min(a, b)
            val len = max(a, b) - lo
            val line = 2.dp.toPx()
            if (vertical) {
                drawRect(accent.copy(alpha = 0.18f), Offset(inset, lo), Size(cross, len))
                drawRect(accent, Offset(inset, lo), Size(cross, line))
                drawRect(accent, Offset(inset, lo + len - line), Size(cross, line))
            } else {
                drawRect(accent.copy(alpha = 0.18f), Offset(lo, inset), Size(len, cross))
                drawRect(accent, Offset(lo, inset), Size(line, cross))
                drawRect(accent, Offset(lo + len - line, inset), Size(line, cross))
            }
        }

        for (edge in ClipRange.Edge.entries) {
            val hitW = if (vertical) 88.dp else 44.dp
            val hitH = if (vertical) 44.dp else max(with(density) { (cross / 2).toDp().value }, 44f).dp
            val hitWpx = with(density) { hitW.toPx() }
            val hitHpx = with(density) { hitH.toPx() }
            // The two grips side by side, not in line: on a short span they would cover each other.
            // Further apart on a narrow timeline (motion review), where they would still overlap.
            val narrow = with(density) { cross.toDp() } < 140.dp
            val crossAt = inset + cross * if (vertical) (if (edge == ClipRange.Edge.Start) (if (narrow) 0.8f else 0.7f) else (if (narrow) 0.2f else 0.3f))
                else (if (edge == ClipRange.Edge.Start) 0.72f else 0.28f)
            val label = stringResource(if (edge == ClipRange.Edge.Start) R.string.motion_search_start_time else R.string.motion_search_end_time)
            val value = Format.time(range.at(edge), seconds = true)
            Box(
                Modifier
                    .offset {
                        val p = along(current.value.at(edge))
                        if (vertical) IntOffset((crossAt - hitWpx / 2).roundToInt(), (p - hitHpx / 2).roundToInt())
                        else IntOffset((p - hitWpx / 2).roundToInt(), (crossAt - hitHpx / 2).roundToInt())
                    }
                    .size(hitW, hitH)
                    .semantics { contentDescription = label; stateDescription = value }
                    .pointerInput(edge, vertical) {
                        var base = 0.0
                        var total = 0f
                        detectDragGestures(
                            onDragStart = { base = current.value.at(edge); total = 0f },
                        ) { c, amount ->
                            c.consume()
                            total += if (vertical) amount.y else amount.x
                            val r = current.value.moved(edge, base + total * spp.value(), bounds)
                            change.value(r)
                            move.value(r.at(edge))
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(if (vertical) 44.dp else 14.dp, if (vertical) 14.dp else 34.dp).background(accent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    // Three short lines, as a grip.
                    if (vertical) Column(verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
                        repeat(3) { Box(Modifier.width(12.dp).height(1.5.dp).background(MaterialTheme.colorScheme.onPrimary)) }
                    } else Row(horizontalArrangement = Arrangement.spacedBy(1.5.dp)) {
                        repeat(3) { Box(Modifier.width(1.5.dp).height(12.dp).background(MaterialTheme.colorScheme.onPrimary)) }
                    }
                }
            }
        }
    }
}
