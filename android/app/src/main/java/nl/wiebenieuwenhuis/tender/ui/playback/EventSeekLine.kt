package nl.wiebenieuwenhuis.tender.ui.playback

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.ui.components.MonoDigits
import kotlin.math.abs

/**
 * A thin seek line on the bottom edge of a recording for the event that plays, from the
 * event's start to its end (#61): the day's timeline is too coarse to find a moment in an
 * event of a few seconds. Always a line, so it takes nothing from the picture; with the
 * controls up ([active]) it gets a knob and can be dragged, with the position in the event
 * above it. [start], [end] and [time] are wall-clock seconds in the recording.
 */
@Composable
fun EventSeekLine(
    start: Double,
    end: Double,
    time: Double,
    active: Boolean,
    onScrub: (Double) -> Unit,
    onScrubEnd: (Double) -> Unit,
    modifier: Modifier = Modifier,
    onUse: () -> Unit = {},
    running: Boolean = false,
    rate: Double = 1.0,
) {
    var dragging by remember { mutableStateOf(false) }
    val length = maxOf(end - start, 1.0)
    val elapsed = (time - start).coerceIn(0.0, length)
    // An event in progress ends "now", which moves on every frame: the gesture reads the latest.
    val range by rememberUpdatedState(start to length)
    val scrub by rememberUpdatedState(onScrub)
    val scrubEnd by rememberUpdatedState(onScrubEnd)
    val use by rememberUpdatedState(onUse)
    val line by animateDpAsState(if (dragging) 5.dp else 3.dp, tween(150), label = "line")
    // While the player plays ([running] at [rate]) the line runs on the screen's clock: the player
    // reports its position at uneven moments, and following those moves the line in uneven steps.
    var anchorTime by remember { mutableDoubleStateOf(time) }
    var anchorAt by remember { mutableLongStateOf(System.nanoTime()) }
    var now by remember { mutableLongStateOf(System.nanoTime()) }
    val ticking = running && !dragging
    LaunchedEffect(ticking) { while (ticking) { withFrameNanos { }; now = System.nanoTime() } }
    LaunchedEffect(running, rate) { anchorTime = time; anchorAt = System.nanoTime() }
    // A new report: nudge the clock a little towards it; a jump (a seek) moves it at once.
    LaunchedEffect(time) {
        val n = System.nanoTime()
        val predicted = anchorTime + (n - anchorAt) / 1e9 * rate
        anchorTime = if (running && abs(time - predicted) < 0.5) predicted + (time - predicted) * 0.1 else time
        anchorAt = n
    }
    // Never far ahead of the player: it may wait for data without saying so yet.
    val shownTime = if (ticking) minOf(anchorTime + (now - anchorAt) / 1e9 * rate, time + 0.5) else time
    val shown = ((shownTime - start) / length).coerceIn(0.0, 1.0).toFloat()
    val knobAlpha by animateFloatAsState(if (active || dragging) 1f else 0f, tween(250), label = "knob")
    val label = stringResource(R.string.playback_event_position)
    val value = stringResource(R.string.playback_event_position_value, Format.duration(elapsed), Format.duration(length))

    BoxWithConstraints(
        modifier.fillMaxWidth().height(EVENT_SEEK_HEIGHT)
            .then(
                if (active || dragging) Modifier.pointerInput(Unit) {
                    fun at(x: Float): Double {
                        val (s, l) = range
                        return s + (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f) * l
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        dragging = true
                        var x = down.position.x
                        scrub(at(x)); use()
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            x = change.position.x
                            if (!change.pressed) break
                            change.consume()
                            scrub(at(x)); use()
                        }
                        dragging = false
                        scrubEnd(at(x)); use()
                    }
                } else Modifier
            )
            .semantics {
                contentDescription = label
                stateDescription = value
                progressBarRangeInfo = ProgressBarRangeInfo(elapsed.toFloat(), 0f..length.toFloat())
                setProgress { v -> scrubEnd(start + v.toDouble().coerceIn(0.0, length)); use(); true }
            },
    ) {
        val w = maxWidth
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(line).background(Color.White.copy(alpha = 0.3f)))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(shown).height(line).background(MaterialTheme.colorScheme.primary))
        // Kept on screen at the ends: the video runs to the screen's edges.
        Box(
            Modifier.align(Alignment.BottomStart)
                .offset(x = (w * shown - 8.dp).coerceIn(0.dp, w - 16.dp), y = 8.dp - line / 2)
                .size(16.dp).alpha(knobAlpha).background(Color.White, CircleShape)
        )
        if (dragging) {
            Text(
                "${Format.duration(elapsed)} / ${Format.duration(length)}",
                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, style = MonoDigits, maxLines = 1,
                modifier = Modifier.align(Alignment.TopStart)
                    // Centred over the knob, kept inside the video.
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints.copy(minWidth = 0))
                        val centre = (w * shown).roundToPx()
                        val x = (centre - p.width / 2).coerceIn(0, maxOf(0, constraints.maxWidth - p.width))
                        layout(constraints.maxWidth, p.height) { p.place(x, -p.height / 2) }
                    }
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/** Events longer than this get no seek line; the timeline is better for those (Frigate sometimes closes an event only after a restart, days later). */
const val EVENT_SEEK_MAX_LENGTH = 3600.0

/** The seek line's touch area; the controls above it keep clear of it. */
val EVENT_SEEK_HEIGHT = 32.dp
