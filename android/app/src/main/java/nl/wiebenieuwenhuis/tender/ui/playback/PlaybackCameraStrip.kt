package nl.wiebenieuwenhuis.tender.ui.playback

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.app.AppModel
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import nl.wiebenieuwenhuis.tender.api.MotionActivity
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import nl.wiebenieuwenhuis.tender.ui.theme.Palette

private const val STRIP_BUCKET = 30.0

/**
 * The preview row of Frigate's recording view: the server's other cameras at the playhead's
 * moment, from their previews (as in Review's Motion tab), with a border on those that see motion
 * then. A tap plays that camera, at the same moment.
 *
 * Folded by default, under a "Other cameras" header: every camera in the row streams a preview,
 * which adds up on a mobile connection. While it is folded nothing of it runs or loads.
 */
@Composable
internal fun PlaybackCameraStrip(
    state: PlaybackState,
    height: Dp,
    modifier: Modifier = Modifier,
    onVideo: Boolean = false,
    margin: Dp = 16.dp,
    onUse: () -> Unit = {},
) {
    val conn = state.conn ?: return
    if (conn.cameras.size < 2) return
    val expanded = AppModel.playbackCameraStrip
    val textColor = if (onVideo) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().clickable { AppModel.updatePlaybackCameraStrip(!expanded); onUse() }
                .heightIn(min = 44.dp).padding(horizontal = margin),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.playback_other_cameras), color = textColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, Modifier.size(18.dp), tint = textColor)
        }
        AnimatedVisibility(expanded) {
            CameraStrip(
                conn, state.camera, { state.wallTime }, { state.player.wantsToPlay && state.scrubTime == null }, { state.player.rate },
                state.dayStart, state.dayEnd, height, Modifier, onVideo, margin,
            ) {
                state.switchCamera(it)
                onUse()
            }
        }
    }
}

@Composable
private fun CameraStrip(
    conn: ServerConnection,
    current: String,
    wallTime: () -> Double,
    /** Plays on (not paused, not scrubbed). */
    playing: () -> Boolean,
    /** The speed the video plays at. */
    rate: () -> Float,
    dayStart: Double,
    dayEnd: Double,
    height: Dp,
    modifier: Modifier,
    onVideo: Boolean,
    margin: Dp,
    onSelect: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // One scrubber per camera, the one playing too: picked again, it is ready.
    val previews = remember(conn.id) { mutableStateMapOf<String, PreviewScrubber>() }
    // Motion buckets per camera, oldest first.
    val activity = remember(conn.id) { mutableStateMapOf<String, List<MotionActivity>>() }
    var loaded by remember(conn.id) { mutableStateOf(false) }
    // Each moment once per second: previews have about one frame a second.
    val second by remember { derivedStateOf { wallTime().toLong() } }
    val isPlaying by remember { derivedStateOf { playing() } }
    val speed by remember { derivedStateOf { rate() } }
    val names = conn.cameras.map { it.name }
    // The row's cameras at a moment: not the one playing, whose preview is not in the row.
    val shown = remember(conn.id) { StripMoment(previews, current) }

    LaunchedEffect(conn.id, names, dayStart) {
        val currentNames = names.toSet()
        for (removed in previews.keys.filter { it !in currentNames }) previews.remove(removed)?.release()
        for (n in names) if (previews[n] == null) previews[n] = PreviewScrubber(scope)
        val client = conn.client ?: return@LaunchedEffect
        coroutineScope {
            val jobs = names.mapNotNull { n -> previews[n]?.let { p -> async { p.prepare(client, n, dayStart - 3600, dayEnd) } } } +
                async {
                    val byCamera = client.motionActivityByCamera(names, dayStart, dayEnd, STRIP_BUCKET.toInt())
                    for ((cam, items) in byCamera) activity[cam] = items.sortedBy { it.startTime }
                }
            jobs.awaitAll()
        }
        loaded = true
        shown.ready = true
        shown.show(wallTime())
        if (playing()) shown.play(wallTime(), rate())
    }
    // While the video plays on, the previews play along: each checks once a second and seeks only
    // after a jump or when it drifted (a seek in every camera's preview each second took the
    // phone's video decoders and the connection away from the recording, which then stuttered).
    // Paused or scrubbed, each moment once per second, while the timeline flies by a few times a
    // second: each is a seek in every camera's preview. A newer second restarts this with less
    // of the wait left, so the latest moment always shows.
    DisposableEffect(conn.id) { onDispose { previews.values.forEach { it.release() } } }
    val lastShow = remember { longArrayOf(0L) }
    LaunchedEffect(second, current, isPlaying, speed) {
        shown.follow(current)
        if (isPlaying) { shown.play(wallTime(), speed); return@LaunchedEffect }
        shown.stop()
        val wait = 250 - (SystemClock.uptimeMillis() - lastShow[0])
        if (wait > 0) delay(wait)
        lastShow[0] = SystemClock.uptimeMillis()
        shown.show(wallTime())
    }

    val shape = RoundedCornerShape(7.dp)
    LazyRow(modifier, contentPadding = PaddingValues(horizontal = margin), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(conn.cameras.filter { it.name != current }, key = { it.name }) { cam ->
            val width = height * cam.aspectRatio.coerceIn(1f, 2.4f)
            val active = hasMotion(activity[cam.name], second.toDouble())
            val preview = previews[cam.name]
            // Only a thumbnail on screen loads and plays its preview: a row of many cameras
            // scrolls, and the ones out of view would fetch for nothing.
            DisposableEffect(cam.name) {
                shown.enter(cam.name, wallTime(), playing(), rate())
                onDispose { shown.leave(cam.name) }
            }
            Column(
                Modifier.width(width).clickable { onSelect(cam.name) }.semantics { contentDescription = cam.displayName },
            ) {
                Box(
                    Modifier.size(width, height).clip(shape).background(Color.Black)
                        .border(if (active) 2.dp else 1.dp, if (active) Palette.status.motion else MaterialTheme.colorScheme.outlineVariant, shape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (preview != null) PreviewSurface(preview, Modifier.fillMaxSize())
                    if (preview?.showing != true && loaded) {
                        Icon(Icons.Filled.VideocamOff, null, Modifier.size(16.dp), tint = Color.White.copy(alpha = 0.45f))
                    }
                }
                Text(
                    cam.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp,
                    color = if (onVideo) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Motion in the bucket around `t`. */
private fun hasMotion(list: List<MotionActivity>?, t: Double): Boolean {
    if (list.isNullOrEmpty()) return false
    var lo = 0
    var hi = list.size - 1
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) / 2
        if (list[mid].startTime <= t) { found = mid; lo = mid + 1 } else hi = mid - 1
    }
    if (found < 0 || t - list[found].startTime >= STRIP_BUCKET) return false
    return (list[found].motion ?: 0.0) > 0
}

/**
 * The strip's previews, and the camera playing (its preview is not in the row). Only the cameras
 * whose thumbnail is on screen ([onScreen]) load and play their preview.
 */
private class StripMoment(private val previews: Map<String, PreviewScrubber>, var current: String) {
    private val onScreen = mutableSetOf<String>()
    /** The previews know their files: a thumbnail coming into view can catch up at once. */
    var ready = false

    fun follow(camera: String) { current = camera }

    fun show(t: Double) {
        for (name in onScreen) if (name != current) previews[name]?.show(t)
    }

    /** Plays the row's previews along with the video, from [t] at [rate]. */
    fun play(t: Double, rate: Float) {
        for ((name, p) in previews) if (name != current && name in onScreen) p.follow(t, rate) else p.stopFollowing()
    }

    /** A thumbnail scrolled into view catches up with the playhead. */
    fun enter(name: String, t: Double, playing: Boolean, rate: Float) {
        onScreen += name
        if (!ready || name == current) return
        val p = previews[name] ?: return
        if (playing) p.follow(t, rate) else p.show(t)
    }

    fun leave(name: String) {
        onScreen -= name
        previews[name]?.stopFollowing()
    }

    fun stop() {
        for (p in previews.values) p.stopFollowing()
    }
}
